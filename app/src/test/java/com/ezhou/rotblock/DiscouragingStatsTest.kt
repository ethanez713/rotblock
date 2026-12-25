package com.ezhou.rotblock

import com.ezhou.rotblock.audit.AuditEvent
import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.insights.STATS_DAYS
import com.ezhou.rotblock.insights.TargetSession
import com.ezhou.rotblock.insights.deltaMinutes
import com.ezhou.rotblock.insights.foldPauseMinutes
import com.ezhou.rotblock.insights.foldStats
import com.ezhou.rotblock.insights.formatHoursMinutes
import com.ezhou.rotblock.insights.recentDayStarts
import com.ezhou.rotblock.insights.yTicks
import com.ezhou.rotblock.readout.compareHead
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

private val UTC: TimeZone = TimeZone.getTimeZone("UTC")
private const val MIN = 60_000L
private const val HOUR = 60 * MIN
private const val DAY = 24 * HOUR

private fun at(day: Int, hour: Int, minute: Int = 0): Long =
    Calendar.getInstance(UTC).apply {
        clear()
        set(2026, Calendar.JULY, day, hour, minute, 0)
    }.timeInMillis

private fun makeDayStarts(nowMs: Long): List<Long> =
    recentDayStarts(nowMs, dayStartHour = 0, days = STATS_DAYS, tz = UTC)

private fun session(targetId: String, startMs: Long, endMs: Long) =
    TargetSession(targetId, startMs, endMs)

class DiscouragingStatsFoldTest {

    @Test
    fun `no sessions returns zeros and hasHistory false`() {
        val now = at(31, 12)
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = emptyList(),
            dayStarts = makeDayStarts(now),
            nowMs = now,
        )
        assertFalse(result.hasHistory)
        assertEquals(0L, result.thisTargetToday)
        assertEquals(0L, result.allBlockedToday)
        assertEquals(STATS_DAYS, result.thisTargetDailyMs.size)
        assertEquals(STATS_DAYS, result.allBlockedDailyMs.size)
    }

    @Test
    fun `session today is the last daily bucket and the today convenience`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val todayStart = dayStarts.last()
        val sessions = listOf(session("app:com.example", todayStart + HOUR, todayStart + 2 * HOUR))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(HOUR, result.thisTargetToday)
        assertEquals(HOUR, result.allBlockedToday)
        assertEquals(HOUR, result.thisTargetDailyMs.last())
        assertEquals(0L, result.thisTargetDailyMs[result.thisTargetDailyMs.size - 2])
        assertTrue(result.hasHistory)
    }

    @Test
    fun `time on a site is time in its browser, and is counted once in the total`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val start = dayStarts.last() + HOUR
        val result = foldStats(
            targetId = "app:com.example.browser",
            blockedTargetIds = setOf("app:com.example.browser", "web:example.com"),
            sessions = listOf(
                TargetSession("web:example.com", start, start + HOUR, containerId = "app:com.example.browser"),
                session("app:com.example.browser", start + HOUR, start + 2 * HOUR),
            ),
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(2 * HOUR, result.thisTargetToday)
        assertEquals(2 * HOUR, result.allBlockedToday)
    }

    @Test
    fun `session yesterday is not in today`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val yesterdayStart = dayStarts[dayStarts.size - 2]
        val sessions = listOf(session("app:com.example", yesterdayStart + HOUR, yesterdayStart + 2 * HOUR))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(0L, result.thisTargetToday)
        assertEquals(HOUR, result.thisTargetDailyMs[result.thisTargetDailyMs.size - 2])
        assertTrue(result.hasHistory)
    }

    @Test
    fun `session spanning day boundary is split correctly`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val dayBoundary = dayStarts.last()
        val sessions = listOf(session("app:com.example", dayBoundary - 30 * MIN, dayBoundary + 30 * MIN))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(30 * MIN, result.thisTargetToday)
        assertEquals(30 * MIN, result.thisTargetDailyMs[result.thisTargetDailyMs.size - 2])
    }

    @Test
    fun `unrelated target is ignored`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val todayStart = dayStarts.last()
        val sessions = listOf(session("app:com.other", todayStart + HOUR, todayStart + 2 * HOUR))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(0L, result.thisTargetToday)
        assertEquals(0L, result.allBlockedToday)
        assertFalse(result.hasHistory)
    }

    @Test
    fun `target in multiple groups is counted once in all-blocked total`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val todayStart = dayStarts.last()
        val sessions = listOf(session("app:com.example", todayStart + HOUR, todayStart + 2 * HOUR))
        val result = foldStats(
            targetId = null,
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(HOUR, result.allBlockedToday)
        assertFalse(result.hasTarget)
    }

    @Test
    fun `null targetId has no target row`() {
        val now = at(31, 12)
        val result = foldStats(
            targetId = null,
            blockedTargetIds = setOf("app:com.example"),
            sessions = emptyList(),
            dayStarts = makeDayStarts(now),
            nowMs = now,
        )
        assertFalse(result.hasTarget)
        assertEquals(0L, result.thisTargetToday)
    }

    @Test
    fun `session outside the 30 days is ignored`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val tooOld = dayStarts.first() - HOUR
        val sessions = listOf(session("app:com.example", tooOld, tooOld + 30 * MIN))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertFalse(result.hasHistory)
    }

    @Test
    fun `hasHistory true when only an older day in the window has data`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val old = dayStarts.first()
        val sessions = listOf(session("app:com.example", old + HOUR, old + 2 * HOUR))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertTrue(result.hasHistory)
        assertEquals(0L, result.thisTargetToday)
        assertEquals(HOUR, result.thisTargetDailyMs.first())
    }

    @Test
    fun `30-day average is the mean of every daily bucket including zeros`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val todayStart = dayStarts.last()
        val sessions = listOf(session("app:com.example", todayStart, todayStart + HOUR))
        val result = foldStats(
            targetId = "app:com.example",
            blockedTargetIds = setOf("app:com.example"),
            sessions = sessions,
            dayStarts = dayStarts,
            nowMs = now,
        )
        assertEquals(HOUR / STATS_DAYS, result.thisTargetAvg30Ms)
    }
}

