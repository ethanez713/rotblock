package com.ezhou.rotblock.policy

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
 * The time [policy] charges for a visit to [targetId]. A group's usage is the union of its
 * members', which is why groups cost the ledger nothing: time is recorded against the target in
 * front, so a minute on one site counts for its own rule and for every group holding it, at once.
 */
fun UsageLedger.sessionsCharged(policy: Policy, targetId: String, nowMs: Long): List<UsageSession> =
    if (policy.kind == TargetKind.GROUP) {
        policy.chargedTargets.flatMap { sessionsFor(it, nowMs) }
    } else {
        sessionsFor(targetId, nowMs)
    }
