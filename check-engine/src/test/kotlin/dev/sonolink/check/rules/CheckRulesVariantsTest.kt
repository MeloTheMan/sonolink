package dev.sonolink.check.rules

import dev.sonolink.check.cards.Suit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckRulesVariantsTest {
    private val hands = listOf("7H KC", "7S X1 2C JD 5S 5C 3H", "8C")

    private fun facingSeven(v: Variants) = table(hands, top = "9H", variants = v).play("7H")

    @Test
    fun doublingOff() {
        val s = table(hands, top = "5H", current = 1, variants = Variants(doubling = false))
        assertEquals(RuleError.DOUBLING_DISABLED, s.errorOf("5S 5C"))
        assertNull(s.errorOf("5S"))
        assertEquals(1, CheckRules.legalPlays(s).maxOf { it.cards.size })
    }

    @Test
    fun stackingOff() {
        val s = facingSeven(Variants(stacking = false))
        assertEquals(RuleError.STACKING_DISABLED, s.errorOf("7S"))
        assertEquals(RuleError.STACKING_DISABLED, s.errorOf("X1"))
        assertNull(s.errorOf("2C"))
    }

    @Test
    fun twoBlocksOff() {
        val s = facingSeven(Variants(twoBlocks = false))
        assertEquals(RuleError.TWO_BLOCKS_DISABLED, s.errorOf("2C"))
        assertNull(s.errorOf("JD", Suit.SPADES))
    }

    @Test
    fun jackBlocksOff() {
        val s = facingSeven(Variants(jackBlocks = false))
        assertEquals(RuleError.JACK_BLOCKS_DISABLED, s.errorOf("JD", Suit.SPADES))
        assertNull(s.errorOf("2C"))
    }

    @Test
    fun jackOnAnything() {
        val off = table(hands, top = "9H", current = 1)
        assertEquals(RuleError.DOES_NOT_MATCH, off.errorOf("JD", Suit.SPADES))
        val on = table(hands, top = "9H", current = 1, variants = Variants(jackOnAnything = true))
        assertNull(on.errorOf("JD", Suit.SPADES))
    }

    @Test
    fun allOffLeavesOnlyTheDrawAgainstAPenalty() {
        val v = Variants(stacking = false, twoBlocks = false, jackBlocks = false)
        assertEquals(emptyList(), CheckRules.legalPlays(facingSeven(v)))
    }

    @Test
    fun variantsRoundTrip() {
        for (bits in 0 until 32) {
            for (hand in 3..7) {
                val v = Variants(
                    doubling = bits and 1 != 0,
                    stacking = bits and 2 != 0,
                    twoBlocks = bits and 4 != 0,
                    jackBlocks = bits and 8 != 0,
                    jackOnAnything = bits and 16 != 0,
                    handSize = hand,
                )
                assertEquals(v, Variants.decode(v.encode()))
            }
        }
        assertContentEquals(byteArrayOf(0x0F, 5), Variants().encode())
        assertNull(Variants.decode(byteArrayOf(0x0F)))
        assertNull(Variants.decode(byteArrayOf(0x0F, 9)))
        assertNull(Variants.decode(byteArrayOf(0x40, 5)))
        assertNull(Variants.decode(byteArrayOf(0x0F, 5), offset = 1))
    }
}
