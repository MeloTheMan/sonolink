package dev.sonolink.core.fec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class InterleaverTest {
    @Test
    fun deinterleaveIsTheExactInverse() {
        val rnd = Random(9)
        for (symbols in listOf(1, 6, 34, 322)) {
            val bits = ByteArray(symbols * 8) { rnd.nextInt(2).toByte() }
            val inter = Interleaver.interleave(bits, symbols)
            assertContentEquals(bits, Interleaver.deinterleave(inter, symbols), "symbols=$symbols")
            val soft = FloatArray(inter.size) { inter[it] * 2f - 1f }
            val back = Interleaver.deinterleave(soft, symbols)
            for (i in bits.indices) assertEquals(bits[i] * 2f - 1f, back[i], "symbols=$symbols i=$i")
        }
    }

    @Test
    fun positionIsAPermutationAndSpreadsNeighbours() {
        val symbols = 34
        val seen = (0 until symbols * 8).map { Interleaver.position(it, symbols) }.toSet()
        assertEquals(symbols * 8, seen.size)
        for (i in 0 until symbols * 8 - 1) {
            assertNotEquals(Interleaver.position(i, symbols) / 8, Interleaver.position(i + 1, symbols) / 8, "i=$i")
        }
    }
}
