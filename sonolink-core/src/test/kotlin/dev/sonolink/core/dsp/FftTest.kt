package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FftTest {
    @Test
    fun toneAtExactBinPutsEnergyInThatBinAndItsMirror() {
        for (n in listOf(64, 1024, 16384)) {
            val k = n / 8 + 3
            val re = DoubleArray(n) { cos(2 * PI * k * it / n + 0.3) }
            val im = DoubleArray(n)
            Fft(n).forward(re, im)
            val energies = DoubleArray(n) { re[it] * re[it] + im[it] * im[it] }
            val total = energies.sum()
            val inBins = energies[k] + energies[n - k]
            assertTrue(inBins / total >= 0.99, "n=$n fraction=${inBins / total}")
        }
    }

    @Test
    fun inverseOfForwardIsIdentity() {
        val rnd = Random(7)
        for (n in listOf(2, 8, 4096, 16384)) {
            val re0 = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
            val im0 = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
            val re = re0.copyOf()
            val im = im0.copyOf()
            val fft = Fft(n)
            fft.forward(re, im)
            fft.inverse(re, im)
            for (i in 0 until n) {
                assertEquals(re0[i], re[i], 1e-9, "n=$n i=$i re")
                assertEquals(im0[i], im[i], 1e-9, "n=$n i=$i im")
            }
        }
    }

    @Test
    fun parseval() {
        val rnd = Random(11)
        val n = 2048
        val re = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
        val im = DoubleArray(n)
        val timeEnergy = re.sumOf { it * it }
        Fft(n).forward(re, im)
        val freqEnergy = (0 until n).sumOf { re[it] * re[it] + im[it] * im[it] } / n
        assertTrue(abs(timeEnergy - freqEnergy) / timeEnergy < 1e-9, "time=$timeEnergy freq=$freqEnergy")
    }

    @Test
    fun matchesNaiveDft() {
        val n = 32
        val rnd = Random(3)
        val x = DoubleArray(n) { rnd.nextDouble(-1.0, 1.0) }
        val re = x.copyOf()
        val im = DoubleArray(n)
        Fft(n).forward(re, im)
        for (k in 0 until n) {
            var sr = 0.0
            var si = 0.0
            for (t in 0 until n) {
                sr += x[t] * cos(2 * PI * k * t / n)
                si -= x[t] * kotlin.math.sin(2 * PI * k * t / n)
            }
            assertEquals(sr, re[k], 1e-9, "re k=$k")
            assertEquals(si, im[k], 1e-9, "im k=$k")
        }
    }

    @Test
    fun rejectsNonPowerOfTwo() {
        assertFailsWith<IllegalArgumentException> { Fft(1000) }
        assertEquals(4096, Fft.nextPowerOfTwo(2500))
        assertEquals(2048, Fft.nextPowerOfTwo(2048))
    }
}
