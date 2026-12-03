package dev.sonolink.sonoclip.domain

import dev.sonolink.core.util.SessionId

/**
 * A group as the policy sees it.
 *
 * @property id session id.
 * @property members member count.
 * @property ageSec age of the group in its last beacon, in seconds.
 * @property protected the group uses a group code.
 * @property keyTag key tag of a protected group, null otherwise.
 */
data class GroupView(val id: SessionId, val members: Int, val ageSec: Int, val protected: Boolean, val keyTag: Int?)

/** What the coordinator should do. */
sealed interface Decision {
    /** Join [group]. */
    data class Join(val group: GroupView) : Decision

    /** Create an own group. */
    data object Create : Decision

    /** Keep the current group. */
    data object Stay : Decision
}

/**
 * Pure decision rules of the automatic group (design §3, K-R1.1-1.2).
 *
 * The best group to join has the most members, then is the oldest, then has the lowest session id. A lone phone
 * moves only to a group that ranks above its own by members, then lower session id: both are known exactly by every
 * phone, so two lone phones never both move and never both stay. Ages are not used for that decision because a
 * beacon's age is rounded down and delayed by channel access (1 to 4 s in the simulator), which made two lone phones
 * created a second apart each believe they were the older one. Groups of 2 or more never move: two established
 * groups in one room stay separate (documented limit).
 *
 * @param myKeyTag key tag of this phone's group code, null when it has none.
 */
class GroupPolicy(private val myKeyTag: Int?) {
    /** True when this phone may join [g]. */
    fun compatible(g: GroupView): Boolean = if (myKeyTag == null) !g.protected else g.protected && g.keyTag == myKeyTag

    /** First decision after listening: the best compatible group, or a new one. */
    fun initialChoice(discovered: List<GroupView>): Decision =
        best(discovered)?.let { Decision.Join(it) } ?: Decision.Create

    /** Decision while in [mine]: move only when alone and a compatible group ranks above it. */
    fun recheck(mine: GroupView, discovered: List<GroupView>): Decision {
        if (mine.members != 1) return Decision.Stay
        val above = discovered.filter { it.id != mine.id && MOVE_ORDER.compare(it, mine) < 0 }
        return best(above)?.let { Decision.Join(it) } ?: Decision.Stay
    }

    /** Wait before the next re-check, given how long the phone has been alone. */
    fun recheckIntervalMs(aloneSinceMs: Long): Long =
        if (aloneSinceMs < FIRST_MINUTE_MS) FAST_RECHECK_MS else SLOW_RECHECK_MS

    private fun best(groups: List<GroupView>): GroupView? = groups.filter(::compatible).minWithOrNull(BETTER_FIRST)

    /** Timing and orderings. */
    companion object {
        /** Re-check interval during the first minute alone. */
        const val FAST_RECHECK_MS: Long = 5_000

        /** Re-check interval after the first minute alone. */
        const val SLOW_RECHECK_MS: Long = 20_000

        private const val FIRST_MINUTE_MS = 60_000L

        /** Sorts the best group to join first: more members, older, lower session id. */
        val BETTER_FIRST: Comparator<GroupView> = compareByDescending<GroupView> { it.members }
            .thenByDescending { it.ageSec }
            .thenBy { it.id.value }

        /** Ranks groups for the move decision: more members, then lower session id (exact on every phone). */
        val MOVE_ORDER: Comparator<GroupView> = compareByDescending<GroupView> { it.members }.thenBy { it.id.value }
    }
}
