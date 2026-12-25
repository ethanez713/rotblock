package com.ezhou.rotblock

import com.ezhou.rotblock.policy.BlockReason
import com.ezhou.rotblock.policy.Decision
import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.PolicyEngine
import com.ezhou.rotblock.policy.Schedule
import com.ezhou.rotblock.policy.TargetKind
import com.ezhou.rotblock.policy.TimeBlock
import com.ezhou.rotblock.policy.containerOf
import com.ezhou.rotblock.policy.coverageByTarget
import com.ezhou.rotblock.policy.enforceableTarget
import com.ezhou.rotblock.policy.surroundingsOf
import com.ezhou.rotblock.policy.targetsCharged
import com.ezhou.rotblock.policy.websiteMatchersOf
import com.ezhou.rotblock.quota.UsageSession
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val HOUR = 60 * MIN

/** Noon UTC, a Friday. */
private const val NOON = 1_800_014_400_000L
private const val SITE = "web:reddit.com"
private const val PART = "web:reddit.com/r/aww"
private const val BROWSER_PKG = "com.android.chrome"
private const val BROWSER = "app:$BROWSER_PKG"

private fun rule(
    id: String,
    quotaMinutes: Int? = null,
    frictionSeconds: Int = 0,
    grayscale: Boolean = false,
    poolMinutes: Int = 0,
    schedule: Schedule = Schedule.ALWAYS,
    members: List<String> = emptyList(),
    enabled: Boolean = true,
) = Policy(
    id = id,
    kind = Policy.kindOf(id)!!,
    matcher = id.substringAfter(':'),
    label = id,
    enabled = enabled,
    quotaSeconds = quotaMinutes?.let { it * 60 },
    frictionSeconds = frictionSeconds,
    grayscale = grayscale,
    poolSeconds = poolMinutes * 60,
    schedule = schedule,
    members = members,
)

/** Hours that ended before [NOON]. */
private val MORNING = Schedule(listOf(TimeBlock(TimeBlock.WEEKDAYS or TimeBlock.WEEKENDS, 6 * 60, 8 * 60)))

/** A page is inside its browser and a feed inside its app, so both have to let it through. */
class ScreenVerdictTest {

    private val siteUse = mutableListOf<UsageSession>()
    private val partUse = mutableListOf<UsageSession>()
    private val browserUse = mutableListOf<UsageSession>()

    private fun judge(
        vararg policies: Policy,
        paused: Map<String, Long> = emptyMap(),
        workoutUntilMs: Long? = null,
        targetId: String = SITE,
    ): PolicyEngine.ScreenVerdict {
        val covering = coverageByTarget(policies.filter { it.enabled })
        val websiteMatchers = websiteMatchersOf(policies.toList())
        return PolicyEngine.evaluateScreen(
            targetId = targetId,
            surroundings = surroundingsOf(targetId, BROWSER_PKG, websiteMatchers),
            policiesCovering = { covering[it].orEmpty() },
            pausedUntil = { paused[it] ?: 0L },
            sessionsFor = { policy ->
                targetsCharged(policy, websiteMatchers).flatMap {
                    when (it) {
                        PART -> partUse
                        SITE -> siteUse
                        BROWSER -> siteUse + browserUse
                        else -> emptyList()
                    }
                }
            },
            workoutUntilMs = workoutUntilMs,
            nowMs = NOON,
            dayStartHour = 4,
            tz = TimeZone.getTimeZone("UTC"),
        )
    }

    private fun minutesAgo(from: Int, length: Int) =
        UsageSession(NOON - from * MIN, NOON - from * MIN + length * MIN)

    private val PolicyEngine.ScreenVerdict.decision get() = verdict.decision

    @Test
    fun `a mild rule on a site does not lift a hard block on the browser`() {
        val v = judge(rule(SITE, quotaMinutes = 30), rule(BROWSER))
        assertEquals(BlockReason.HARD_BLOCK, (v.decision as Decision.Blocked).reason)
        assertEquals(BROWSER, v.verdict.governing?.id)
        assertEquals("the way out is out of the browser", BROWSER, v.subjectId)
    }

    @Test
    fun `a hard block on the site stands inside a browser with time left`() {
        val v = judge(rule(SITE), rule(BROWSER, quotaMinutes = 30))
        assertTrue(v.decision is Decision.Blocked)
        assertEquals(SITE, v.subjectId)
    }

