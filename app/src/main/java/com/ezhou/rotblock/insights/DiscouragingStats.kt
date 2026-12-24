package com.ezhou.rotblock.insights

import com.ezhou.rotblock.audit.AuditEvent
import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.AuditDao
import com.ezhou.rotblock.data.PolicyDao
import com.ezhou.rotblock.data.UsageDao

/** Days of usage the interstitial charts and averages cover. Matches usage retention. */
const val STATS_DAYS = 30

/**
 * Per-day ms totals for the interstitial screens.
 *
 * Raw wall-clock foreground time, not schedule-clipped and not pause-clipped: this is a
 * behavioural mirror ("you spent 3h here today"), not quota accounting. Daily series are
 * oldest-first and always [STATS_DAYS] long; a day with no sessions is 0.
 */
data class DiscouragingStatsResult(
    val thisTargetDailyMs: List<Long> = List(STATS_DAYS) { 0L },
    val allBlockedDailyMs: List<Long> = List(STATS_DAYS) { 0L },
    val pauseDailyMs: List<Long> = List(STATS_DAYS) { 0L },
    val emergencyDailyMs: List<Long> = List(STATS_DAYS) { 0L },
    val hasTarget: Boolean = false,
) {
    val thisTargetToday: Long get() = thisTargetDailyMs.lastOrNull() ?: 0L
    val allBlockedToday: Long get() = allBlockedDailyMs.lastOrNull() ?: 0L
    val thisTargetAvg30Ms: Long get() = mean(thisTargetDailyMs)
    val allBlockedAvg30Ms: Long get() = mean(allBlockedDailyMs)
    val pauseTotalDailyMs: List<Long> get() = pauseDailyMs.zip(emergencyDailyMs, Long::plus)
    val pauseAvg30Ms: Long get() = mean(pauseTotalDailyMs)
    val hasHistory: Boolean
        get() = allBlockedDailyMs.any { it > 0 } || thisTargetDailyMs.any { it > 0 }
    val hasPauseHistory: Boolean
        get() = pauseTotalDailyMs.any { it > 0 }
}

/** Granted pause time per day, oldest-first, split by whether the cooldown was skipped. */
data class PauseDaily(
    val ordinaryMs: List<Long> = List(STATS_DAYS) { 0L },
    val emergencyMs: List<Long> = List(STATS_DAYS) { 0L },
)

private fun mean(xs: List<Long>): Long = if (xs.isEmpty()) 0L else xs.sum() / xs.size

/**
 * Folds raw sessions into per-day totals for the interstitial charts.
 *
 * [dayStarts] must be [STATS_DAYS] budget-day starts in ascending order. The fold is raw,
 * not schedule-clipped: off-hours and paused time count as time spent. A target that is in
 * several groups is not double-counted in the "all blocked" total because sessions are keyed
 * by target id, not by rule. Time on a page counts for the browser it was in as well.
 */
fun foldStats(
    targetId: String?,
    blockedTargetIds: Set<String>,
    sessions: List<TargetSession>,
    dayStarts: List<Long>,
    nowMs: Long,
    pauses: PauseDaily = PauseDaily(),
): DiscouragingStatsResult {
    require(dayStarts.size == STATS_DAYS)
    fun dailyTotals(counts: (String) -> Boolean) = bucketByDay(
        sessions.filter { counts(it.targetId) || it.containerId?.let(counts) == true }, dayStarts, nowMs,
    ).map { it.totalMs }
    val targetDaily = dailyTotals { it == targetId }
    val allDaily = dailyTotals { it in blockedTargetIds }
    return DiscouragingStatsResult(
        thisTargetDailyMs = targetDaily,
        allBlockedDailyMs = allDaily,
        pauseDailyMs = pauses.ordinaryMs,
        emergencyDailyMs = pauses.emergencyMs,
        hasTarget = targetId != null,
    )
}

/**
 * How far apart the paired [AuditType.EMERGENCY_SKIP] and [AuditType.PAUSE_STARTED] rows may sit
 * and still be joined. Wide enough to absorb clock jitter between two audit writes, far short of
 * the gap between two deliberate pauses, which cost a screen and a confirmation each.
 */
private const val EMERGENCY_JOIN_WINDOW_MS = 2_000L

/**
 * Pause time per day. A pause counts as emergency time if a skip claims it, and as ordinary
 * otherwise.
 *
 * An emergency skip writes two audit rows in one call: [AuditType.EMERGENCY_SKIP] and the
 * [AuditType.PAUSE_STARTED] it unlocks, and only the pause row carries the duration. Each skip
 * claims the nearest unclaimed pause within [EMERGENCY_JOIN_WINDOW_MS] rather than one at an exact
 * matching instant, so a millisecond of jitter between the two writes cannot drop the skip. Each
 * pause is claimed at most once, so an unpaired skip contributes nothing rather than borrowing a
 * distant pause's length. A claimed pause lands in the day of the skip.
 */
