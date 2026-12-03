package dev.sonolink.core.fec

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ViterbiTest {
    private fun toSoft(bits: ByteArray): FloatArray = FloatArray(bits.size) { if (bits[it].toInt() == 1) 1f else -1f }

    @Test
    fun cleanRoundTrip() {
        val rnd = Random(1)
        for (len in listOf(1, 2, 40, 160)) {
            val data = rnd.nextBytes(len)
            val coded = ConvolutionalCode.encode(data)
            assertEquals(16 * len + 12, coded.size)
            assertContentEquals(data, Viterbi.decode(toSoft(coded), len), "len=$len")
        }
    }

    /**
     * S-R3.3 on the soft channel the decoder actually sees: Gaussian soft values whose noise is calibrated so that
     * 5 % of the coded bits arrive with the wrong sign (σ = 1 / Q⁻¹(0.05) = 1 / 1.645).
     */
    @Test
    fun fivePercentRandomFlipsOver200Seeds() {
        var ok = 0
        var flipped = 0
        var total = 0
        val failures = mutableListOf<Int>()
        val sigma = 1.0 / 1.6449
        for (seed in 0 until 200) {
            val rnd = Random(seed)
            val data = rnd.nextBytes(40)
            val clean = toSoft(ConvolutionalCode.encode(data))
            val soft = FloatArray(clean.size) { (clean[it] + sigma * gaussian(rnd)).toFloat() }
            for (i in soft.indices) if (soft[i] * clean[i] < 0) flipped++
            total += soft.size
            if (Viterbi.decode(soft, 40).contentEquals(data)) ok++ else failures += seed
        }
        val flipRate = flipped.toDouble() / total
        assertTrue(flipRate in 0.045..0.055, "flip rate $flipRate")
        assertTrue(ok >= 198, "success $ok/200 at flip rate $flipRate, failing seeds $failures")
    }

    /** Hard flips (full-confidence wrong bits) at random positions: the K = 7 code corrects 2 % in 99 % of blocks. */
    @Test
    fun twoPercentHardFlipsOver200Seeds() {
        var ok = 0
        val failures = mutableListOf<Int>()
        for (seed in 0 until 200) {
            val rnd = Random(1000 + seed)
            val data = rnd.nextBytes(40)
            val soft = toSoft(ConvolutionalCode.encode(data))
            val flips = Math.round(soft.size * 0.02).toInt()
            for (p in soft.indices.shuffled(rnd).take(flips)) soft[p] = -soft[p]
            if (Viterbi.decode(soft, 40).contentEquals(data)) ok++ else failures += 1000 + seed
        }
        assertTrue(ok >= 198, "success $ok/200, failing seeds $failures")
    }

    private fun gaussian(rnd: Random): Double {
        val u1 = rnd.nextDouble().coerceAtLeast(1e-300)
        val u2 = rnd.nextDouble()
        return kotlin.math.sqrt(-2.0 * kotlin.math.ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)
    }

    @Test
    fun sixteenBitErasureBurstAfterInterleaving() {
        for (seed in 0 until 20) {
            val rnd = Random(100 + seed)
            val len = 32
            val data = rnd.nextBytes(len)
            val bits = ConvolutionalCode.encode(data)
            val symbols = (bits.size + 7) / 8
            val padded = bits.copyOf(symbols * 8)
            val inter = Interleaver.interleave(padded, symbols)
            val soft = toSoft(inter)
            val start = rnd.nextInt(soft.size - 16)
            for (i in start until start + 16) soft[i] = 0f
            val back = Interleaver.deinterleave(soft, symbols)
            assertContentEquals(data, Viterbi.decode(back, len), "seed=${100 + seed} start=$start")
        }
    }

    @Test
    fun malformedInputGivesNull() {
        assertNull(Viterbi.decode(FloatArray(10), 1))
        assertNull(Viterbi.decode(FloatArray(100), 0))
        assertNull(Viterbi.decode(FloatArray(28), 1, offset = 1))
    }

    @Test
    fun grayNeighboursDifferInOneBit() {
        for (n in 0 until 15) {
            assertEquals(1, Integer.bitCount(Gray.encode(n) xor Gray.encode(n + 1)), "n=$n")
        }
        for (n in 0 until 256) assertEquals(n, Gray.decode(Gray.encode(n)))
    }
}
