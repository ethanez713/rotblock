package com.ezhou.rotblock

import com.ezhou.rotblock.audit.AuditType
import com.ezhou.rotblock.data.Dial
import com.ezhou.rotblock.data.PendingChange
import com.ezhou.rotblock.data.PendingChangeQueue
import com.ezhou.rotblock.data.PendingChangeQueue.Outcome
import com.ezhou.rotblock.data.RotblockSettings
import com.ezhou.rotblock.policy.ChangeDirection.NEUTRAL
import com.ezhou.rotblock.policy.ChangeDirection.STRENGTHENING
import com.ezhou.rotblock.policy.ChangeDirection.WEAKENING
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val NOW = 1_800_000_000_000L

class DialTest {

    private val policies = FakePolicyDao()
    private val pending = FakePendingChangeDao()
    private val log = FakeAuditDao()
    private val settings = FakeRelaxationSettings(
        RotblockSettings(
            cooldownSeconds = 60,
            maxPausesPerDay = 3,
            maxPauseMinutesPerDay = 60,
            dayStartHour = 4,
            weakeningDelayMinutes = 60,
        ),
    )
    private val queue = PendingChangeQueue(policies, pending, settings, auditInto(log, NOW))

    private val logged get() = log.rows.map { it.type }

    @Test
    fun `which way each dial loosens`() {
        assertEquals(WEAKENING, Dial.PAUSE_COOLDOWN.classify(60, 30))
        assertEquals(STRENGTHENING, Dial.PAUSE_COOLDOWN.classify(0, 30))
        assertEquals(WEAKENING, Dial.LOOSENING_DELAY.classify(60, 0))
        assertEquals(STRENGTHENING, Dial.LOOSENING_DELAY.classify(60, 120))
        assertEquals(WEAKENING, Dial.DAY_START_HOUR.classify(4, 5))
        assertEquals(WEAKENING, Dial.DAY_START_HOUR.classify(4, 3))
        Dial.entries.forEach { assertEquals(it.name, NEUTRAL, it.classify(4, 4)) }
    }

    @Test
    fun `no cap at all is the loosest a pause budget gets`() {
        for (dial in listOf(Dial.PAUSES_PER_DAY, Dial.PAUSE_MINUTES_PER_DAY)) {
            assertEquals(WEAKENING, dial.classify(3, 0))
            assertEquals(WEAKENING, dial.classify(3, 4))
            assertEquals(STRENGTHENING, dial.classify(0, 10))
            assertEquals(STRENGTHENING, dial.classify(3, 2))
        }
    }

    @Test
    fun `every dial loosens only after the wait, and says so in the log`() = runBlocking {
        val looser = mapOf(
            Dial.PAUSE_COOLDOWN to 0,
            Dial.PAUSES_PER_DAY to 0,
            Dial.PAUSE_MINUTES_PER_DAY to 120,
            Dial.DAY_START_HOUR to 9,
            Dial.LOOSENING_DELAY to 0,
        )
        assertEquals(Dial.entries.toSet(), looser.keys)
        val before = settings.stored
        for ((dial, value) in looser) {
            assertEquals(NOW + 60 * MIN, (queue.submit(dial, value, NOW) as Outcome.Queued).applyAtMs)
        }
        queue.applyDue(NOW + 60 * MIN - 1)
        assertEquals(before, settings.stored)
        assertEquals(List(looser.size) { AuditType.WEAKENING_QUEUED }, logged)

        queue.applyDue(NOW + 60 * MIN)
        for ((dial, value) in looser) assertEquals(dial.name, value, dial.read(settings.stored))
        assertTrue(pending.rows.isEmpty())
        assertEquals(looser.size, logged.count { it == AuditType.WEAKENING_APPLIED })
    }

    @Test
    fun `tightening a dial applies at once and drops the loosening that was waiting`() = runBlocking {
        queue.submit(Dial.PAUSES_PER_DAY, 0, NOW)
        assertEquals(Outcome.AppliedNow, queue.submit(Dial.PAUSES_PER_DAY, 1, NOW))
        assertEquals(1, settings.stored.maxPausesPerDay)
        queue.applyDue(NOW + 600 * MIN)
        assertEquals(1, settings.stored.maxPausesPerDay)
        assertEquals(listOf(AuditType.WEAKENING_QUEUED, AuditType.POLICY_STRENGTHENED), logged)
    }

    @Test
    fun `putting a dial back where it was drops the waiting change and logs nothing new`() = runBlocking {
        queue.submit(Dial.PAUSE_COOLDOWN, 0, NOW)
        queue.submit(Dial.PAUSE_COOLDOWN, 60, NOW)
        assertTrue(pending.rows.isEmpty())
        assertEquals(listOf(AuditType.WEAKENING_QUEUED), logged)
    }

    @Test
    fun `dials wait side by side and one can be cancelled`() = runBlocking {
        queue.submit(Dial.PAUSE_COOLDOWN, 0, NOW)
        queue.submit(Dial.LOOSENING_DELAY, 0, NOW)
        queue.cancel(pending.rows.single { it.targetId == Dial.LOOSENING_DELAY.id })
        queue.applyDue(NOW + 60 * MIN)
        assertEquals(0, settings.stored.cooldownSeconds)
        assertEquals(60, settings.stored.weakeningDelayMinutes)
    }

    @Test
    fun `with the delay at nothing a dial loosens at once and is still logged as one`() = runBlocking {
        settings.stored = settings.stored.copy(weakeningDelayMinutes = 0)
        assertEquals(Outcome.AppliedNow, queue.submit(Dial.PAUSES_PER_DAY, 10, NOW))
        assertEquals(10, settings.stored.maxPausesPerDay)
        assertEquals(listOf(AuditType.WEAKENING_APPLIED), logged)
    }

    @Test
    fun `a value past the end of a dial is held at the end`() = runBlocking {
        queue.submit(Dial.LOOSENING_DELAY, Int.MAX_VALUE, NOW)
        assertEquals(Dial.LOOSENING_DELAY.range.last, settings.stored.weakeningDelayMinutes)
    }

    @Test
    fun `a waiting change for a dial this build does not know is dropped`() = runBlocking {
        pending.insert(PendingChange.dial(Dial.PAUSE_COOLDOWN, 0, NOW, "", NOW).copy(targetId = "setting:gone"))
        val before = settings.stored
        queue.applyDue(NOW)
        assertEquals(before, settings.stored)
        assertTrue(pending.rows.isEmpty())
    }

    @Test
    fun `a rule edit carries no dial value`() {
        assertNull(PendingChange.deletion("web:reddit.com", NOW, "", NOW).settingValue)
    }
}
