package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

class GoertzelTest {
    @Test
    fun matchesFftBinEnergyWithinOnePercent() {
        val n = 768
        val rnd = Random(21)
        // Two tones of the ultrasonic band plus noise, analysed over the 768-sample tone window.
        val x = FloatArray(n) {
            (0.25 * sin(2 * PI * 290 * it / n) + 0.25 * sin(2 * PI * 305 * it / n + 1.0) +
                0.05 * rnd.nextDouble(-1.0, 1.0)).toFloat()
        }
        val fftSize = 1024 // FFT needs a power of two, so compare on a 1024-sample window instead.
        val y = FloatArray(fftSize) { x[it % n] }
        val re = DoubleArray(fftSize) { y[it].toDouble() }
        val im = DoubleArray(fftSize)
        Fft(fftSize).forward(re, im)
        for (k in listOf(370, 386, 400, 407, 500)) {
            val fftEnergy = re[k] * re[k] + im[k] * im[k]
            val g = Goertzel.energy(y, 0, fftSize, k.toDouble())
            assertTrue(abs(g - fftEnergy) <= 0.01 * fftEnergy + 1e-9, "k=$k goertzel=$g fft=$fftEnergy")
        }
    }

    @Test
    fun frequencyFormMatchesBinForm() {
        val n = 768
        val x = FloatArray(n) { (0.5 * sin(2 * PI * 18_000.0 * it / 48_000)).toFloat() }
        val byBin = Goertzel.energy(x, 0, n, 288.0)
        val byHz = Goertzel.energyAt(x, 0, n, 18_000.0, 48_000)
        assertTrue(abs(byBin - byHz) < 1e-6 * byBin)
        // A pure tone of amplitude A at an exact bin has energy (A·N/2)².
        val expected = (0.5 * n / 2) * (0.5 * n / 2)
        assertTrue(abs(byBin - expected) < 0.01 * expected, "energy=$byBin expected=$expected")
        // A neighbouring bin is orthogonal on an integer number of cycles.
        assertTrue(Goertzel.energy(x, 0, n, 289.0) < 1e-6 * expected)
    }
}
