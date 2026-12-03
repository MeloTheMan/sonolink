package dev.sonolink.check.rules

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.cards.shuffledDeck
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckRulesBasicTest {
    @Test
    fun newGameDealsOneCardAtATimeAndFlipsAPlainStarter() {
        for (seed in 0L until 100L) {
            for (players in 2..6) {
                val state = CheckRules.newGame(seed, players)
                val deck = shuffledDeck(seed)
                assertEquals(54, state.cardCount(), "seed $seed")
                state.players.forEachIndexed { seat, p ->
                    assertEquals(5, p.hand.size)
                    assertEquals(List(5) { deck[it * players + seat] }, p.hand, "seed $seed seat $seat")
                }
                assertFalse(state.topCard.isSpecial, "seed $seed")
                assertEquals(state.topCard.suit, state.activeSuit)
                assertEquals(0, state.current)
                assertEquals(0, state.pendingPenalty)
                assertNull(state.winner)
            }
        }
        assertEquals(CheckRules.newGame(77, 4), CheckRules.newGame(77, 4))
        assertNotEquals(CheckRules.newGame(77, 4), CheckRules.newGame(78, 4))
    }

    @Test
    fun specialStarterGoesUnderTheDrawPile() {
        val seed = (0L until 1000L).first { shuffledDeck(it)[10].isSpecial && !shuffledDeck(it)[11].isSpecial }
        val deck = shuffledDeck(seed)
        val state = CheckRules.newGame(seed, 2)
        assertEquals(deck[11], state.topCard)
        assertEquals(deck[10], state.drawPile.last())
        assertEquals(deck[12], state.drawPile.first())
    }

    @Test
    fun handSizeVariant() {
        for (size in 3..7) {
            val state = CheckRules.newGame(5, 3, Variants(handSize = size))
            assertTrue(state.players.all { it.hand.size == size })
            assertEquals(54, state.cardCount())
        }
        assertFailsWith<IllegalArgumentException> { Variants(handSize = 8) }
        assertFailsWith<IllegalArgumentException> { CheckRules.newGame(1, 7) }
    }

    @Test
    fun matchSuitOrRank() {
        val s = table(listOf("5H 9D 9S KC", "3C 4C"), top = "9H")
        assertNull(s.errorOf("5H"))
        assertNull(s.errorOf("9D"))
        assertEquals(RuleError.DOES_NOT_MATCH, s.errorOf("KC"))
        val after = s.play("5H")
        assertEquals(c("5H"), after.topCard)
        assertEquals(Suit.HEARTS, after.activeSuit)
        assertEquals(1, after.current)
        assertEquals(cards("9D 9S KC"), after.hand(0))
    }

    @Test
    fun jokerIsPlayableOnAnythingAndAnythingGoesOnAJokerAfterThePenalty() {
        val s = table(listOf("X1 KC", "3C 4C 5D"), top = "9H")
        assertNull(s.errorOf("X1"))
        val afterDraw = s.play("X1").draw()
        assertEquals(0, afterDraw.pendingPenalty)
        assertNull(afterDraw.activeSuit)
        assertEquals(0, afterDraw.current)
        assertNull(afterDraw.errorOf("KC"))
    }

    @Test
    fun jokerOnTopWithoutPenaltyAcceptsAnyCard() {
        val s = table(listOf("KC 3D", "4C"), top = "X2", activeSuit = null)
        assertNull(s.errorOf("KC"))
        assertNull(s.errorOf("3D"))
    }

    @Test
    fun voluntaryDrawEndsTheTurnEvenWhenAPlayIsPossible() {
        val s = table(listOf("5H", "3C"), top = "9H")
        val after = s.draw()
        assertEquals(2, after.hand(0).size)
        assertEquals(s.drawPile.first(), after.hand(0).last())
        assertEquals(1, after.current)
        assertEquals(s.topCard, after.topCard)
        assertEquals(1, after.lastMove?.cardsDrawn)
    }

    @Test
    fun emptyDrawPileIsReshuffledDeterministicallyKeepingTheTopCard() {
        val s = table(listOf("5H", "3C"), top = "9H", drawPile = "")
        val discardBefore = s.discard.size
        val after = s.draw()
        assertEquals(1, after.reshuffles)
        assertEquals(listOf(c("9H")), after.discard)
        assertEquals(discardBefore - 2, after.drawPile.size)
        assertEquals(2, after.hand(0).size)
        assertEquals(54, after.cardCount())
        assertEquals(after, s.draw())
    }

    @Test
    fun drawIsSkippedWhenNoCardIsAvailable() {
        val all = Card.fullDeck().map { it.label() }
        // Seat 0 holds everything except 9H (top) and 3C (seat 1); the draw pile and discard are empty.
        val hand0 = all.filter { it != "9\u2665" && it != "3\u2663" }
        val s0 = table(listOf("5H", "3C"), top = "9H")
        val s = s0.copy(
            players = listOf(PlayerState(0, Card.fullDeck().filter { it.label() in hand0 }), s0.players[1]),
            drawPile = emptyList(),
        )
        assertEquals(54, s.cardCount())
        val after = s.draw()
        assertEquals(0, after.lastMove?.cardsDrawn)
        assertEquals(s.hand(0), after.hand(0))
        assertEquals(1, after.current)
    }

    @Test
    fun lastCardWinsWhateverTheCard() {
        val s = table(listOf("7H", "3C 4C"), top = "9H")
        val after = s.play("7H")
        assertEquals(0, after.winner)
        assertEquals(0, after.pendingPenalty)
        assertEquals(RuleError.GAME_OVER, CheckRules.validate(after, Move.Draw))
        assertTrue(CheckRules.legalPlays(after).isEmpty())
    }

    @Test
    fun illegalMovesAreRejectedAndLeaveTheStateUnchanged() {
        val s = table(listOf("5H 9D KC", "3C"), top = "9H")
        assertEquals(RuleError.NOT_IN_HAND, s.errorOf("3C"))
        assertEquals(RuleError.EMPTY_PLAY, s.errorOf(""))
        assertEquals(RuleError.DUPLICATE_CARD, CheckRules.validate(s, Move.Play(cards("5H 5H"))))
        assertEquals(RuleError.MIXED_RANKS, s.errorOf("5H 9D"))
        assertEquals(RuleError.COMMAND_NOT_ALLOWED, s.errorOf("5H", command = Suit.CLUBS))
        val copy = s.copy()
        assertFailsWith<IllegalArgumentException> { s.play("KC") }
        assertEquals(copy, s)
    }

    @Test
    fun legalPlaysAreExactlyTheValidOnes() {
        val s = table(listOf("5H 9D 9S 9C KC X1", "3C"), top = "9H")
        val plays = CheckRules.legalPlays(s)
        assertTrue(plays.all { CheckRules.validate(s, it) == null })
        val singles = plays.filter { it.cards.size == 1 }.map { it.cards[0] }.toSet()
        assertEquals(cards("5H 9D 9S 9C X1").toSet(), singles)
        // The three 9s in hand can be doubled and tripled.
        assertTrue(plays.any { it.cards.size == 3 })
    }

    @Test
    fun fiftyFourCardsAfterEveryMoveOfSimplePlay() {
        for (seed in 0L until 40L) {
            var s = CheckRules.newGame(seed, 2 + (seed % 5).toInt())
            var moves = 0
            while (!s.isOver && moves < 400) {
                val plays = CheckRules.legalPlays(s)
                s = if (plays.isEmpty() || moves % 4 == 0) s.draw() else CheckRules.apply(s, plays.first())
                assertEquals(54, s.cardCount(), "seed $seed move $moves")
                moves++
            }
        }
    }
}
