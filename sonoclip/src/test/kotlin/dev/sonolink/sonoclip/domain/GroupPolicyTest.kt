package dev.sonolink.sonoclip.domain

import dev.sonolink.core.util.SessionId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupPolicyTest {
    private fun g(id: Int, members: Int = 1, age: Int = 10, protected: Boolean = false, keyTag: Int? = null) =
        GroupView(SessionId(id), members, age, protected, keyTag)

    private val open = GroupPolicy(myKeyTag = null)

    @Test
    fun compatibilityMatrix() {
        val coded = GroupPolicy(myKeyTag = 0x1234)
        assertTrue(open.compatible(g(1)))
        assertFalse(open.compatible(g(2, protected = true, keyTag = 0x1234)))
        assertTrue(coded.compatible(g(3, protected = true, keyTag = 0x1234)))
        assertFalse(coded.compatible(g(4, protected = true, keyTag = 0x9999)))
        assertFalse(coded.compatible(g(5)))
    }

    @Test
    fun initialChoicePrefersMembersThenAgeThenLowerId() {
        assertEquals(Decision.Create, open.initialChoice(emptyList()))
        assertEquals(Decision.Create, open.initialChoice(listOf(g(1, protected = true, keyTag = 7))))
        val best = g(9, members = 3, age = 5)
        assertEquals(Decision.Join(best), open.initialChoice(listOf(g(1, members = 2, age = 100), best, g(2))))
        val older = g(8, members = 2, age = 50)
        assertEquals(Decision.Join(older), open.initialChoice(listOf(g(1, members = 2, age = 49), older)))
        val lowId = g(3, members = 2, age = 50)
        assertEquals(Decision.Join(lowId), open.initialChoice(listOf(g(4, members = 2, age = 50), lowId)))
        // An incompatible bigger group is ignored.
        val plain = g(5)
        assertEquals(Decision.Join(plain), open.initialChoice(listOf(g(6, 4, protected = true, keyTag = 1), plain)))
    }

    @Test
    fun aloneMovesOnlyToAGroupRankedAbove() {
        val mine = g(50, members = 1, age = 20)
        assertEquals(Decision.Stay, open.recheck(mine, emptyList()))
        assertEquals(Decision.Join(g(10, age = 19)), open.recheck(mine, listOf(g(10, age = 19))), "lower id")
        assertEquals(Decision.Join(g(10, age = 20)), open.recheck(mine, listOf(g(10, age = 20))), "same age, lower id")
        assertEquals(Decision.Stay, open.recheck(mine, listOf(g(60, age = 30))), "higher id, even if older")
        assertEquals(Decision.Join(g(70, 2, 1)), open.recheck(mine, listOf(g(70, 2, 1))), "more members")
        assertEquals(
            Decision.Join(g(80, 3, 5)),
            open.recheck(mine, listOf(g(10, age = 99), g(70, 2, 1), g(80, 3, 5))),
            "best of the groups ranked above",
        )
        assertEquals(Decision.Stay, open.recheck(mine, listOf(mine.copy(ageSec = 99))), "own group in the list")
        assertEquals(
            Decision.Stay,
            open.recheck(mine, listOf(g(70, 3, 100, protected = true, keyTag = 1))),
            "incompatible",
        )
    }

    @Test
    fun twoLoneGroupsNeverBothMove() {
        for (ageA in 0..5) for (ageB in 0..5) for ((idA, idB) in listOf(1 to 2, 2 to 1)) {
            val a = g(idA, age = ageA)
            val b = g(idB, age = ageB)
            val moves = listOf(open.recheck(a, listOf(b)), open.recheck(b, listOf(a))).count { it is Decision.Join }
            assertEquals(1, moves, "ages $ageA/$ageB ids $idA/$idB")
        }
    }

    @Test
    fun groupsOfTwoOrMoreNeverMove() {
        val mine = g(50, members = 2, age = 1)
        assertEquals(Decision.Stay, open.recheck(mine, listOf(g(1, members = 6, age = 999))))
        assertEquals(Decision.Stay, open.recheck(mine.copy(members = 5), listOf(g(1, members = 6))))
    }

    @Test
    fun recheckIntervals() {
        assertEquals(5_000, open.recheckIntervalMs(0))
        assertEquals(5_000, open.recheckIntervalMs(59_999))
        assertEquals(20_000, open.recheckIntervalMs(60_000))
        assertEquals(20_000, open.recheckIntervalMs(600_000))
    }
}
