package com.ezhou.rotblock

import com.ezhou.rotblock.policy.Policy
import com.ezhou.rotblock.policy.TargetKind
import com.ezhou.rotblock.policy.coverageByTarget
import com.ezhou.rotblock.policy.websiteMatchersOf
import org.junit.Assert.assertEquals
import org.junit.Test

private fun rule(
    kind: TargetKind,
    matcher: String,
    members: List<String> = emptyList(),
    enabled: Boolean = true,
) = Policy(
    id = Policy.targetId(kind, matcher),
    kind = kind,
    matcher = matcher,
    label = matcher,
    members = members,
    enabled = enabled,
)

class CoverageTest {

    private val reddit = rule(TargetKind.WEBSITE, "reddit.com")
    private val feeds = rule(TargetKind.GROUP, "feeds", listOf("web:reddit.com", "app:com.example.video"))

    @Test
    fun `a group covers its members and is never itself a target`() {
        val coverage = coverageByTarget(listOf(reddit, feeds))

        assertEquals(setOf("web:reddit.com", "app:com.example.video"), coverage.keys)
        assertEquals(listOf(reddit, feeds), coverage["web:reddit.com"])
        assertEquals(listOf(feeds), coverage["app:com.example.video"])
    }

    @Test
    fun `a site only a group covers is still recognised on a page`() {
        assertEquals(listOf("reddit.com"), websiteMatchersOf(listOf(feeds)))
        assertEquals(listOf("reddit.com"), websiteMatchersOf(listOf(reddit, feeds)))
    }

    @Test
    fun `a switched-off rule recognises nothing`() {
        assertEquals(
            emptyList<String>(),
            websiteMatchersOf(listOf(reddit.copy(enabled = false), feeds.copy(enabled = false))),
        )
    }
}
