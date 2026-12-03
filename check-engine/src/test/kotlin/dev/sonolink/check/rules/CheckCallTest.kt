package dev.sonolink.check.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckCallTest {
    private val s = table(listOf("5H 6H", "3C 4C"), top = "9H")

    @Test
    fun announcedCheckLeavesOneCard() {
        val after = s.play("5H", check = true)
        assertEquals(listOf(c("6H")), after.hand(0))
        assertTrue(after.players[0].checkCalled)
        assertFalse(after.lastMove?.forgotCheck ?: true)
    }

    @Test
    fun forgottenCheckCostsTwoCards() {
        val after = s.play("5H")
        assertEquals(3, after.hand(0).size)
        assertFalse(after.players[0].checkCalled)
        assertTrue(after.lastMove?.forgotCheck ?: false)
        assertEquals(2, after.lastMove?.cardsDrawn)
        assertEquals(1, after.current)
        assertEquals(54, after.cardCount())
    }

    @Test
    fun forgottenCheckAfterADoubling() {
        val after = table(listOf("5H 5S 6H", "3C"), top = "9H").play("5H 5S")
        assertEquals(3, after.hand(0).size)
        assertTrue(after.lastMove?.forgotCheck ?: false)
    }

    @Test
    fun announcementWithoutOneCardLeftHasNoEffect() {
        val after = table(listOf("5H 6H 7D", "3C"), top = "9H").play("5H", check = true)
        assertEquals(2, after.hand(0).size)
        assertFalse(after.players[0].checkCalled)
        assertFalse(after.lastMove?.forgotCheck ?: true)
    }

    @Test
    fun checkBadgeIsClearedWhenThePlayerDraws() {
        val one = s.play("5H", check = true).draw().draw()
        assertEquals(2, one.hand(0).size)
        assertFalse(one.players[0].checkCalled)
    }

    @Test
    fun winningNeedsNoAnnouncement() {
        val after = table(listOf("5H", "3C"), top = "9H").play("5H")
        assertEquals(0, after.winner)
        assertEquals(0, after.hand(0).size)
    }
}