fun foldPauseMinutes(
    events: List<AuditEvent>,
    dayStarts: List<Long>,
    nowMs: Long,
): PauseDaily {
    require(dayStarts.size == STATS_DAYS)
    val skips = events.filter { it.type == AuditType.EMERGENCY_SKIP }.sortedBy { it.tsMs }
    val pauses = events.filter { it.type == AuditType.PAUSE_STARTED }.sortedBy { it.tsMs }
    val claimed = BooleanArray(pauses.size)
    val ordinary = LongArray(dayStarts.size)
    val emergency = LongArray(dayStarts.size)
    fun LongArray.charge(tsMs: Long, pause: AuditEvent) {
        val day = dayIndexOf(tsMs, dayStarts, nowMs)
        if (day >= 0) this[day] += (pause.durationSeconds ?: 0) * 1000L
    }
    for (skip in skips) {
        var bestIdx = -1
        var bestGap = Long.MAX_VALUE
        for (i in pauses.indices) {
            if (claimed[i]) continue
            val gap = kotlin.math.abs(pauses[i].tsMs - skip.tsMs)
            if (gap <= EMERGENCY_JOIN_WINDOW_MS && gap < bestGap) {
                bestGap = gap
                bestIdx = i
            }
        }
        if (bestIdx < 0) continue
        claimed[bestIdx] = true
        emergency.charge(skip.tsMs, pauses[bestIdx])
    }
    for (i in pauses.indices) {
        if (!claimed[i]) ordinary.charge(pauses[i].tsMs, pauses[i])
    }
    return PauseDaily(ordinary.toList(), emergency.toList())
}

/** Which day bucket [tsMs] falls in, or -1 if it is before the first day or after [nowMs]. */
private fun dayIndexOf(tsMs: Long, dayStarts: List<Long>, nowMs: Long): Int {
    for (i in dayStarts.indices) {
        val end = dayStarts.getOrNull(i + 1) ?: nowMs
        if (tsMs in dayStarts[i] until end) return i
    }
    return -1
}

/**
 * Reads sessions, the enabled-policy target set, and pauses, then runs [foldStats].
 *
 * Single source of truth used by the pause-request screen, the friction countdown and the
 * block overlay, so they cannot disagree on the numbers.
 */
suspend fun loadDiscouragingStats(
    usageDao: UsageDao,
    policyDao: PolicyDao,
    auditDao: AuditDao,
    dayStartHour: Int,
    nowMs: Long,
    targetId: String?,
): DiscouragingStatsResult {
    val dayStarts = recentDayStarts(nowMs, dayStartHour, STATS_DAYS)
    val sessions = usageDao.since(dayStarts.first())
        .map { TargetSession(it.targetId, it.startMs, it.endMs, it.containerId) }
    val blockedTargetIds = policyDao.getAll()
        .filter { it.enabled }
        .flatMap { it.chargedTargets }
        .toSet()
    val pauses = foldPauseMinutes(auditDao.since(dayStarts.first()), dayStarts, nowMs)
    return foldStats(targetId, blockedTargetIds, sessions, dayStarts, nowMs, pauses)
}

/** Minute-resolution delta of today against the 30-day mean, for the large more/less line. */
fun deltaMinutes(todayMs: Long, avgMs: Long): Long =
    (todayMs / 60_000L) - (avgMs / 60_000L)

/**
 * Hours-and-minutes without seconds. Stats are a day's worth of time; seconds there are noise.
 */
fun formatHoursMinutes(ms: Long): String {
    val totalMinutes = (ms / 60_000L).coerceAtLeast(0)
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return when {
        hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
        hours > 0 -> "${hours}h"
        else -> "${minutes}m"
    }
}

data class YTick(val valueMs: Long, val label: String)

/** Y-axis for the 30-day bars: the shorter the tallest day, the finer the gridlines. */
fun yTicks(maxMs: Long): Pair<Long, List<YTick>> {
    val quarter = 15 * 60_000L
    val hour = 4 * quarter
    val step = when {
        maxMs <= hour -> quarter
        maxMs <= 2 * hour -> 2 * quarter
        else -> hour
    }
    val top = maxOf(step, ((maxMs + step - 1) / step) * step)
    val ticks = (step..top step step).map { YTick(it, formatYLabel(it)) }
    return top to ticks
}

private fun formatYLabel(ms: Long): String {
    val minutes = ms / 60_000L
    return if (minutes % 60L == 0L && minutes >= 60L) "${minutes / 60}h" else "${minutes}m"
}
