package dev.sonolink.core.phy

import dev.sonolink.core.dsp.Fft
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Channel impairments for modem tests. All functions return new arrays. */
object Channel {
    fun gaussian(rnd: Random): Double {
        val u1 = rnd.nextDouble().coerceAtLeast(1e-300)
        return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * rnd.nextDouble())
    }

    /** Places [frame] at [offset] in a silent buffer of [total] samples. */
    fun embed(frame: FloatArray, total: Int, offset: Int): FloatArray {
        val out = FloatArray(total)
        frame.copyInto(out, offset)
        return out
    }

    /** Full-band noise sigma that gives [snrDb] of in-band SNR (2 kHz band) against [signal]'s mean power. */
    fun sigmaForInBandSnr(signal: FloatArray, snrDb: Double): Double {
        val power = signal.sumOf { it.toDouble() * it } / signal.size
        val inBandNoise = power / Math.pow(10.0, snrDb / 10)
        return sqrt(inBandNoise * (FrameFormat.SAMPLE_RATE / 2.0) / 2000.0)
    }

    fun addNoise(x: FloatArray, sigma: Double, rnd: Random): FloatArray =
        FloatArray(x.size) { (x[it] + sigma * gaussian(rnd)).toFloat() }

    fun scale(x: FloatArray, gain: Float): FloatArray = FloatArray(x.size) { x[it] * gain }

    /** Direct path plus echo taps (delay in ms, gain). */
    fun echo(x: FloatArray, taps: List<Pair<Double, Double>>): FloatArray {
        val out = x.copyOf()
        for ((delayMs, gain) in taps) {
            val d = (delayMs * FrameFormat.SAMPLE_RATE / 1000).toInt()
            for (i in d until x.size) out[i] += (gain * x[i - d]).toFloat()
        }
        return out
    }

    /** Delays [x] by a fractional number of samples with a 65-tap Hann-windowed sinc. */
    fun fractionalDelay(x: FloatArray, delay: Double): FloatArray {
        val half = 32
        val taps = DoubleArray(2 * half + 1) { k ->
            val t = k - half - (delay - Math.floor(delay))
            val sinc = if (t == 0.0) 1.0 else sin(PI * t) / (PI * t)
            sinc * (0.5 + 0.5 * cos(PI * t / (half + 1)))
        }
        val whole = Math.floor(delay).toInt()
        return FloatArray(x.size) { i ->
            var acc = 0.0
            for (k in taps.indices) {
                val j = i - whole - (k - half)
                if (j in x.indices) acc += taps[k] * x[j]
            }
            acc.toFloat()
        }
    }

    /** Shifts every frequency of [x] by [hz] (analytic signal times a complex exponential). */
    fun frequencyShift(x: FloatArray, hz: Double): FloatArray {
        val n = Fft.nextPowerOfTwo(x.size)
        val re = DoubleArray(n) { if (it < x.size) x[it].toDouble() else 0.0 }
        val im = DoubleArray(n)
        val fft = Fft(n)
        fft.forward(re, im)
        for (k in 1 until n / 2) {
            re[k] *= 2.0
            im[k] *= 2.0
        }
        for (k in n / 2 + 1 until n) {
            re[k] = 0.0
            im[k] = 0.0
        }
        fft.inverse(re, im)
        return FloatArray(x.size) { i ->
            val phase = 2 * PI * hz * i / FrameFormat.SAMPLE_RATE
            (re[i] * cos(phase) - im[i] * sin(phase)).toFloat()
        }
    }
}
