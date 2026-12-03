package dev.sonolink.check.rules

import dev.sonolink.check.cards.Suit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckRulesDoublingTest {
    private val four = listOf("7H 7S 7C 7D AH AS AC X1 X2 5H 5S 9D JH JC KC", "3C 4C", "8C 9C", "10D 6D")

    @Test
    fun cardsArePlacedInTheGivenOrderAndTheLastIsOnTop() {
        val s = table(four, top = "5D").play("5S 5H")
        assertEquals(listOf(c("5S"), c("5H")), s.discard.takeLast(2))
        assertEquals(Suit.HEARTS, s.activeSuit)
        assertEquals(1, s.current)
    }

    @Test
    fun firstCardMustBeLegalOnItsOwn() {
        val s = table(four, top = "9H")
        assertEquals(RuleError.DOES_NOT_MATCH, s.errorOf("5S 5H"))
        assertNull(s.errorOf("5H 5S"))
    }

    @Test
    fun sevensAddTwoEach() {
        val s = table(four, top = "9H").play("7H 7S 7C 7D")
        assertEquals(8, s.pendingPenalty)
        assertEquals(Suit.DIAMONDS, s.activeSuit)
    }

    @Test
    fun twoJokersAddEight() {
        val s = table(four, top = "9H").play("X1 X2")
        assertEquals(8, s.pendingPenalty)
        assertNull(s.activeSuit)
    }

    @Test
    fun acesSkipOnePlayerEachAndWrapAround() {
        val two = table(four, top = "9H").play("AH AS")
        assertEquals(3, two.current)
        assertEquals(2, two.lastMove?.skipped)
        val three = table(four, top = "9H").play("AH AS AC")
        assertEquals(0, three.current)
    }

    @Test
    fun acesWrapPastPlayersWhoAreOut() {
        val s = table(four, top = "9H").out(2).play("AH AS")
        // Seats 1 and 3 are skipped (2 is out), so seat 0 plays again.
        assertEquals(0, s.current)
    }

    @Test
    fun jacksGiveOneCommand() {
        val s = table(four, top = "9H").play("JH JC", command = Suit.SPADES)
        assertEquals(Suit.SPADES, s.activeSuit)
        assertEquals(0, s.pendingPenalty)
    }

    @Test
    fun twosGiveOneBlock() {
        val s = table(listOf("7H KC", "2C 2D 3D", "8C"), top = "9H").play("7H").play("2C 2D")
        assertEquals(0, s.pendingPenalty)
        assertEquals(Suit.DIAMONDS, s.activeSuit)
        assertEquals(2, s.current)
    }

    @Test
    fun illegalMixesAreRejected() {
        val s = table(four, top = "9H")
        assertEquals(RuleError.MIXED_RANKS, s.errorOf("7H X1"))
        assertEquals(RuleError.MIXED_RANKS, s.errorOf("5H 9D"))
        assertEquals(RuleError.MIXED_RANKS, s.errorOf("AH 7H"))
    }

    @Test
    fun legalPlaysIncludeEveryDoubling() {
        val s = table(four, top = "9H")
        val sevens = CheckRules.legalPlays(s).filter { it.cards[0].rank == 7 }
        // 7H is the only legal first seven; sizes 1..4 with every last card.
        assertEquals(setOf(c("7H")), sevens.map { it.cards[0] }.toSet())
        assertEquals(setOf(1, 2, 3, 4), sevens.map { it.cards.size }.toSet())
        assertEquals(1 + 3 + 3 * 2 + 3, sevens.size)
    }
}
