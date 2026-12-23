package com.ezhou.rotblock

import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.pause.PauseController
import com.ezhou.rotblock.pause.PauseResult
import com.ezhou.rotblock.pause.PauseScope
import com.ezhou.rotblock.pause.PauseState
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val NOW = 1_800_000_000_000L
private const val GAME = "app:com.example.game"
private const val REDDIT = "web:reddit.com"

class PauseControllerTest {

    private val log = FakeAuditDao()
    private val settings = FakeRelaxationSettings(
        RotblockSettings(maxPausesPerDay = 3, maxPauseMinutesPerDay = 20),
    )

    private fun controller() = PauseController(settings, log, auditInto(log, NOW), clock = { NOW })

    @Test
    fun `a pause is a deadline on disk that a new process reads back`() = runBlocking {
        controller().startPause(15)
        val afterRestart = controller().apply { refresh() }
        assertEquals(NOW + 15 * MIN, afterRestart.effectivePauseUntil(REDDIT))
    }

    @Test
    fun `a scoped pause reaches its own targets and nothing else`() = runBlocking {
        val pause = controller()
        pause.startPause(15, PauseScope.Scoped(listOf(GAME), "Game"))
        assertEquals(NOW + 15 * MIN, pause.effectivePauseUntil(GAME))
        assertEquals(0L, pause.effectivePauseUntil(REDDIT))
    }

    @Test
    fun `overlapping requests each count, and each spends budget`() = runBlocking {
        val pause = controller()
        listOf(async { pause.startPause(5) }, async { pause.startPause(5) }).awaitAll()
        assertEquals(NOW + 10 * MIN, pause.effectivePauseUntil(REDDIT))
        assertEquals(10, pause.budgetStatus().minutesUsed)
    }

    @Test
    fun `a request over the remaining budget is trimmed to it, then refused`() = runBlocking {
        val pause = controller()
        pause.startPause(15)
        assertEquals(5, (pause.startPause(15) as PauseResult.Started).grantedMinutes)
        assertTrue(pause.startPause(15) is PauseResult.Denied)
        assertEquals(NOW + 20 * MIN, pause.effectivePauseUntil(REDDIT))
    }

    @Test
    fun `an emergency gets what it asked for whether the budget is spent or only short`() = runBlocking {
        val pause = controller()
        pause.startPause(15)
        val short = pause.startPause(15, emergency = true) as PauseResult.Started
        val spent = pause.startPause(15, emergency = true) as PauseResult.Started
        listOf(short, spent).forEach {
            assertEquals(15, it.grantedMinutes)
            assertTrue(it.overBudget)
        }
        assertEquals(2, log.rows.count { it.type == AuditType.EMERGENCY_SKIP && it.overBudget })
    }

    @Test
    fun `a lapsed pause is logged once, at its deadline`() = runBlocking {
        settings.stored = settings.stored.copy(pausedUntilMs = NOW - 5 * MIN)
        repeat(2) { controller().refresh() }
        assertEquals(NOW - 5 * MIN, log.rows.single { it.type == AuditType.PAUSE_EXPIRED }.tsMs)
    }

    @Test
    fun `ending one target's pause leaves the others running`() = runBlocking {
        val pause = controller()
        pause.startPause(15, PauseScope.Scoped(listOf(GAME, REDDIT), "group Feeds", groupId = "group:feeds"))
        pause.endTargetPauses(listOf(GAME))
        assertEquals(0L, pause.effectivePauseUntil(GAME))
        assertEquals(NOW + 15 * MIN, pause.effectivePauseUntil(REDDIT))
        assertEquals("group:feeds", log.rows.first { it.type == AuditType.PAUSE_STARTED }.targetId)
    }
}

class PauseStateTest {

    private val both = PauseScope.Scoped(listOf(GAME, REDDIT), "group Feeds")

    @Test
    fun `the later of the two deadlines governs, with its own grant time`() {
        val state = PauseState(
            untilMs = NOW + 10 * MIN,
            sinceMs = NOW - 1,
            targets = mapOf(GAME to NOW + 60 * MIN, REDDIT to NOW + MIN),
            targetsSince = mapOf(GAME to NOW - 2, REDDIT to NOW - 3),
        )
        assertEquals(NOW + 60 * MIN, state.untilFor(GAME))
        assertEquals(NOW - 2, state.sinceFor(GAME))
        assertEquals(NOW + 10 * MIN, state.untilFor(REDDIT))
        assertEquals(NOW - 1, state.sinceFor(REDDIT))
    }

    @Test
    fun `extending adds to what is running and keeps the original grant`() {
        val first = PauseState().extended(both, 15 * MIN, NOW)
        val again = first.extended(both, 15 * MIN, NOW + 5 * MIN)
        assertEquals(NOW + 30 * MIN, again.untilFor(GAME))
        assertEquals(NOW, again.sinceFor(GAME))
    }

    @Test
    fun `a pause starting from rest is measured from now, not from the one that lapsed`() {
        val lapsed = PauseState(untilMs = NOW - MIN, sinceMs = NOW - 9 * MIN, targets = mapOf(GAME to NOW - 1))
        val everything = lapsed.extended(PauseScope.Everything, 15 * MIN, NOW)
        assertEquals(NOW + 15 * MIN, everything.untilMs)
        assertEquals(NOW, everything.sinceMs)
        assertEquals(setOf(REDDIT), lapsed.extended(PauseScope.Scoped(listOf(REDDIT), "r"), MIN, NOW).targets.keys)
    }
}
