package com.ezhou.rotblock.pause

import com.ezhou.rotblock.audit.AuditLog
import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.AuditDao
import com.ezhou.rotblock.data.RelaxationSettings
import com.ezhou.rotblock.workout.WorkoutMode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Owns the one piece of state that decides whether blocking is currently relaxed: [PauseState].
 *
 * There is no "paused" boolean and no timer that ends a pause. A pause is a deadline written to
 * disk, and every read compares it against the clock, so a crash, a force-stop or a reboot all
 * resume blocking on their own. Removing that guarantee removes the whole point of the app.
 */
class PauseController(
    private val settings: RelaxationSettings,
    private val auditDao: AuditDao,
    private val audit: AuditLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * Cached for the accessibility service, which reads it on every window change and cannot
     * afford a suspending DataStore read. Kept fresh by [refresh] and by every mutation here.
     */
    @Volatile var pauses: PauseState = PauseState()
        private set

    /** Two overlapping requests must both count: each one extends what the other left. */
    private val writing = Mutex()

    /**
     * Deadline of the most recently logged expiry, so one is never recorded twice.
     *
     * Seeded from the audit log itself rather than a separate flag, which means it survives
     * process death without adding state that could disagree with the history you are reading.
     */
    @Volatile private var lastLoggedExpiryMs: Long = 0L

    /** Separate from the 0 sentinel: "no expiry has ever been logged" is a real, cacheable answer. */
    @Volatile private var expirySeedLoaded = false

    suspend fun refresh() {
        writing.withLock { pauses = settings.current().pauses }
        if (!expirySeedLoaded) {
            lastLoggedExpiryMs =
                runCatching { auditDao.lastTimestampOf(AuditType.PAUSE_EXPIRED.name) }
                    .getOrNull() ?: 0L
            expirySeedLoaded = true
        }
        noteExpiryIfNeeded()
    }

    /** The engine takes one pause deadline per target and knows nothing of scopes; this is it. */
    fun effectivePauseUntil(targetId: String): Long = pauses.untilFor(targetId)

    fun effectivePauseSince(targetId: String): Long = pauses.sinceFor(targetId)

    /**
     * Records PAUSE_EXPIRED once a pause deadline has passed.
     *
     * Nothing fires when a deadline merely elapses, so this is called opportunistically from
     * whatever happens to run next. The event is therefore stamped with the deadline itself
     * rather than the moment of discovery -- otherwise a pause that ended at 14:30 and was
     * noticed at 21:00 would read, wrongly, as six and a half hours of unblocked phone.
     */
    fun noteExpiryIfNeeded(nowMs: Long = clock()) {
        val deadline = pauses.untilMs
        if (deadline <= 0L || nowMs < deadline || deadline <= lastLoggedExpiryMs) return
        lastLoggedExpiryMs = deadline
        audit.record(
            AuditType.PAUSE_EXPIRED,
            detail = "Pause ended on its own; blocking resumed",
            tsMs = deadline,
        )
    }

    suspend fun budgetStatus(nowMs: Long = clock()): BudgetStatus {
        val s = settings.current()
        val since = dayStartMs(nowMs, s.dayStartHour)
        val events = auditDao.since(since).filter {
            it.type == AuditType.PAUSE_STARTED || it.type == AuditType.EMERGENCY_SKIP
        }
        // An emergency skip is logged alongside the PAUSE_STARTED it unlocks, so counting both
        // would double-count. Only PAUSE_STARTED carries the granted duration.
        val starts = events.filter { it.type == AuditType.PAUSE_STARTED }
        return BudgetStatus(
            pausesUsed = starts.size,
            minutesUsed = starts.sumOf { (it.durationSeconds ?: 0) } / 60,
            maxPauses = s.maxPausesPerDay,
            maxMinutes = s.maxPauseMinutesPerDay,
        )
    }

    /**
     * Starts a pause of [minutes], extending any pause already running.
     *
     * [emergency] records that the user skipped the cooldown. It never causes the request to be
     * refused or trimmed to the budget -- "I actually need this now" has to have an answer, or you
     * end up disabling policies wholesale again, which is the failure this app exists to prevent.
     * The cost of an emergency skip is that it is loud in the log, not that it is denied.
     */
    suspend fun startPause(
        minutes: Int,
        scope: PauseScope = PauseScope.Everything,
        emergency: Boolean = false,
        reason: String? = null,
        nowMs: Long = clock(),
    ): PauseResult = writing.withLock {
        val status = budgetStatus(nowMs)
        val withinBudget = status.grantableMinutes(minutes)
        val effectiveMinutes = (if (emergency) minutes else withinBudget)
            ?: return PauseResult.Denied(status)
        val overBudget = withinBudget == null || withinBudget < minutes
        save(pauses.extended(scope, effectiveMinutes * 60_000L, nowMs))
        val until = when (scope) {
            PauseScope.Everything -> pauses.untilMs
            is PauseScope.Scoped -> scope.targets.maxOfOrNull { pauses.targets[it] ?: 0L } ?: nowMs
        }

        if (emergency) {
            // Captured before endManually() clears it -- otherwise a skip taken with no workout
            // running would read the post-call state and wrongly claim to have ended one.
            val endedWorkout = WorkoutMode.activeUntilMs(nowMs) != null
            WorkoutMode.endManually()
            audit.record(
                AuditType.EMERGENCY_SKIP,
                targetId = scope.auditTargetId,
                detail = "Skipped the cooldown for a $effectiveMinutes min pause of ${scope.label}" +
                    if (endedWorkout) "; ended workout mode" else "",
                userReason = reason,
                overBudget = overBudget,
                // Same stamp as the PAUSE_STARTED below, so the pair lands in one day bucket and
                // joins cleanly in foldPauseMinutes -- which also tolerates a little jitter, but
                // there is no reason to hand it any.
                tsMs = nowMs,
            )
        }
        audit.record(
            AuditType.PAUSE_STARTED,
            targetId = scope.auditTargetId,
            detail = "Paused ${scope.label} for $effectiveMinutes min" +
                if (overBudget) " (over budget)" else "",
            userReason = reason,
            durationSeconds = effectiveMinutes * 60,
            overBudget = overBudget,
            tsMs = nowMs,
        )
        PauseResult.Started(untilMs = until, grantedMinutes = effectiveMinutes, overBudget = overBudget)
    }

    /** Ends the current pause immediately. Strengthening, so it always applies at once. */
    suspend fun endPauseNow(nowMs: Long = clock()): Unit = writing.withLock {
        val remainingMs = pauses.untilMs - nowMs
        if (remainingMs <= 0) return
        save(pauses.copy(untilMs = 0L, sinceMs = 0L))
        audit.record(
            AuditType.PAUSE_ENDED_EARLY,
            detail = "Ended pause early with ${remainingMs / 60_000L} min left",
        )
    }

    /**
     * Ends the scoped pause on [targetIds] immediately, leaving the global pause and other targets
     * untouched. Strengthening, so it applies at once. A no-op for targets not currently paused.
     */
    suspend fun endTargetPauses(targetIds: Collection<String>, nowMs: Long = clock()): Unit = writing.withLock {
        val ended = pauses.activeTargets(nowMs).keys.intersect(targetIds.toSet())
        val next = pauses.without(targetIds, nowMs)
        if (next == pauses) return
        save(next)
        if (ended.isNotEmpty()) {
            audit.record(
                AuditType.PAUSE_ENDED_EARLY,
                detail = "Ended scoped pause early: ${ended.joinToString(", ")}",
            )
        }
    }

    private suspend fun save(next: PauseState) {
        settings.savePauses(next)
        pauses = next
    }
}

/**
 * How wide a pause reaches. [Everything] is the global deadline that unblocks the whole phone;
 * [Scoped] unblocks just the listed target ids -- one for "this app", a group's members for
 * "this group" -- so pausing a game never unblocks a social app.
 */
sealed interface PauseScope {
    /** For the audit log: the human-readable scope, e.g. "everything", "Chess", "group Brainrot". */
    val label: String

    /** Filed on the audit event so history can point at what was paused. Null for everything. */
    val auditTargetId: String?

    data object Everything : PauseScope {
        override val label: String = "everything"
        override val auditTargetId: String? = null
    }

    data class Scoped(
        val targets: List<String>,
        override val label: String,
        /** The group [targets] are the members of, when that is what was asked for. */
        val groupId: String? = null,
    ) : PauseScope {
        override val auditTargetId: String? = groupId ?: targets.singleOrNull()
    }
}

sealed interface PauseResult {
    data class Started(val untilMs: Long, val grantedMinutes: Int, val overBudget: Boolean) : PauseResult
    data class Denied(val status: BudgetStatus) : PauseResult
}
