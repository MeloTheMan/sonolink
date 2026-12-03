package dev.sonolink.core.phy

import dev.sonolink.core.dsp.Fft
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Receives the normalized sync correlation for every lag, in increasing lag order. */
internal fun interface LagSink {
    /** [lag] is the candidate frame start in input samples; [ncc] is in [0, 1]. */
    fun onLag(lag: Long, ncc: Float)
}

/** Receives the band-passed input stream in blocks (used by the energy detector). */
internal fun interface BandSink {
    /** `samples[offset until offset + length]` are band-passed samples starting at stream index [firstIndex]. */
    fun onBand(samples: DoubleArray, offset: Int, length: Int, firstIndex: Long)
}

/**
 * Streaming matched filter for the sync chirp (design §3.3 step 1).
 *
 * Stage A band-passes the input to the profile's in-band region with a 513-tap windowed-sinc FIR (FFT
 * overlap-save, block 4,096). Stage B correlates the band-passed stream with the analytic chirp template (FFT
 * overlap-save, block 4,096, hop 2,048) and divides the correlation envelope by `sqrt(templateEnergy ·
 * segmentInBandEnergy)`. The result is 1.0 for a clean chirp whatever its level or phase, and out-of-band noise
 * (speech, music) cannot create peaks. Lags are reported in input sample indices, already corrected for the FIR
 * delay. All buffers are allocated once; [push] allocates nothing.
 */
internal class SyncDetector(
    profile: Profile,
    private val sink: LagSink,
    private val bandSink: BandSink? = null,
) {
    private val fft = Fft(N)
    private val firRe = DoubleArray(N)
    private val firIm = DoubleArray(N)
    private val tplRe = DoubleArray(N)
    private val tplIm = DoubleArray(N)
    private val templateEnergy: Double

    private val aBuf = DoubleArray(N)
    private var aFill = FIR_TAPS - 1
    private val aRe = DoubleArray(N)
    private val aIm = DoubleArray(N)

    private val bBuf = DoubleArray(N)
    private var bFill = 0
    private var bBase = 0L
    private val bRe = DoubleArray(N)
    private val bIm = DoubleArray(N)
    private val prefix = DoubleArray(N + 1)

    private var bandIndex = 0L

    init {
        val fir = bandPass(profile.bandLowHz, profile.bandHighHz)
        for (i in fir.indices) firRe[i] = fir[i]
        fft.forward(firRe, firIm)

        val template = FrameModulator.syncChirp(profile, 1f)
        templateEnergy = template.sumOf { it.toDouble() * it }
        for (i in template.indices) tplRe[i] = template[i].toDouble()
        fft.forward(tplRe, tplIm)
        // Analytic template: keep DC and Nyquist, double positive frequencies, drop negative ones.
        for (k in 1 until N / 2) {
            tplRe[k] *= 2.0
            tplIm[k] *= 2.0
        }
        for (k in N / 2 + 1 until N) {
            tplRe[k] = 0.0
            tplIm[k] = 0.0
        }
    }

    /** Feeds `x[offset until offset + length]`; may call the sinks several times. */
    fun push(x: FloatArray, offset: Int, length: Int) {
        var i = offset
        val end = offset + length
        while (i < end) {
            val n = minOf(end - i, N - aFill)
            for (k in 0 until n) aBuf[aFill + k] = x[i + k].toDouble()
            aFill += n
            i += n
            if (aFill == N) runStageA()
        }
    }

    /** Feeds [count] zero samples, for example to flush the pipeline at the end of a buffer. */
    fun pushZeros(count: Int) {
        var left = count
        while (left > 0) {
            val n = minOf(left, N - aFill)
            aBuf.fill(0.0, aFill, aFill + n)
            aFill += n
            left -= n
            if (aFill == N) runStageA()
        }
    }

    private fun runStageA() {
        aBuf.copyInto(aRe)
        aIm.fill(0.0)
        fft.forward(aRe, aIm)
        for (k in 0 until N) {
            val r = aRe[k] * firRe[k] - aIm[k] * firIm[k]
            val im = aRe[k] * firIm[k] + aIm[k] * firRe[k]
            aRe[k] = r
            aIm[k] = im
        }
        fft.inverse(aRe, aIm)
        bandSink?.onBand(aRe, FIR_TAPS - 1, HOP_A, bandIndex)
        bandIndex += HOP_A
        var i = FIR_TAPS - 1
        while (i < N) {
            val n = minOf(N - i, N - bFill)
            aRe.copyInto(bBuf, bFill, i, i + n)
            bFill += n
            i += n
            if (bFill == N) runStageB()
        }
        aBuf.copyInto(aBuf, 0, N - (FIR_TAPS - 1), N)
        aFill = FIR_TAPS - 1
    }

    private fun runStageB() {
        bBuf.copyInto(bRe)
        bIm.fill(0.0)
        fft.forward(bRe, bIm)
        for (k in 0 until N) {
            // X · conj(T)
            val r = bRe[k] * tplRe[k] + bIm[k] * tplIm[k]
            val im = bIm[k] * tplRe[k] - bRe[k] * tplIm[k]
            bRe[k] = r
            bIm[k] = im
        }
        fft.inverse(bRe, bIm)
        prefix[0] = 0.0
        for (k in 0 until N) prefix[k + 1] = prefix[k] + bBuf[k] * bBuf[k]
        for (l in 0 until HOP_B) {
            val lag = bBase + l - FIR_DELAY
            if (lag < 0) continue
            val energy = prefix[l + M] - prefix[l]
            val ncc = if (energy > MIN_ENERGY) {
                (sqrt(bRe[l] * bRe[l] + bIm[l] * bIm[l]) / sqrt(templateEnergy * energy)).coerceAtMost(1.0)
            } else {
                0.0
            }
            sink.onLag(lag, ncc.toFloat())
        }
        bBuf.copyInto(bBuf, 0, HOP_B, N)
        bFill = N - HOP_B
        bBase += HOP_B
    }

    companion object {
        const val N = 4096
        const val FIR_TAPS = 513
        const val FIR_DELAY = (FIR_TAPS - 1) / 2
        const val M = FrameFormat.CHIRP_SAMPLES
        const val HOP_A = N - (FIR_TAPS - 1)
        const val HOP_B = N - M
        private const val MIN_ENERGY = 1e-12

        /** Samples to push after the end of a buffer so that every lag of the buffer has been reported. */
        const val FLUSH_SAMPLES = N + HOP_A + FIR_TAPS

        /** Blackman-windowed sinc band-pass between [lowHz] and [highHz], unity gain in the pass band. */
        fun bandPass(lowHz: Double, highHz: Double): DoubleArray {
            val fs = FrameFormat.SAMPLE_RATE.toDouble()
            val f1 = lowHz / fs
            val f2 = highHz / fs
            return DoubleArray(FIR_TAPS) { i ->
                val n = i - FIR_DELAY
                val ideal = if (n == 0) {
                    2 * (f2 - f1)
                } else {
                    (sin(2 * PI * f2 * n) - sin(2 * PI * f1 * n)) / (PI * n)
                }
                val w = 0.42 - 0.5 * cos(2 * PI * i / (FIR_TAPS - 1)) + 0.08 * cos(4 * PI * i / (FIR_TAPS - 1))
                ideal * w
            }
        }
    }
}
