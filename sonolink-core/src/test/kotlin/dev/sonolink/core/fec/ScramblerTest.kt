package dev.sonolink.core.fec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScramblerTest {
    @Test
    fun scramblingTwiceRestoresInput() {
        val rnd = Random(5)
        for (len in listOf(0, 1, 16, 160)) {
            val data = rnd.nextBytes(len)
            assertContentEquals(data, Scrambler.scramble(Scrambler.scramble(data)), "len=$len")
        }
    }

    @Test
    fun sequenceStartsWithSeedAndIsBalanced() {
        val seq = Scrambler.sequence(64 * 8)
        // The first 8 output bits are the low bits of the all-ones seed.
        assertEquals(0xFF, seq[0].toInt() and 0xFF)
        // Over one period of 511 bits, an m-sequence has 256 ones.
        var ones = 0
        for (i in 0 until Scrambler.PERIOD_BITS) ones += (seq[i / 8].toInt() ushr (7 - i % 8)) and 1
        assertEquals(256, ones)
        // Periodicity: bit i equals bit i + 511.
        for (i in 0 until 1000) {
            val a = (seq[i / 8].toInt() ushr (7 - i % 8)) and 1
            val j = i + Scrambler.PERIOD_BITS
            val b = (seq[j / 8].toInt() ushr (7 - j % 8)) and 1
            assertEquals(a, b)
        }
    }

    @Test
    fun breaksRunsOfZeros() {
        val scrambled = Scrambler.scramble(ByteArray(32))
        assertTrue(scrambled.toSet().size > 8, "scrambled zeros should look random")
    }
}
