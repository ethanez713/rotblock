package com.ezhou.rotblock

import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.PendingChange
import com.ezhou.rotblock.data.PendingChangeQueue
import com.ezhou.rotblock.data.PendingChangeQueue.Outcome
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.Schedule
import com.ezhou.rotblock.policy.TargetKind
import com.ezhou.rotblock.policy.TimeBlock
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val NOW = 1_800_000_000_000L
private const val DELAY_MIN = 60

private val REDDIT = Policy(
    id = "web:reddit.com",
    kind = TargetKind.WEBSITE,
    matcher = "reddit.com",
    label = "Reddit",
    quotaSeconds = 180,
    windowSeconds = 3600,
    createdAtMs = 1L,
    updatedAtMs = 1L,
)

class PendingChangeQueueTest {

    private val policies = FakePolicyDao(REDDIT)
    private val pending = FakePendingChangeDao()
    private val log = FakeAuditDao()
    private val settings = FakeRelaxationSettings(RotblockSettings(weakeningDelayMinutes = DELAY_MIN))
    private val queue = PendingChangeQueue(policies, pending, settings, auditInto(log, NOW))

    private val stored get() = policies.rows[REDDIT.id]
    private val logged get() = log.rows.map { it.type }

    @Test
    fun `tightening applies at once`() = runBlocking {
        val outcome = queue.submit(REDDIT.id, REDDIT.copy(quotaSeconds = null), NOW)
        assertEquals(Outcome.AppliedNow, outcome)
        assertNull(stored!!.quotaSeconds)
        assertEquals(listOf(AuditType.POLICY_STRENGTHENED), logged)
    }

    @Test
    fun `loosening leaves the rule alone until its time comes, and not a moment sooner`() = runBlocking {
        val dueAt = NOW + DELAY_MIN * MIN
        assertEquals(
            dueAt,
            (queue.submit(REDDIT.id, REDDIT.copy(quotaSeconds = 600), NOW) as Outcome.Queued).applyAtMs,
        )

        queue.applyDue(dueAt - 1)
        assertEquals(180, stored!!.quotaSeconds)

        queue.applyDue(dueAt)
        assertEquals(600, stored!!.quotaSeconds)
        assertTrue(pending.rows.isEmpty())
        assertEquals(listOf(AuditType.WEAKENING_QUEUED, AuditType.WEAKENING_APPLIED), logged)
    }

    @Test
    fun `a deletion waits too`() = runBlocking {
        queue.submit(REDDIT.id, null, NOW)
        assertEquals(REDDIT, stored)
        queue.applyDue(NOW + DELAY_MIN * MIN)
        assertNull(stored)
    }

    @Test
    fun `tightening drops the loosening that was waiting to undo it`() = runBlocking {
        queue.submit(REDDIT.id, null, NOW)
        queue.submit(REDDIT.id, REDDIT.copy(quotaSeconds = 60), NOW + MIN)
        queue.applyDue(NOW + 10 * DELAY_MIN * MIN)
        assertEquals(60, stored!!.quotaSeconds)
    }

    @Test
    fun `a cancelled loosening never lands`() = runBlocking {
        queue.submit(REDDIT.id, null, NOW)
        queue.cancel(pending.rows.single())
        queue.applyDue(NOW + 10 * DELAY_MIN * MIN)
        assertEquals(REDDIT, stored)
    }

    @Test
    fun `an edit is judged against the stored rule, not the one the screen last saw`() = runBlocking {
        policies.upsert(REDDIT.copy(quotaSeconds = null))
        val outcome = queue.submit(REDDIT.id, REDDIT.copy(quotaSeconds = 60), NOW)
        assertTrue(outcome is Outcome.Queued)
        assertNull(stored!!.quotaSeconds)
    }

    @Test
    fun `a rename bundled with a loosening takes the name now and the rest later`() = runBlocking {
        queue.submit(REDDIT.id, REDDIT.copy(label = "Reddit, all of it", quotaSeconds = 600), NOW)
        assertEquals("Reddit, all of it", stored!!.label)
        assertEquals(180, stored!!.quotaSeconds)

        queue.applyDue(NOW + DELAY_MIN * MIN)
        assertEquals("Reddit, all of it", stored!!.label)
        assertEquals(600, stored!!.quotaSeconds)
    }

    @Test
    fun `a rename alone applies and is not logged as a change to the rules`() = runBlocking {
        queue.submit(REDDIT.id, REDDIT.copy(label = "R"), NOW)
        assertEquals("R", stored!!.label)
        assertTrue(log.rows.isEmpty())
    }

    @Test
    fun `with no delay configured a loosening applies at once and is still logged as one`() = runBlocking {
        settings.stored = settings.stored.copy(weakeningDelayMinutes = 0)
        assertEquals(Outcome.AppliedNow, queue.submit(REDDIT.id, REDDIT.copy(enabled = false), NOW))
        assertEquals(false, stored!!.enabled)
        assertEquals(listOf(AuditType.WEAKENING_APPLIED), logged)
    }

    @Test
    fun `a change for a rule that is gone is dropped`() = runBlocking {
        queue.submit(REDDIT.id, REDDIT.copy(quotaSeconds = 600), NOW)
        policies.rows.clear()
        queue.applyDue(NOW + DELAY_MIN * MIN)
        assertTrue(policies.rows.isEmpty())
        assertTrue(pending.rows.isEmpty())
    }

    /** A field missing from [PendingChange] would silently keep its old value when the edit lands. */
    @Test
    fun `everything an edit can change survives the wait`() {
        val group = Policy(
            id = "group:feeds",
            kind = TargetKind.GROUP,
            matcher = "feeds",
            label = "Feeds",
            createdAtMs = 1L,
        )
        val edited = group.copy(
            enabled = false,
            quotaSeconds = 300,
            windowSeconds = 7200,
            frictionSeconds = 20,
            grayscale = true,
            poolSeconds = 900,
            schedule = Schedule(listOf(TimeBlock(TimeBlock.WEEKDAYS, 540, 1020))),
            members = listOf("web:reddit.com"),
            updatedAtMs = NOW,
        )
        assertEquals(edited, PendingChange.from(edited, NOW, "", NOW).applyTo(group, NOW))
    }
}