class FoldPauseMinutesTest {

    @Test
    fun `pairs a skip with the pause started at the same timestamp`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val ts = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = ts, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = ts, type = AuditType.PAUSE_STARTED, durationSeconds = 15 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(15 * 60 * 1000L, days.emergencyMs.last())
        assertEquals(0L, days.emergencyMs[STATS_DAYS - 2])
        assertTrue(days.ordinaryMs.all { it == 0L })
    }

    @Test
    fun `a skip with no matching pause contributes nothing`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val ts = dayStarts.last() + HOUR
        val events = listOf(AuditEvent(tsMs = ts, type = AuditType.EMERGENCY_SKIP))
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(0L, days.emergencyMs.last())
        assertTrue(days.emergencyMs.all { it == 0L })
        assertTrue(days.ordinaryMs.all { it == 0L })
    }

    @Test
    fun `an ordinary pause is not counted as emergency time`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val ts = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = ts, type = AuditType.PAUSE_STARTED, durationSeconds = 15 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(0L, days.emergencyMs.last())
        assertEquals(15 * MIN, days.ordinaryMs.last())
    }

    @Test
    fun `a skip whose pause has no duration contributes nothing`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val ts = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = ts, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = ts, type = AuditType.PAUSE_STARTED, durationSeconds = null),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(0L, days.emergencyMs.last())
        assertEquals(0L, days.ordinaryMs.last())
    }

    @Test
    fun `a millisecond of jitter between the two rows still joins`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val ts = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = ts, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = ts + 1, type = AuditType.PAUSE_STARTED, durationSeconds = 15 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(15 * 60 * 1000L, days.emergencyMs.last())
        assertEquals(0L, days.ordinaryMs.last())
    }

    @Test
    fun `an ordinary pause well outside the window is not borrowed by a skip`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val skipTs = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = skipTs, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = skipTs + 10_000L, type = AuditType.PAUSE_STARTED, durationSeconds = 15 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertTrue("a pause 10s away is a separate action, not this skip's", days.emergencyMs.all { it == 0L })
        assertEquals(15 * MIN, days.ordinaryMs.last())
    }

    @Test
    fun `two clustered skips claim distinct pauses`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val base = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = base, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = base + 1, type = AuditType.PAUSE_STARTED, durationSeconds = 10 * 60),
            AuditEvent(tsMs = base + 500, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = base + 501, type = AuditType.PAUSE_STARTED, durationSeconds = 5 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(15 * 60 * 1000L, days.emergencyMs.last())
        assertEquals(0L, days.ordinaryMs.last())
    }

    @Test
    fun `ordinary and emergency pauses on different days stay in their own series and day`() {
        val now = at(31, 12)
        val dayStarts = makeDayStarts(now)
        val yesterday = dayStarts[STATS_DAYS - 2] + HOUR
        val today = dayStarts.last() + HOUR
        val events = listOf(
            AuditEvent(tsMs = yesterday, type = AuditType.PAUSE_STARTED, durationSeconds = 30 * 60),
            AuditEvent(tsMs = today, type = AuditType.EMERGENCY_SKIP),
            AuditEvent(tsMs = today, type = AuditType.PAUSE_STARTED, durationSeconds = 5 * 60),
        )
        val days = foldPauseMinutes(events, dayStarts, now)
        assertEquals(30 * MIN, days.ordinaryMs[STATS_DAYS - 2])
        assertEquals(0L, days.ordinaryMs.last())
        assertEquals(5 * MIN, days.emergencyMs.last())
        val stats = foldStats(null, emptySet(), emptyList(), dayStarts, now, days)
        assertTrue(stats.hasPauseHistory)
        assertEquals(35 * MIN / STATS_DAYS, stats.pauseAvg30Ms)
    }
}

