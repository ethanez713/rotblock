package com.ezhou.rotblock.pause

/**
 * Every pause deadline in force, as one value, so a reader on another thread never sees a deadline
 * from one write beside an anchor from another.
 *
 * The narrow scopes are entries in [targets]: "this app" is one, "this group" is one per member.
 * "Everything" is [untilMs] instead.
 */
data class PauseState(
    val untilMs: Long = 0L,
    val targets: Map<String, Long> = emptyMap(),
    /**
     * Grant times, for the pause squircle to drain its border against. Display only: nothing in
     * enforcement reads either, and 0 means the pause has no anchor.
     */
    val sinceMs: Long = 0L,
    val targetsSince: Map<String, Long> = emptyMap(),
) {
    /**
     * When blocking is relaxed for [targetId] until: the later of the global pause and this
     * target's own, or 0 if neither was ever set. The one number enforcement folds.
     */
    fun untilFor(targetId: String): Long = maxOf(untilMs, targets[targetId] ?: 0L)

    /** The grant time of whichever pause [untilFor] answers with. */
    fun sinceFor(targetId: String): Long =
        if ((targets[targetId] ?: 0L) > untilMs) targetsSince[targetId] ?: 0L else sinceMs

    /** The scoped pauses still in the future, global excluded. */
    fun activeTargets(nowMs: Long): Map<String, Long> = targets.filterValues { it > nowMs }

    /**
     * Adds [addMs] to a pause of [scope], from now or from the end of one already running: asking
     * again never shortens it, and keeps the original grant so the border drains over the whole span.
     */
    fun extended(scope: PauseScope, addMs: Long, nowMs: Long): PauseState = when (scope) {
        PauseScope.Everything -> copy(
            untilMs = maxOf(untilMs, nowMs) + addMs,
            sinceMs = if (untilMs > nowMs) sinceMs else nowMs,
        )
        is PauseScope.Scoped -> {
            val live = activeTargets(nowMs)
            copy(
                targets = live + scope.targets.associateWith { maxOf(live[it] ?: 0L, nowMs) + addMs },
                targetsSince = targetsSince.filterKeys { it in live } +
                    scope.targets.filter { it !in live }.associateWith { nowMs },
            )
        }
    }

    /** Drops the pauses on [ids], and any already elapsed, so the map cannot grow without bound. */
    fun without(ids: Collection<String>, nowMs: Long): PauseState {
        val left = activeTargets(nowMs) - ids.toSet()
        return copy(targets = left, targetsSince = targetsSince.filterKeys { it in left })
    }
}
