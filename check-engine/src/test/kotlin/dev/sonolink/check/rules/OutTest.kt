package dev.sonolink.check.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OutTest {
    private val three = listOf("7H KC", "3C 4C 5D", "8C 9C")

    @Test
    fun currentPlayerOutPassesTheTurnAndClearsThePenalty() {
        val s = table(three, top = "9H").play("7H")
        val pileBefore = s.drawPile
        val after = s.out(1)
        assertTrue(after.players[1].out)
        assertEquals(emptyList(), after.hand(1))
        assertEquals(pileBefore + cards("3C 4C 5D"), after.drawPile)
        assertEquals(0, after.pendingPenalty)
        assertEquals(2, after.current)
        assertNull(after.winner)
        assertEquals(54, after.cardCount())
    }

    @Test
    fun otherPlayerOutKeepsTheTurn() {
        val after = table(three, top = "9H").out(2)
        assertEquals(0, after.current)
        assertEquals(1, after.draw().current)
        assertEquals(0, after.draw().draw().current)
    }

    @Test
    fun lastPlayerStandingWins() {
        val after = table(three, top = "9H").out(0).out(2)
        assertEquals(1, after.winner)
    }

    @Test
    fun outOfABadSeatIsRejected() {
        val s = table(three, top = "9H")
        assertEquals(RuleError.BAD_SEAT, CheckRules.validate(s, LogEntry.Out(5)))
        val once = s.out(1)
        assertEquals(RuleError.BAD_SEAT, CheckRules.validate(once, LogEntry.Out(1)))
        assertNull(CheckRules.validate(once, LogEntry.Out(2)))
    }
}