class FormatHoursMinutesTest {

    @Test
    fun `drops seconds`() {
        assertEquals("0m", formatHoursMinutes(12_000L))
        assertEquals("4m", formatHoursMinutes(4 * MIN + 12_000L))
        assertEquals("1h 3m", formatHoursMinutes(HOUR + 3 * MIN))
        assertEquals("2h", formatHoursMinutes(2 * HOUR))
    }
}

class DeltaMinutesTest {

    @Test
    fun `compares at minute resolution`() {
        assertEquals(24L, deltaMinutes(102 * MIN, 78 * MIN))
        assertEquals(-10L, deltaMinutes(50 * MIN, 60 * MIN))
        assertEquals(0L, deltaMinutes(HOUR + 20_000L, HOUR))
    }

    @Test
    fun `the comparison reads on into 'than your 30-day average'`() {
        assertEquals("24m more", compareHead(102 * MIN, 78 * MIN))
        assertEquals("10m less", compareHead(50 * MIN, 60 * MIN))
        assertEquals("no more or less", compareHead(HOUR, HOUR))
    }
}

class YTicksTest {

    private fun labels(maxMs: Long) = yTicks(maxMs).second.map { it.label }

    @Test
    fun `an empty chart still has one 15-minute line`() {
        assertEquals(15 * MIN, yTicks(0L).first)
        assertEquals(listOf("15m"), labels(0L))
    }

    @Test
    fun `up to an hour ticks every 15 minutes`() {
        assertEquals(listOf("15m", "30m"), labels(20 * MIN))
        assertEquals(listOf("15m", "30m", "45m", "1h"), labels(HOUR))
    }

    @Test
    fun `over an hour and up to two ticks every 30 minutes`() {
        assertEquals(listOf("30m", "1h", "90m"), labels(HOUR + 1))
        assertEquals(listOf("30m", "1h", "90m", "2h"), labels(2 * HOUR))
    }

    @Test
    fun `over two hours ticks every hour`() {
        assertEquals(3 * HOUR, yTicks(2 * HOUR + 10 * MIN).first)
        assertEquals(listOf("1h", "2h", "3h"), labels(2 * HOUR + 10 * MIN))
    }
}