    @Test
    fun `with time left on both the countdown is the one that runs out first`() {
        browserUse += minutesAgo(from = 30, length = 25)
        val v = judge(rule(SITE, quotaMinutes = 20), rule(BROWSER, quotaMinutes = 30))
        val d = v.decision as Decision.Allowed
        assertEquals(5 * MIN, d.remainingMs)
        assertEquals(BROWSER, v.verdict.governing?.id)
        assertEquals(NOON + 5 * MIN, d.recheckAtMs)
    }

    @Test
    fun `a group around the browser counts as the browser's rule`() {
        val v = judge(rule(SITE, quotaMinutes = 30), rule("group:web", members = listOf(BROWSER)))
        assertTrue(v.decision is Decision.Blocked)
        assertEquals("group:web", v.verdict.governing?.id)
    }

    @Test
    fun `free time on a site does not open a blocked browser, and free time on the browser does`() {
        assertTrue(judge(rule(SITE, poolMinutes = 20), rule(BROWSER)).decision is Decision.Blocked)
        val v = judge(rule(SITE, quotaMinutes = 30), rule(BROWSER, poolMinutes = 20))
        assertEquals(20 * MIN, (v.decision as Decision.Allowed).remainingMs)
    }

    @Test
    fun `putting a site with free time in the browser's group does not open it`() {
        val group = rule("group:web", members = listOf(BROWSER, SITE))
        assertTrue(judge(rule(SITE, poolMinutes = 20), group).decision is Decision.Blocked)
    }

    @Test
    fun `a site rule outside its hours leaves the browser's rule standing`() {
        assertTrue(judge(rule(SITE, schedule = MORNING), rule(BROWSER)).decision is Decision.Blocked)
        val v = judge(rule(SITE, schedule = MORNING), rule(BROWSER, quotaMinutes = 30, frictionSeconds = 9))
        assertTrue(v.decision is Decision.Allowed)
        assertEquals(9, v.verdict.frictionSeconds)
    }

    @Test
    fun `the site's own rule keeps its wait and its colour`() {
        val v = judge(
            rule(SITE, quotaMinutes = 30, frictionSeconds = 3),
            rule(BROWSER, quotaMinutes = 30, frictionSeconds = 20, grayscale = true),
        ).verdict
        assertEquals(3, v.frictionSeconds)
        assertFalse(v.grayscale)
    }

    @Test
    fun `with only a group on the site the browser's wait and colour still apply`() {
        val v = judge(
            rule("group:feeds", quotaMinutes = 30, frictionSeconds = 3, members = listOf(SITE)),
            rule(BROWSER, quotaMinutes = 30, frictionSeconds = 20, grayscale = true),
        ).verdict
        assertEquals(20, v.frictionSeconds)
        assertEquals(BROWSER, v.frictionFrom?.id)
        assertTrue(v.grayscale)
    }

    @Test
    fun `pausing the site opens it inside a blocked browser`() {
        val until = NOON + 10 * MIN
        val v = judge(rule(SITE), rule(BROWSER), paused = mapOf(SITE to until))
        val d = v.decision as Decision.Allow
        assertEquals(until, d.pausedUntilMs)
        assertEquals(until, d.recheckAtMs)
        assertEquals(SITE, v.subjectId)
    }

    @Test
    fun `pausing the browser leaves the site's own rule in force`() {
        val paused = mapOf(BROWSER to NOON + 10 * MIN)
        val v = judge(rule(SITE), rule(BROWSER), paused = paused)
        assertTrue(v.decision is Decision.Blocked)
        assertEquals(SITE, v.subjectId)
        assertTrue(judge(rule(SITE, quotaMinutes = 30), rule(BROWSER), paused = paused).decision is Decision.Allowed)
    }

    @Test
    fun `a pause on the browser alone is counted down as the browser's`() {
        val until = NOON + 10 * MIN
        val v = judge(rule(SITE, schedule = MORNING), rule(BROWSER), paused = mapOf(BROWSER to until))
        assertEquals(until, (v.decision as Decision.Allow).pausedUntilMs)
        assertEquals(BROWSER, v.subjectId)
    }

    @Test
    fun `a mild rule on part of a site does not lift the block on the whole of it`() {
        val v = judge(rule(PART, quotaMinutes = 30, poolMinutes = 20), rule(SITE), targetId = PART)
        assertEquals(BlockReason.HARD_BLOCK, (v.decision as Decision.Blocked).reason)
        assertEquals("the pause on offer is the site's", SITE, v.subjectId)
    }

