package dev.sonolink.check.cards

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SplitMix64Test {
    private fun firstThree(seed: Long): List<ULong> {
        val rng = SplitMix64(seed)
        return List(3) { rng.nextLong().toULong() }
    }

    @Test
    fun seedZeroMatchesPublishedReference() {
        // Reference output of the original SplitMix64 (Steele, Lea, Flood) for seed 0.
        assertEquals(listOf(0xE220A8397B1DCDAFuL, 0x6E789E6AA1B965F4uL, 0x06C45D188009454FuL), firstThree(0))
    }

    @Test
    fun seed42IsFrozen() {
        assertEquals(listOf(0xBDD732262FEB6E95uL, 0x28EFE333B266F103uL, 0x47526757130F9F52uL), firstThree(42))
    }

    @Test
    fun deckOrderIsFrozen() {
        assertEquals(listOf(43, 28, 48, 11, 42, 8, 13, 0, 25, 1), shuffledDeck(0).take(10).map { it.code })
        assertEquals(listOf(41, 34, 0, 48, 2, 30, 10, 53, 9, 25), shuffledDeck(42).take(10).map { it.code })
    }

    @Test
    fun nextIntStaysInBounds() {
        val rng = SplitMix64(9)
        val seen = IntArray(6)
        repeat(6_000) { seen[rng.nextInt(6)]++ }
        assertTrue(seen.all { it in 800..1200 }, seen.joinToString())
        assertFailsWith<IllegalArgumentException> { rng.nextInt(0) }
    }

    @Test
    fun shuffleIsPermutation() {
        for (seed in 0L until 50L) {
            val deck = shuffledDeck(seed)
            assertEquals(54, deck.size)
            assertEquals((0 until 54).toSet(), deck.map { it.code }.toSet(), "seed $seed")
        }
        assertNotEquals(shuffledDeck(1), shuffledDeck(2))
        assertEquals(shuffledDeck(7), shuffledDeck(7))
    }
}
