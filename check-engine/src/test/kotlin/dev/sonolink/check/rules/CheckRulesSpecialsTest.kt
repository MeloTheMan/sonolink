package dev.sonolink.check.rules

import dev.sonolink.check.cards.Suit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckRulesSpecialsTest {
    private val three = listOf("7H 7S 2C JD X1 AH 5H KC", "3C 4C 5D 6D", "8C 9C 10D")

    @Test
    fun sevenMakesTheNextPlayerDrawTwo() {
        val s = table(three, top = "9H").play("7H")
        assertEquals(2, s.pendingPenalty)
        assertEquals(1, s.current)
        assertEquals(RuleError.MUST_ANSWER_PENALTY, s.errorOf("3C"))
        val after = s.draw()
        assertEquals(6, after.hand(1).size)
        assertEquals(0, after.pendingPenalty)
        assertEquals(2, after.current)
        assertEquals(Suit.HEARTS, after.activeSuit)
        assertEquals(2, after.lastMove?.cardsDrawn)
    }

    @Test
    fun jokerMakesTheNextPlayerDrawFour() {
        val s = table(three, top = "9H").play("X1")
        assertEquals(4, s.pendingPenalty)
        assertNull(s.activeSuit)
        val after = s.draw()
        assertEquals(8, after.hand(1).size)
        assertNull(after.activeSuit)
        assertNull(after.errorOf("8C"))
    }

    @Test
    fun aceSkipsTheNextPlayer() {
        val s = table(three, top = "9H").play("AH")
        assertEquals(2, s.current)
        assertEquals(1, s.lastMove?.skipped)
    }

    @Test
    fun aceWithTwoPlayersReplaysAtOnce() {
        val s = table(listOf("AH 5H KC", "3C 4C"), top = "9H").play("AH")
        assertEquals(0, s.current)
        assertNull(s.errorOf("5H"))
    }

    @Test
    fun jackCommandsASuit() {
        val s = table(three, top = "9H")
        assertEquals(RuleError.DOES_NOT_MATCH, s.errorOf("JD", Suit.CLUBS))
        val onDiamond = table(three, top = "9D")
        assertEquals(RuleError.COMMAND_REQUIRED, onDiamond.errorOf("JD"))
        val after = onDiamond.play("JD", command = Suit.CLUBS)
        assertEquals(Suit.CLUBS, after.activeSuit)
        assertNull(after.errorOf("3C"))
        assertEquals(RuleError.COMMAND_ONLY, after.errorOf("5D"))
    }

    @Test
    fun commandAllowsOnlyTheSuitAJackOrAJoker() {
        val s = table(listOf("KC", "5D JS QD X2 3H"), top = "JD", activeSuit = Suit.HEARTS, current = 1)
        assertEquals(RuleError.COMMAND_ONLY, s.errorOf("5D"))
        assertEquals(RuleError.COMMAND_ONLY, s.errorOf("QD"))
        assertNull(s.errorOf("3H"))
        assertNull(s.errorOf("JS", Suit.SPADES))
        assertNull(s.errorOf("X2"))
    }

    @Test
    fun stackingAddsUpAcrossPlayers() {
        val s = table(listOf("7H KC QC", "7S 3C 4C", "X1 8C 9C"), top = "9H").play("7H").play("7S")
        assertEquals(4, s.pendingPenalty)
        assertEquals(Suit.SPADES, s.activeSuit)
        val afterJoker = s.play("X1")
        assertEquals(8, afterJoker.pendingPenalty)
        assertEquals(0, afterJoker.current)
        val drawn = afterJoker.draw()
        assertEquals(2 + 8, drawn.hand(0).size)
        assertEquals(0, drawn.pendingPenalty)
    }

    @Test
    fun sevenOnAJokerPenaltySetsTheSevensSuit() {
        val s = table(listOf("X1 KC", "7S 3C", "8C"), top = "9H").play("X1").play("7S")
        assertEquals(6, s.pendingPenalty)
        assertEquals(Suit.SPADES, s.activeSuit)
    }

    @Test
    fun twoBlocksAPenaltyWhateverItsSuit() {
        val s = table(listOf("7H KC", "2C 3D 4D", "8C"), top = "9H").play("7H")
        assertNull(s.errorOf("2C"))
        val after = s.play("2C")
        assertEquals(0, after.pendingPenalty)
        assertEquals(Suit.CLUBS, after.activeSuit)
        assertEquals(2, after.current)
        assertEquals(2, after.hand(1).size)
    }

    @Test
    fun jackBlocksThenCommands() {
        val s = table(listOf("X1 KC", "JS 3D 4D", "8C"), top = "9H").play("X1")
        assertEquals(RuleError.COMMAND_REQUIRED, s.errorOf("JS"))
        val after = s.play("JS", command = Suit.DIAMONDS)
        assertEquals(0, after.pendingPenalty)
        assertEquals(Suit.DIAMONDS, after.activeSuit)
    }

    @Test
    fun acesAndPlainCardsCannotAnswerAPenalty() {
        val s = table(listOf("7H KC", "AH 9H 3D", "8C"), top = "7C").play("7H")
        assertEquals(RuleError.MUST_ANSWER_PENALTY, s.errorOf("AH"))
        assertEquals(RuleError.MUST_ANSWER_PENALTY, s.errorOf("9H"))
        assertEquals(emptyList(), CheckRules.legalPlays(s))
    }

    @Test
    fun twoWithoutPenaltyIsAPlainCard() {
        val s = table(listOf("2H KC", "3C 4C"), top = "9H").play("2H")
        assertEquals(0, s.pendingPenalty)
        assertEquals(1, s.current)
        assertEquals(Suit.HEARTS, s.activeSuit)
    }
}
