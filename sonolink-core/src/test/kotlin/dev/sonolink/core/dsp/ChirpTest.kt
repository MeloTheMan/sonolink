package dev.sonolink.core.dsp

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChirpTest {
    private val chirp = Chirp.linear(17_750.0, 19_687.5, 2048, 48_000, amplitude = 0.5f, taper = 0.1)

    @Test
    fun lengthAndPeakLevel() {
        assertEquals(2048, chirp.size)
        val peak = chirp.maxOf { abs(it) }
        assertTrue(peak <= 0.5f, "peak=$peak")
        assertTrue(peak >= 0.49f, "peak=$peak")
        // Tapered edges start and end near zero.
        assertTrue(abs(chirp[0]) < 0.01f && abs(chirp[2047]) < 0.01f)
    }

    @Test
    fun energyStaysInBand() {
        val n = 8192
        val re = DoubleArray(n) { if (it < chirp.size) chirp[it].toDouble() else 0.0 }
        val im = DoubleArray(n)
        Fft(n).forward(re, im)
        val hzPerBin = 48_000.0 / n
        var total = 0.0
        var inBand = 0.0
        for (k in 0..n / 2) {
            val e = re[k] * re[k] + im[k] * im[k]
            total += e
            val f = k * hzPerBin
            if (f in 17_625.0..19_812.5) inBand += e
        }
        assertTrue(inBand / total >= 0.95, "in-band fraction=${inBand / total}")
    }

    @Test
    fun windowsAreBounded() {
        val ramp = Windows.raisedCosineRamp(48)
        assertTrue(ramp.all { it > 0f && it < 1f })
        assertTrue(ramp.toList().zipWithNext().all { (a, b) -> b > a })
        val tukey = Windows.tukey(100, 0.2)
        assertEquals(1f, tukey[50])
        assertTrue(tukey[0] < 0.1f && tukey[99] < 0.1f)
    }
}
