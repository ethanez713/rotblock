package com.ezhou.rotblock.quota

import com.ezhou.rotblock.data.UsageDao
import com.ezhou.rotblock.data.UsageSessionEntity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * How often an in-progress session is written through to disk.
 *
 * This is the entire exposure to a process kill: the row is inserted the moment a session opens,
 * but with `endMs == startMs`, so until the first flush the visit is on record as **zero seconds**.
 * One UI kills sideloaded apps freely, and device data showed real visits stored as 0.0s for
 * exactly this reason -- which reads as "the timer isn't tracking properly", because it isn't.
 *
 * 5s rather than 15s: the write is one indexed UPDATE on a background thread while the screen is
 * on and an app is in the foreground, which is nothing next to the display, and it caps what a kill
 * can silently hand back.
 */
private const val FLUSH_INTERVAL_MS = 5_000L

/** Sessions older than this are dropped; the tail feeds the Insights charts. */
const val USAGE_RETENTION_MS = 31L * 24 * 60 * 60 * 1000

/**
 * Foreground-time ledger: an in-memory cache the accessibility service can read synchronously,
 * written through to Room so quotas survive a restart.
 *
 * The in-progress session is inserted immediately and its end timestamp updated every
 * [FLUSH_INTERVAL_MS], so a crash loses at most that much accrued usage. Losing usage always
 * errs toward giving time back rather than taking it away, which is the right way for this to
 * fail: the user should never be blocked for time they did not actually spend.
 */
class UsageLedger(
    private val dao: UsageDao,
    private val scope: CoroutineScope,
) {
    private val closed = ConcurrentHashMap<String, CopyOnWriteArrayList<UsageSession>>()

    @Volatile private var open: Open? = null

    private class Open(
        val targetId: String,
        val startMs: Long,
        val countsTowardQuota: Boolean,
        val containerId: String?,
    ) {
        @Volatile var endMs: Long = startMs
        @Volatile var lastFlushMs: Long = startMs
        val rowId = CompletableDeferred<Long>()
    }

    /** The target currently accruing time, if any. */
    val openTargetId: String? get() = open?.targetId

    /** Loads the recent tail from disk. Call once when the service connects. */
    suspend fun load(nowMs: Long) {
        val rows = dao.since(nowMs - USAGE_RETENTION_MS)
        closed.clear()
        for (row in rows) {
            addClosed(row.targetId, row.containerId, row.toSession())
        }
    }

    private fun addClosed(targetId: String, containerId: String?, session: UsageSession) {
        for (id in listOfNotNull(targetId, containerId)) {
            closed.getOrPut(id) { CopyOnWriteArrayList() }.add(session)
        }
    }

    /** Closed sessions for a target, those of the pages and feeds inside it included, plus the in-progress one clipped at [nowMs]. */
    fun sessionsFor(targetId: String, nowMs: Long): List<UsageSession> {
        val stored = closed[targetId].orEmpty()
        val o = open
        if (o == null || (o.targetId != targetId && o.containerId != targetId)) return stored
        // The live session runs from its start up to now, regardless of how recently `touch` ran.
        return stored + UsageSession(o.startMs, maxOf(o.startMs, nowMs), o.countsTowardQuota)
    }

    /**
     * Starts accruing time against [targetId]. Closes any previously open session first.
     *
     * [countsTowardQuota] is false while a pause is in effect: the visit still lands in the
     * ledger for the interstitial mirror, but [PolicyEngine.chargeable] drops it so a pause
     * cannot over-charge.
     *
     * [containerId] is the app [targetId] is shown inside, when this time is to count for it too.
     */
    fun startSession(
        targetId: String,
        nowMs: Long,
        countsTowardQuota: Boolean = true,
        containerId: String? = null,
    ) {
        val current = open
        if (current?.targetId == targetId &&
            current.countsTowardQuota == countsTowardQuota &&
            current.containerId == containerId
        ) {
            return
        }
        closeSession(nowMs)
        val o = Open(targetId, nowMs, countsTowardQuota, containerId)
        open = o
        scope.launch {
            // A failed insert has to complete this too, or every later flush waits on it forever.
            o.rowId.completeWith(
                runCatching {
                    dao.insert(
                        UsageSessionEntity(
                            targetId = targetId,
                            startMs = nowMs,
                            endMs = nowMs,
                            countsTowardQuota = countsTowardQuota,
                            containerId = containerId,
                        ),
                    )
                },
            )
        }
    }

    /** Extends the in-progress session to [nowMs], flushing to disk periodically. */
    fun touch(nowMs: Long) {
        val o = open ?: return
        if (nowMs <= o.endMs) return
        o.endMs = nowMs
        if (nowMs - o.lastFlushMs >= FLUSH_INTERVAL_MS) {
            o.lastFlushMs = nowMs
            scope.launch { dao.updateEnd(o.rowId.await(), nowMs) }
        }
    }

    /** Ends the in-progress session at [nowMs] and commits it. */
    fun closeSession(nowMs: Long) {
        val o = open ?: return
        open = null
        val endMs = maxOf(o.startMs, nowMs)
        addClosed(o.targetId, o.containerId, UsageSession(o.startMs, endMs, o.countsTowardQuota))
        scope.launch { dao.updateEnd(o.rowId.await(), endMs) }
    }

    /** Drops sessions past the retention horizon, in memory and on disk. */
    fun prune(nowMs: Long) {
        val cutoff = nowMs - USAGE_RETENTION_MS
        for ((_, list) in closed) {
            list.removeAll { it.endMs < cutoff }
        }
        scope.launch { dao.prune(cutoff) }
    }
}
