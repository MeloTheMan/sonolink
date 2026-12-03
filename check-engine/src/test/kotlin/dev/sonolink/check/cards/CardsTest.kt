package dev.sonolink.check.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardsTest {
    @Test
    fun codesMapToSuitAndRank() {
        assertEquals(Suit.SPADES, Card(0).suit)
        assertEquals(1, Card(0).rank)
        assertEquals(Suit.HEARTS, Card(13).suit)
        assertEquals(13, Card(51).rank)
        assertEquals(Suit.CLUBS, Card(51).suit)
        assertTrue(Card(52).isJoker)
        assertTrue(Card(53).isJoker)
        assertNull(Card(53).suit)
        assertEquals(Card.JOKER_RANK, Card(52).rank)
        for (suit in Suit.entries) {
            for (rank in 1..13) {
                val card = Card.of(rank, suit)
                assertEquals(suit, card.suit)
                assertEquals(rank, card.rank)
            }
        }
    }

    @Test
    fun labelsUseRankAndSymbol() {
        assertEquals("A\u2660", Card.of(1, Suit.SPADES).label())
        assertEquals("10\u2665", Card.of(10, Suit.HEARTS).label())
        assertEquals("J\u2666", Card.of(11, Suit.DIAMONDS).label())
        assertEquals("K\u2663", Card.of(13, Suit.CLUBS).label())
        assertEquals("Joker", Card.JOKER_2.label())
        assertTrue(Suit.HEARTS.isRed)
        assertFalse(Suit.CLUBS.isRed)
    }

    @Test
    fun specialCards() {
        val specials = Card.fullDeck().filter { it.isSpecial }
        assertEquals(18, specials.size)
        assertTrue(Card.of(7, Suit.CLUBS).isSpecial)
        assertTrue(Card.of(2, Suit.HEARTS).isSpecial)
        assertTrue(Card.of(1, Suit.HEARTS).isSpecial)
        assertTrue(Card.of(11, Suit.HEARTS).isSpecial)
        assertFalse(Card.of(12, Suit.HEARTS).isSpecial)
        assertFalse(Card.of(5, Suit.SPADES).isSpecial)
    }

    @Test
    fun invalidCodes() {
        assertNull(Card.fromCodeOrNull(54))
        assertNull(Card.fromCodeOrNull(-1))
        assertEquals(Card(7), Card.fromCodeOrNull(7))
        assertFailsWith<IllegalArgumentException> { Card(54) }
        assertFailsWith<IllegalArgumentException> { Card.of(14, Suit.SPADES) }
    }
}
