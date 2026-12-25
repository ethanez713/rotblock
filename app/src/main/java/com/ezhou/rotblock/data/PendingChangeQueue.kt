package com.ezhou.rotblock.data

import com.ezhou.rotblock.audit.AuditLog
import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.policy.ChangeDirection
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.PolicyChange
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The gate every policy edit, and every edit of a [Dial], goes through.
 *
 * Tightening the rules applies immediately. Loosening them is parked and applied later by
 * [applyDue]. That is fail-closed by construction: if [applyDue] never runs -- process killed,
 * phone off, app never opened -- the stricter old policy simply stays in force. Nothing can be
 * loosened by something failing to happen.
 *
 * There is deliberately no alarm driving this. [applyDue] is called opportunistically whenever
 * the service or the UI looks at policies, so a queued change lands late rather than early.
 */
class PendingChangeQueue(
    private val policyDao: PolicyDao,
    private val pendingDao: PendingChangeDao,
    private val settings: RelaxationSettings,
    private val audit: AuditLog,
) {

    /** Result of submitting an edit, so the UI can say what happened. */
    sealed interface Outcome {
        data object AppliedNow : Outcome
        data class Queued(val applyAtMs: Long, val description: String) : Outcome
    }

    /**
     * Called from the service and the UI at once. An edit landing between [applyDue] reading a due
     * change and applying it would otherwise be undone by the change it had just superseded.
     */
    private val editing = Mutex()

    /**
     * Submits an edit of the policy on [targetId]. [new] being null means "delete it".
     *
     * Judged against the policy as stored, not as the screen last saw it.
     *
     * A new rule whose only loosening is to undercut a group ([PolicyChange.undercutsGroups]) lands
     * held to that group, and the difference waits: holding back the whole rule would leave the
     * target with less protection than was asked for.
     *
     * Any queued change for the same target is dropped first: the newest intent wins, and a
     * strengthening edit should not leave an older weakening one waiting to undo it.
     */
    suspend fun submit(
        targetId: String,
        new: Policy?,
        nowMs: Long = System.currentTimeMillis(),
    ): Outcome = editing.withLock {
        val old = policyDao.get(targetId)
        val stored = policyDao.getAll()
        val undercuts = new != null && PolicyChange.undercutsGroups(old, new, stored)
        val direction = if (undercuts) ChangeDirection.WEAKENING else PolicyChange.classify(old, new)

        pendingDao.deleteForTarget(targetId)

        if (direction != ChangeDirection.WEAKENING) {
            applyAtOnce(old, new, direction, nowMs)
            return Outcome.AppliedNow
        }

        val delayMinutes = settings.current().weakeningDelayMinutes
        if (delayMinutes <= 0) {
            applyNow(old, new, nowMs)
            audit.record(AuditType.WEAKENING_APPLIED, targetId = targetId, detail = PolicyChange.describe(old, new))
            return Outcome.AppliedNow
        }

        if (new != null && undercuts && old?.enabled != true) {
            val held = PolicyChange.heldToGroups(new, stored)
            val rest = PolicyChange.classify(old, held)
            if (rest != ChangeDirection.WEAKENING) {
                applyAtOnce(old, held, rest, nowMs)
                return queue(held, new, delayMinutes, nowMs)
            }
        }

        // The queue holds only what is being loosened. A name loosens nothing, and is not in there.
        if (old != null && new != null && new.label != old.label) {
            policyDao.upsert(old.copy(label = new.label, updatedAtMs = nowMs))
        }
        queue(old, new, delayMinutes, nowMs)
    }

    /** Submits a new value for [dial], judged against the stored one like an edit of a rule. */
    suspend fun submit(
        dial: Dial,
        value: Int,
        nowMs: Long = System.currentTimeMillis(),
    ): Outcome = editing.withLock {
        val stored = settings.current()
        val old = dial.read(stored)
        val new = value.coerceIn(dial.range)
        val description = dial.describe(old, new)
        val delayMinutes = stored.weakeningDelayMinutes

        pendingDao.deleteForTarget(dial.id)

        val direction = dial.classify(old, new)
        if (direction == ChangeDirection.WEAKENING && delayMinutes > 0) {
            val applyAtMs = nowMs + delayMinutes * 60_000L
            return park(PendingChange.dial(dial, new, applyAtMs, description, nowMs), delayMinutes)
        }
        if (direction != ChangeDirection.NEUTRAL) {
            settings.saveDial(dial, new)
            audit.record(
                if (direction == ChangeDirection.WEAKENING) {
                    AuditType.WEAKENING_APPLIED
                } else {
                    AuditType.POLICY_STRENGTHENED
                },
                targetId = dial.id,
                detail = description,
            )
        }
        Outcome.AppliedNow
    }

    private suspend fun applyAtOnce(old: Policy?, new: Policy?, direction: ChangeDirection, nowMs: Long) {
        applyNow(old, new, nowMs)
        // A rename is neither, and logging it as one would make the log claim a change to the
        // rules that did not happen.
        if (direction != ChangeDirection.STRENGTHENING) return
        audit.record(
            if (old == null) AuditType.POLICY_CREATED else AuditType.POLICY_STRENGTHENED,
            targetId = (new ?: old)?.id,
            detail = PolicyChange.describe(old, new),
        )
    }

    private suspend fun queue(old: Policy?, new: Policy?, delayMinutes: Int, nowMs: Long): Outcome {
        val description = PolicyChange.describe(old, new)
        val applyAtMs = nowMs + delayMinutes * 60_000L
        val change = if (new == null) {
            PendingChange.deletion(checkNotNull(old).id, applyAtMs, description, nowMs)
        } else {
            PendingChange.from(new, applyAtMs, description, nowMs)
        }
        return park(change, delayMinutes)
    }

    private suspend fun park(change: PendingChange, delayMinutes: Int): Outcome {
        pendingDao.insert(change)
        audit.record(
            AuditType.WEAKENING_QUEUED,
            targetId = change.targetId,
            detail = "${change.description} — takes effect in $delayMinutes min",
            durationSeconds = delayMinutes * 60,
        )
        return Outcome.Queued(change.applyAtMs, change.description)
    }

    /** Applies every queued change whose time has come. Safe to call as often as you like. */
    suspend fun applyDue(nowMs: Long = System.currentTimeMillis()): Unit = editing.withLock {
        for (change in pendingDao.due(nowMs)) {
            if (change.settingValue != null) {
                Dial.of(change.targetId)?.let { settings.saveDial(it, change.settingValue) }
            } else {
                applyToPolicy(change, nowMs)
            }
            pendingDao.delete(change.id)
            audit.record(
                AuditType.WEAKENING_APPLIED,
                targetId = change.targetId,
                detail = change.description,
            )
        }
    }

    private suspend fun applyToPolicy(change: PendingChange, nowMs: Long) {
        val current = policyDao.get(change.targetId) ?: return
        if (change.isDeletion) policyDao.delete(current) else policyDao.upsert(change.applyTo(current, nowMs))
    }

    /** Cancelling a queued weakening keeps the stricter rule, so it takes effect immediately. */
    suspend fun cancel(change: PendingChange): Unit = editing.withLock {
        pendingDao.delete(change.id)
        audit.record(
            AuditType.WEAKENING_CANCELLED,
            targetId = change.targetId,
            detail = "Cancelled: ${change.description}",
        )
    }

    private suspend fun applyNow(old: Policy?, new: Policy?, nowMs: Long) {
        when {
            new == null && old != null -> policyDao.delete(old)
            new != null -> policyDao.upsert(new.copy(updatedAtMs = nowMs))
        }
    }
}
