package com.ezhou.rotblock

import com.ezhou.rotblock.data.UsageSessionEntity
import com.ezhou.rotblock.quota.USAGE_RETENTION_MS
import com.ezhou.rotblock.quota.UsageLedger
import com.ezhou.rotblock.quota.UsageSession
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REDDIT = "web:reddit.com"
private const val BROWSER = "app:com.android.chrome"
private const val YOUTUBE = "web:youtube.com"
private const val NOW = 1_800_000_000_000L

@OptIn(ExperimentalCoroutinesApi::class)
class UsageLedgerTest {

    private val dao = FakeUsageDao()
    private val failures = mutableListOf<Throwable>()
    private val job = SupervisorJob()

    private fun TestScope.ledger() = UsageLedger(
        dao,
        CoroutineScope(
            job + StandardTestDispatcher(testScheduler) +
                CoroutineExceptionHandler { _, t -> failures.add(t) },
        ),
    )

    @Test
    fun `the open session counts up to now without waiting for a flush`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)

        assertEquals(listOf(UsageSession(NOW, NOW + 1_500)), ledger.sessionsFor(REDDIT, NOW + 1_500))
        assertEquals(emptyList<UsageSession>(), ledger.sessionsFor(YOUTUBE, NOW + 1_500))
    }

    @Test
    fun `a kill loses at most one flush interval`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        for (s in 1..12) ledger.touch(NOW + s * 1_000L)
        runCurrent()

        val stored = dao.rows.values.single()
        assertTrue("stored ${stored.endMs - NOW}ms of 12s", stored.endMs >= NOW + 12_000 - 5_000)
    }

    @Test
    fun `closing commits the exact end and stops accrual`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        ledger.closeSession(NOW + 1_234)
        runCurrent()

        assertEquals(NOW + 1_234, dao.rows.values.single().endMs)
        assertEquals(listOf(UsageSession(NOW, NOW + 1_234)), ledger.sessionsFor(REDDIT, NOW + 60_000))
    }

    @Test
    fun `starting another target closes the first, and restarting the same one does not`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        ledger.startSession(REDDIT, NOW + 1_000)
        ledger.startSession(YOUTUBE, NOW + 2_000)
        runCurrent()

        assertEquals(listOf(REDDIT, YOUTUBE), dao.rows.values.map { it.targetId })
        assertEquals(listOf(UsageSession(NOW, NOW + 2_000)), ledger.sessionsFor(REDDIT, NOW + 9_000))
    }

    @Test
    fun `a pause ending splits the visit so only the later half is charged`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW, countsTowardQuota = false)
        ledger.startSession(REDDIT, NOW + 1_000)

        assertEquals(
            listOf(false, true),
            ledger.sessionsFor(REDDIT, NOW + 2_000).map { it.countsTowardQuota },
        )
    }

    @Test
    fun `a clock stepped backwards never produces a negative session`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        ledger.closeSession(NOW - 60_000)

        assertEquals(0L, ledger.sessionsFor(REDDIT, NOW).single().durationMs)
    }

    @Test
    fun `loading restores the retained tail and nothing older`() = runTest {
        dao.insert(UsageSessionEntity(targetId = REDDIT, startMs = 1, endMs = 2))
        dao.insert(UsageSessionEntity(targetId = REDDIT, startMs = NOW - 5_000, endMs = NOW - 1_000))
        val ledger = ledger()
        ledger.load(NOW)
        assertEquals(listOf(UsageSession(NOW - 5_000, NOW - 1_000)), ledger.sessionsFor(REDDIT, NOW))

        ledger.prune(NOW + USAGE_RETENTION_MS)
        runCurrent()
        assertTrue(dao.rows.isEmpty())
        assertTrue(ledger.sessionsFor(REDDIT, NOW).isEmpty())
    }

    @Test
    fun `a failed insert still charges the visit and leaves no write waiting forever`() = runTest {
        dao.insertFailure = IllegalStateException("disk full")
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        ledger.touch(NOW + 6_000)
        ledger.closeSession(NOW + 7_000)
        runCurrent()

        assertEquals(7_000L, ledger.sessionsFor(REDDIT, NOW + 7_000).single().durationMs)
        assertTrue(failures.isNotEmpty())
        assertEquals(emptyList<Job>(), job.children.toList())
    }

    @Test
    fun `time on a page counts for the browser it is in, once each`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW, containerId = BROWSER)
        assertEquals(listOf(UsageSession(NOW, NOW + 500)), ledger.sessionsFor(BROWSER, NOW + 500))

        ledger.closeSession(NOW + 1_000)
        ledger.startSession(BROWSER, NOW + 1_000)
        ledger.closeSession(NOW + 3_000)
        runCurrent()

        assertEquals(listOf(UsageSession(NOW, NOW + 1_000)), ledger.sessionsFor(REDDIT, NOW + 3_000))
        val inBrowser = listOf(UsageSession(NOW, NOW + 1_000), UsageSession(NOW + 1_000, NOW + 3_000))
        assertEquals(inBrowser, ledger.sessionsFor(BROWSER, NOW + 3_000))

        val restarted = ledger()
        restarted.load(NOW + 3_000)
        assertEquals(inBrowser, restarted.sessionsFor(BROWSER, NOW + 3_000))
        assertEquals(2, dao.rows.size)
    }

    @Test
    fun `a browser pause ending mid-visit starts charging the browser from there`() = runTest {
        val ledger = ledger()
        ledger.startSession(REDDIT, NOW)
        ledger.startSession(REDDIT, NOW + 1_000, containerId = BROWSER)
        ledger.closeSession(NOW + 2_000)

        assertEquals(listOf(UsageSession(NOW + 1_000, NOW + 2_000)), ledger.sessionsFor(BROWSER, NOW + 2_000))
        assertEquals(2_000L, ledger.sessionsFor(REDDIT, NOW + 2_000).sumOf { it.durationMs })
    }
}
