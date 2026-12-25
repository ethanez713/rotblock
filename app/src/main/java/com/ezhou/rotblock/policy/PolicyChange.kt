package com.ezhou.rotblock.policy

enum class ChangeDirection { STRENGTHENING, WEAKENING, NEUTRAL }

/**
 * Decides whether a policy edit tightens the rules or loosens them.
 *
 * This is the asymmetry the whole app turns on: tightening applies instantly, loosening waits.
 * That way a decision made calmly takes effect immediately, and a decision made while you are
 * itching to scroll has to survive an hour before it counts for anything.
 *
 * The deliberate choices:
 * - **Any weakening dimension makes the whole edit a weakening.** Raising a quota while also
 *   adding friction is still delayed. Mixed edits fail closed.
 * - **Disabling is the most permissive state there is**, more so than any quota, because it turns
 *   the rule off entirely.
 * - **Dropping a member from a group is a weakening**, for the same reason removing a rule is:
 *   that target stops being covered by this allowance. Adding one is a strengthening. A group
 *   whose members merely *moved* -- one dropped, one added -- is therefore a weakening, which is
 *   the same fail-closed reading a schedule that moved gets, and for the same reason: the edit
 *   somebody makes at 9pm is the one that drops the site they want.
 * - **A longer sitting is a weakening even at the same ratio.** Three minutes an hour and an hour a
 *   day let through nearly the same fraction, and only one of them is an hour of scrolling tonight.
 * - **A schedule that merely moved counts as a weakening.** Comparing how many hours each covers
 *   would call "block it 9-to-5" and "block it 5-to-1am" the same edit, and the second one is
 *   exactly the edit somebody makes at 9pm. So the only instant schedule change is one whose new
 *   hours are a superset of the old ones; anything else waits.
 */
object PolicyChange {

    /**
     * Fraction of time the policy lets through *while it is live*: 0.0 for a hard block, 1.0 for
     * "always allowed", and [Double.MAX_VALUE] for a disabled rule. Higher means more permissive.
     *
     * Deliberately blind to the schedule, which is its own dimension in [classify] -- folding the
     * two together would let a widened quota be paid for with narrowed hours.
     */
    fun permissiveness(policy: Policy): Double {
        if (!policy.enabled) return Double.MAX_VALUE
        val quota = policy.quotaSeconds ?: return 0.0
        if (policy.windowSeconds <= 0) return 0.0
        return quota.toDouble() / policy.windowSeconds.toDouble()
    }

    fun classify(old: Policy?, new: Policy?): ChangeDirection {
        if (old == null && new == null) return ChangeDirection.NEUTRAL
        // Adding a rule where there was none tightens things, apart from [undercutsGroups].
        if (old == null) return ChangeDirection.STRENGTHENING
        // Removing a rule is the largest weakening available.
        if (new == null) return ChangeDirection.WEAKENING

        val oldPerm = permissiveness(old)
        val newPerm = permissiveness(new)

        // Only meaningful while the rule is on either side of the edit. Switching a rule *on* with
        // hours attached is a strengthening however narrow those hours are, and comparing them
        // against the always-on schedule an off rule happens to store would call it the opposite.
        val bothOn = old.enabled && new.enabled
        val hoursLost = bothOn && !new.schedule.coversAllOf(old.schedule)
        val hoursGained = bothOn && !old.schedule.coversAllOf(new.schedule)

        val longerSitting = bothOn && (new.quotaSeconds ?: 0) > (old.quotaSeconds ?: 0)

        // Unlike the schedule, membership is compared whether or not the rule is on. Switching a
        // group off is already the largest weakening [permissiveness] can express, and switching
        // one on with members attached is a strengthening on that count alone -- so there is no
        // always-on default here to compare against and mis-read, the way an off rule's stored
        // schedule would be.
        val membersLost = !new.members.containsAll(old.members)
        val membersGained = !old.members.containsAll(new.members)

        val weakens = newPerm > oldPerm ||
            longerSitting ||
            new.frictionSeconds < old.frictionSeconds ||
            new.poolSeconds > old.poolSeconds ||
            (old.grayscale && !new.grayscale) ||
            hoursLost ||
            membersLost
        if (weakens) return ChangeDirection.WEAKENING

        val strengthens = newPerm < oldPerm ||
            new.frictionSeconds > old.frictionSeconds ||
            new.poolSeconds < old.poolSeconds ||
            (!old.grayscale && new.grayscale) ||
            hoursGained ||
            membersGained
        return if (strengthens) ChangeDirection.STRENGTHENING else ChangeDirection.NEUTRAL
    }

    /**
     * Whether [new] comes into force, at any hour, asking for less than [stored]'s groups already do
     * on its target.
     *
     * [classify] sees one rule and calls a new or re-enabled one a strengthening, or one with longer
     * hours. But a target's own pool, wait and colour outrank its groups', so it can also lift what
     * they were holding. An edit of a rule at hours it was already live is not this case: [classify]
     * weighs that on its own.
     */
    fun undercutsGroups(old: Policy?, new: Policy, stored: List<Policy>): Boolean {
        val alreadyInForce = old?.enabled == true && old.schedule.coversAllOf(new.schedule)
        return new.enabled && !alreadyInForce && heldToGroups(new, stored) != new
    }

    /** [policy] with no pool, and at least the wait and the colour drain, of the groups covering it. */
    fun heldToGroups(policy: Policy, stored: List<Policy>): Policy {
        val groups = stored.filter { it.kind == TargetKind.GROUP && it.enabled && policy.id in it.members }
        if (groups.isEmpty()) return policy
        return policy.copy(
            poolSeconds = 0,
            frictionSeconds = maxOf(policy.frictionSeconds, groups.maxOf { it.frictionSeconds }),
            grayscale = policy.grayscale || groups.any { it.grayscale },
        )
    }

    /** A short human description of an edit, for the queue UI and the audit log. */
    fun describe(old: Policy?, new: Policy?): String = when {
        old != null && new == null -> "Remove the policy for ${old.label}"
        old == null && new != null -> "Add a policy for ${new.label}"
        old != null && new != null && old.enabled && !new.enabled -> "Turn off ${new.label}"
        old != null && new != null && !old.enabled && new.enabled -> "Turn on ${new.label}"
        new != null -> "Change ${new.label} to ${describeAllowance(new)}"
        else -> "Change a policy"
    }

    private fun describeAllowance(policy: Policy): String {
        val allowance = policy.quotaSeconds
            ?.let { "${it / 60} min per ${formatWindowSeconds(policy.windowSeconds)}" }
            ?: "a full block"
        val pooled = if (policy.poolSeconds > 0) "$allowance, ${policy.poolSeconds / 60} min free daily" else allowance
        val hours = policy.schedule.describe() ?: return pooled
        return "$pooled, $hours"
    }
}