    @Test
    fun `a block on part of a site stands inside a mild one, and only there`() {
        val rules = arrayOf(rule(PART), rule(SITE, quotaMinutes = 30))
        assertEquals(PART, judge(*rules, targetId = PART).subjectId)
        assertTrue(judge(*rules, targetId = PART).decision is Decision.Blocked)
        assertTrue(judge(*rules, targetId = SITE).decision is Decision.Allowed)
    }

    @Test
    fun `time on part of a site is charged to the whole of it, not the other way round`() {
        partUse += minutesAgo(from = 30, length = 10)
        siteUse += minutesAgo(from = 15, length = 5)
        val rules = arrayOf(rule(PART, quotaMinutes = 40), rule(SITE, quotaMinutes = 30))
        assertEquals(15 * MIN, (judge(*rules, targetId = SITE).decision as Decision.Allowed).remainingMs)
        assertEquals(15 * MIN, (judge(*rules, targetId = PART).decision as Decision.Allowed).remainingMs)
        assertEquals(30 * MIN, (judge(rules[0], targetId = PART).decision as Decision.Allowed).remainingMs)
    }

    @Test
    fun `between a site and part of it the longer wait and the drained colour win`() {
        val strict = rule(SITE, quotaMinutes = 30, frictionSeconds = 20, grayscale = true)
        val v = judge(rule(PART, quotaMinutes = 30, frictionSeconds = 3), strict, targetId = PART).verdict
        assertEquals(20, v.frictionSeconds)
        assertTrue(v.grayscale)
    }

    @Test
    fun `pausing the whole site leaves the block on part of it, and pausing the part opens it`() {
        val until = NOON + 10 * MIN
        val rules = arrayOf(rule(PART), rule(SITE), rule(BROWSER))
        assertEquals(PART, judge(*rules, paused = mapOf(SITE to until), targetId = PART).subjectId)
        val opened = judge(*rules, paused = mapOf(PART to until), targetId = PART)
        assertEquals(until, (opened.decision as Decision.Allow).pausedUntilMs)
        assertEquals(until, (judge(*rules, paused = mapOf(SITE to until)).decision as Decision.Allow).pausedUntilMs)
    }

    @Test
    fun `the soonest deadline of either is the one to be awake for`() {
        siteUse += minutesAgo(from = 50, length = 30)
        val v = judge(rule(SITE, quotaMinutes = 30), rule(BROWSER))
        assertNull((v.decision as Decision.Blocked).liftsAtMs)
        assertTrue(v.decision.recheckAtMs!! in NOON + 1..NOON + HOUR)
    }

    @Test
    fun `a workout is answered for the page itself`() {
        val v = judge(rule(SITE, quotaMinutes = 30), rule(BROWSER), workoutUntilMs = NOON + HOUR)
        assertEquals(BlockReason.WORKOUT_MODE, (v.decision as Decision.Blocked).reason)
        assertEquals(SITE, v.subjectId)
    }

    @Test
    fun `an app and an uncovered page are judged on their own`() {
        assertEquals(BROWSER, judge(rule(BROWSER), targetId = BROWSER).subjectId)
        val alone = judge(rule(SITE, quotaMinutes = 30))
        assertEquals(30 * MIN, (alone.decision as Decision.Allowed).remainingMs)
        assertTrue(judge(rule(SITE, quotaMinutes = 30), rule(BROWSER, enabled = false)).decision is Decision.Allowed)
    }

    @Test
    fun `only a page or a feed is inside something`() {
        assertEquals(BROWSER, containerOf(SITE, BROWSER_PKG))
        assertEquals("app:com.example.video", containerOf("feed:shorts", "com.example.video"))
        assertNull(containerOf(BROWSER, BROWSER_PKG))
        assertNull(containerOf(SITE, null))
    }

    @Test
    fun `a feed no rule covers is enforced as the app it is in`() {
        val covered = setOf(BROWSER)
        assertEquals(BROWSER, enforceableTarget("feed:shorts", BROWSER) { it in covered })
        assertEquals("feed:shorts", enforceableTarget("feed:shorts", BROWSER) { true })
        assertNull(enforceableTarget("feed:shorts", BROWSER) { false })
        assertNull(enforceableTarget("feed:shorts", null) { it in covered })
    }
}
