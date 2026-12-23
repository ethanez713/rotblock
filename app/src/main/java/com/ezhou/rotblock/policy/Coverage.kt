package com.ezhou.rotblock.policy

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
