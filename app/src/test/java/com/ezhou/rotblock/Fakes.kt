package com.ezhou.rotblock

import com.ezhou.rotblock.audit.AuditEvent
import com.ezhou.rotblock.audit.AuditLog
import com.ezhou.rotblock.data.AuditDao
import com.ezhou.rotblock.data.DailyUsage
import com.ezhou.rotblock.data.DailyUsageDao
import com.ezhou.rotblock.data.Dial
import com.ezhou.rotblock.data.PendingChange
import com.ezhou.rotblock.data.PendingChangeDao
import com.ezhou.rotblock.data.PolicyDao
import com.ezhou.rotblock.data.RelaxationSettings
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.data.UsageDao
import com.ezhou.rotblock.data.UsageSessionEntity
import com.ezhou.rotblock.pause.PauseState
import com.ezhou.rotblock.policy.Policy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

class FakePolicyDao(vararg initial: Policy) : PolicyDao {
    val rows = initial.associateByTo(LinkedHashMap()) { it.id }

    override fun observeAll(): Flow<List<Policy>> = flowOf(rows.values.toList())
    override suspend fun getAll() = rows.values.toList()
    override suspend fun get(id: String) = rows[id]
    override suspend fun upsert(policy: Policy) {
        rows[policy.id] = policy
    }

    override suspend fun delete(policy: Policy) {
        rows.remove(policy.id)
    }
}

class FakePendingChangeDao : PendingChangeDao {
    val rows = mutableListOf<PendingChange>()
    private var nextId = 1L

    override fun observeAll(): Flow<List<PendingChange>> = flowOf(rows.toList())
    override suspend fun due(nowMs: Long) = rows.filter { it.applyAtMs <= nowMs }.sortedBy { it.applyAtMs }
    override suspend fun insert(change: PendingChange): Long {
        rows += change.copy(id = nextId)
        return nextId++
    }

    override suspend fun delete(id: Long) {
        rows.removeAll { it.id == id }
    }

    override suspend fun deleteForTarget(targetId: String) {
        rows.removeAll { it.targetId == targetId }
    }
}

class FakeAuditDao : AuditDao {
    val rows = mutableListOf<AuditEvent>()

    override suspend fun insert(event: AuditEvent): Long {
        rows += event
        return rows.size.toLong()
    }

    override suspend fun recent(limit: Int) = rows.sortedByDescending { it.tsMs }.take(limit)
    override fun observePage(limit: Int, offset: Int): Flow<List<AuditEvent>> =
        flowOf(rows.sortedByDescending { it.tsMs }.drop(offset).take(limit))

    override fun observeCount(): Flow<Int> = flowOf(rows.size)
    override suspend fun since(sinceMs: Long) = rows.filter { it.tsMs >= sinceMs }.sortedBy { it.tsMs }
    override suspend fun lastTimestampOf(type: String) =
        rows.filter { it.type.name == type }.maxOfOrNull { it.tsMs }

    override suspend fun prune(beforeMs: Long) {
        rows.removeAll { it.tsMs < beforeMs }
    }
}

class FakeUsageDao : UsageDao {
    val rows = LinkedHashMap<Long, UsageSessionEntity>()
    var insertFailure: Exception? = null

    override suspend fun since(sinceMs: Long) = rows.values.filter { it.endMs >= sinceMs }
    override suspend fun forTargetSince(targetId: String, sinceMs: Long) =
        since(sinceMs).filter { it.targetId == targetId || it.containerId == targetId }

    override suspend fun insert(session: UsageSessionEntity): Long {
        insertFailure?.let { throw it }
        val id = rows.size + 1L
        rows[id] = session.copy(id = id)
        return id
    }

    override suspend fun updateEnd(id: Long, endMs: Long) {
        rows[id] = rows.getValue(id).copy(endMs = endMs)
    }

    override suspend fun prune(beforeMs: Long) {
        rows.values.removeAll { it.endMs < beforeMs }
    }
}

class FakeDailyUsageDao : DailyUsageDao {
    val rows = mutableListOf<DailyUsage>()

    override suspend fun between(fromMs: Long, toMs: Long) = rows.filter { it.dayStartMs in fromMs until toMs }
    override suspend fun deleteDays(dayStarts: List<Long>) {
        rows.removeAll { it.dayStartMs in dayStarts }
    }

    override suspend fun upsertAll(rows: List<DailyUsage>) {
        this.rows += rows
    }

    override suspend fun prune(beforeMs: Long) {
        rows.removeAll { it.dayStartMs < beforeMs }
    }
}

class FakeRelaxationSettings(var stored: RotblockSettings = RotblockSettings()) : RelaxationSettings {
    override suspend fun current() = stored
    override suspend fun savePauses(pauses: PauseState) {
        stored = stored.copy(
            pausedUntilMs = pauses.untilMs,
            pausedTargets = pauses.targets,
            pausedSinceMs = pauses.sinceMs,
            pausedTargetsSince = pauses.targetsSince,
        )
    }

    override suspend fun saveDial(dial: Dial, value: Int) {
        stored = when (dial) {
            Dial.PAUSE_COOLDOWN -> stored.copy(cooldownSeconds = value)
            Dial.PAUSES_PER_DAY -> stored.copy(maxPausesPerDay = value)
            Dial.PAUSE_MINUTES_PER_DAY -> stored.copy(maxPauseMinutesPerDay = value)
            Dial.DAY_START_HOUR -> stored.copy(dayStartHour = value)
            Dial.LOOSENING_DELAY -> stored.copy(weakeningDelayMinutes = value)
        }
    }
}

/** Writes land before [AuditLog.record] returns, so a test can read them straight back. */
fun auditInto(dao: AuditDao, nowMs: Long) =
    AuditLog(dao, CoroutineScope(Dispatchers.Unconfined), clock = { nowMs })
