package dev.sonolink.checkgames.ui

import dev.sonolink.check.GameSnapshot
import dev.sonolink.check.LinkStatus
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.PlayerState
import dev.sonolink.check.rules.Variants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TablePresenterTest {
    private fun card(rank: Int, suit: Suit) = Card.of(rank, suit)

    private val h5 = card(5, Suit.HEARTS)
    private val s5 = card(5, Suit.SPADES)
    private val c5 = card(5, Suit.CLUBS)
    private val kd = card(13, Suit.DIAMONDS)
    private val jc = card(11, Suit.CLUBS)
    private val h9 = card(9, Suit.HEARTS)

    /** Seat 0 holds [mine], seat 1 holds two cards; 9H on top; the rest is the draw pile. */
    private fun snapshot(
        mine: List<Card>,
        current: Int = 0,
        penalty: Int = 0,
        top: Card = h9,
        link: LinkStatus = LinkStatus.Idle,
    ): GameSnapshot {
        val other = listOf(card(3, Suit.CLUBS), card(4, Suit.CLUBS))
        val rest = Card.fullDeck().filter { it !in mine && it !in other && it != top }
        val state = GameState(
            seed = 1, variants = Variants(),
            players = listOf(PlayerState(0, mine), PlayerState(1, other)),
            drawPile = rest, discard = listOf(top), activeSuit = top.suit, pendingPenalty = penalty,
            current = current, reshuffles = 0, winner = null, lastMove = null,
        )
        return GameSnapshot(state, mySeat = 0, names = listOf("Ann", "Ghost"), link = link)
    }

    @Test
    fun playButtonIsEnabledOnlyForALegalSelection() {
        val snap = snapshot(listOf(h5, s5, c5, kd))
        val none = TablePresenter.present(snap, emptyList(), false)
        assertFalse(none.playEnabled)
        assertEquals("Play", none.playLabel)
        assertTrue(none.drawEnabled)

        val one = TablePresenter.present(snap, listOf(h5), false)
        assertTrue(one.playEnabled)
        assertEquals("Play 1 card", one.playLabel)

        val three = TablePresenter.present(snap, listOf(h5, s5, c5), false)
        assertTrue(three.playEnabled)
        assertEquals("Play 3 cards", three.playLabel)
        assertEquals(listOf(1, 2, 3), three.hand.mapNotNull { it.selectionIndex }.sorted())
        assertEquals(1, three.hand.first { it.card == h5 }.selectionIndex)

        val wrongFirst = TablePresenter.present(snap, listOf(s5, h5), false)
        assertFalse(wrongFirst.playEnabled)
        assertNotNull(wrongFirst.selectionError)

        val unmatched = TablePresenter.present(snap, listOf(kd), false)
        assertFalse(unmatched.playEnabled)
    }

    @Test
    fun nothingIsEnabledDuringAnotherPlayersTurn() {
        val view = TablePresenter.present(snapshot(listOf(h5, kd), current = 1), listOf(h5), false)
        assertFalse(view.playEnabled)
        assertFalse(view.drawEnabled)
        assertFalse(view.isMyTurn)
        assertEquals("Ghost's turn", view.turnText)
        assertEquals(1, view.opponents.single().seat)
        assertTrue(view.opponents.single().isTurn)
    }

    @Test
    fun checkToggleAppearsOnlyWhenTheSelectionLeavesOneCard() {
        val snap = snapshot(listOf(h5, s5, kd))
        assertFalse(TablePresenter.present(snap, listOf(h5), true).showCheckToggle)
        val leavesOne = TablePresenter.present(snap, listOf(h5, s5), false)
        assertTrue(leavesOne.showCheckToggle)
        assertFalse(leavesOne.checkOn)
        assertTrue(TablePresenter.present(snap, listOf(h5, s5), true).checkOn)
        // An illegal selection never shows the toggle.
        assertFalse(TablePresenter.present(snap, listOf(s5, h5), true).showCheckToggle)
        // Playing the last card wins: no toggle.
        assertFalse(TablePresenter.present(snapshot(listOf(h5)), listOf(h5), true).showCheckToggle)
    }

    @Test
    fun drawLabelShowsThePendingPenalty() {
        assertEquals("Draw", TablePresenter.present(snapshot(listOf(h5)), emptyList(), false).drawLabel)
        val facing = TablePresenter.present(snapshot(listOf(h5, kd), penalty = 4), emptyList(), false)
        assertEquals("Draw 4", facing.drawLabel)
        assertEquals(4, facing.pendingPenalty)
        assertTrue(facing.turnText.contains("draw 4"))
    }

    @Test
    fun jackSelectionAsksForASuit() {
        val view = TablePresenter.present(snapshot(listOf(jc, kd), top = card(9, Suit.CLUBS)), listOf(jc), false)
        assertTrue(view.playEnabled)
        assertTrue(view.needsSuitChoice)
        val move = TablePresenter.moveFor(listOf(jc), Suit.DIAMONDS)
        assertEquals(Suit.DIAMONDS, move.command)
        assertNull(TablePresenter.moveFor(listOf(h5), Suit.DIAMONDS).command)
    }

    @Test
    fun toggleKeepsOrderAndCapsAtFour() {
        var sel = emptyList<Card>()
        for (c in listOf(h5, s5, c5, kd, jc)) sel = TablePresenter.toggle(sel, c)
        assertEquals(listOf(h5, s5, c5, kd), sel)
        sel = TablePresenter.toggle(sel, s5)
        assertEquals(listOf(h5, c5, kd), sel)
    }

    @Test
    fun handIsSortedBySuitThenRankWithJokersLast() {
        val sorted = TablePresenter.sortHand(listOf(Card.JOKER_1, kd, s5, h5, card(1, Suit.SPADES)))
        assertEquals(listOf(card(1, Suit.SPADES), s5, h5, kd, Card.JOKER_1), sorted)
    }

    @Test
    fun linkStatusText() {
        val view = TablePresenter.present(snapshot(listOf(h5), link = LinkStatus.WaitingFor("Bob")), emptyList(), false)
        assertEquals("Waiting for Bob\u2026", view.linkText)
        assertNull(TablePresenter.present(snapshot(listOf(h5)), emptyList(), false).linkText)
    }
}
