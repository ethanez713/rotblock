package com.ezhou.rotblock.policy

import com.ezhou.rotblock.browser.WebMatcher
import com.ezhou.rotblock.quota.UsageLedger
import com.ezhou.rotblock.quota.UsageSession

/**
 * Indexes policies by what they cover rather than by what they are.
 *
 * The one place group membership is turned into coverage, so nothing downstream has to know a
 * group exists -- it asks what covers the target in front and gets a list.
 */
fun coverageByTarget(policies: List<Policy>): Map<String, List<Policy>> {
    val out = HashMap<String, MutableList<Policy>>()
    for (policy in policies) {
        for (target in policy.chargedTargets) out.getOrPut(target) { mutableListOf() }.add(policy)
    }
    return out
}

/**
 * The website rules worth recognising on a page. A group's website members are among them, or the
 * page is never recognised as a target at all and the group has nothing to cover.
 */
fun websiteMatchersOf(policies: List<Policy>): List<String> {
    val prefix = Policy.targetId(TargetKind.WEBSITE, "")
    return policies.filter { it.enabled }
        .flatMap { it.chargedTargets }
        .filter { it.startsWith(prefix) }
        .map { it.removePrefix(prefix) }
        .distinct()
}

/**
 * The other site rules among [websiteMatchers] that hold everywhere [targetId] does, narrowest first:
 * `youtube.com` for `web:youtube.com/shorts`.
 */
fun sitesAround(targetId: String, websiteMatchers: List<String>): List<String> {
    if (Policy.kindOf(targetId) != TargetKind.WEBSITE) return emptyList()
    val site = targetId.removePrefix(Policy.targetId(TargetKind.WEBSITE, ""))
    return WebMatcher.around(site, websiteMatchers).map { Policy.targetId(TargetKind.WEBSITE, it) }
}

/** Everything whose rules hold on [targetId] as well as its own, from the inside out. */
fun surroundingsOf(targetId: String, foregroundPackage: String?, websiteMatchers: List<String>): List<String> =
    sitesAround(targetId, websiteMatchers) + listOfNotNull(containerOf(targetId, foregroundPackage))

/**
 * The app a page or feed is shown inside, whose rules hold there as well. Null for an app, which is
 * inside nothing.
 */
fun containerOf(targetId: String, foregroundPackage: String?): String? = when (Policy.kindOf(targetId)) {
    TargetKind.WEBSITE, TargetKind.FEED -> foregroundPackage?.let { Policy.targetId(TargetKind.APP, it) }
    TargetKind.APP, TargetKind.GROUP, null -> null
}

/**
 * What to enforce when a read finds [targetId]: that, or the app around it when only the app is
 * covered. A feed is recognised whether or not a rule names it, and without this an app's rule would
 * lapse for as long as its feed was open.
 */
fun enforceableTarget(targetId: String, containerId: String?, isCovered: (String) -> Boolean): String? =
    listOfNotNull(targetId, containerId).firstOrNull(isCovered)

/**
 * The time [policy] is charged for. A group's usage is the union of its members', which is why
 * groups cost the ledger nothing: time is recorded against the target in front, so a minute on one
 * site counts for its own rule and for every group holding it, at once. A site and its browser in
 * one group share sessions, which [com.ezhou.rotblock.quota.RollingQuota] counts once.
 */
fun UsageLedger.sessionsCharged(policy: Policy, websiteMatchers: List<String>, nowMs: Long): List<UsageSession> =
    targetsCharged(policy, websiteMatchers).flatMap { sessionsFor(it, nowMs) }

/** [Policy.chargedTargets] and the narrower sites inside them, whose time is recorded under their own ids. */
fun targetsCharged(policy: Policy, websiteMatchers: List<String>): Set<String> {
    val charged = policy.chargedTargets.toSet()
    if (charged.none { Policy.kindOf(it) == TargetKind.WEBSITE }) return charged
    return charged + websiteMatchers.map { Policy.targetId(TargetKind.WEBSITE, it) }
        .filter { site -> sitesAround(site, websiteMatchers).any { it in charged } }
}
