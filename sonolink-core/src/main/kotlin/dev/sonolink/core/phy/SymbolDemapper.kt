package dev.sonolink.core.phy

import dev.sonolink.core.dsp.Goertzel
import dev.sonolink.core.fec.Gray

/**
 * Tone energies and soft bits (design §3.3 steps 2–4).
 *
 * [analyze] measures the 32 Goertzel energies of one 768-sample tone window. [softBits] turns the energies of a
 * run of symbols into soft bits: for each bit, `(max E over tones whose Gray code has the bit set − max E over
 * the others) / noise`, clipped to ±[SOFT_CLIP]; positive means 1. The noise estimate is the median of all
 * non-maximum energies of the symbols given. Not thread-safe (scratch buffers are reused).
 */
internal class SymbolDemapper(profile: Profile) {
    private val coefficients = DoubleArray(FrameFormat.TONES) {
        Goertzel.coefficient((profile.firstBin + it).toDouble(), FrameFormat.TONE_SAMPLES)
    }
    private var scratch = FloatArray(0)

    /** Writes the 32 energies of the tone window starting at `x[offset]` into `out[outOffset until +32]`. */
    fun analyze(x: FloatArray, offset: Int, out: FloatArray, outOffset: Int) {
        for (t in 0 until FrameFormat.TONES) {
            out[outOffset + t] =
                Goertzel.energyWithCoefficient(x, offset, FrameFormat.TONE_SAMPLES, coefficients[t]).toFloat()
        }
    }

    /** Median of the non-maximum energies of each group over symbols `[first, first + count)` of [energies]. */
    fun noise(energies: FloatArray, first: Int, count: Int): Float {
        val per = FrameFormat.TONES - 2
        val needed = count * per
        if (scratch.size < needed) scratch = FloatArray(needed)
        var n = 0
        for (s in first until first + count) {
            for (g in 0 until 2) {
                val base = s * FrameFormat.TONES + g * FrameFormat.TONES_PER_GROUP
                var maxIndex = base
                for (t in base until base + FrameFormat.TONES_PER_GROUP) if (energies[t] > energies[maxIndex]) maxIndex = t
                for (t in base until base + FrameFormat.TONES_PER_GROUP) if (t != maxIndex) scratch[n++] = energies[t]
            }
        }
        if (n == 0) return MIN_NOISE
        java.util.Arrays.sort(scratch, 0, n)
        val median = if (n % 2 == 1) scratch[n / 2] else (scratch[n / 2 - 1] + scratch[n / 2]) / 2
        return maxOf(median, MIN_NOISE)
    }

    /** Soft bits of symbols `[first, first + count)` of [energies] into a new array of `8 · count` values. */
    fun softBits(energies: FloatArray, first: Int, count: Int, noise: Float): FloatArray {
        val out = FloatArray(count * FrameFormat.BITS_PER_SYMBOL)
        for (s in 0 until count) {
            for (g in 0 until 2) {
                val base = (first + s) * FrameFormat.TONES + g * FrameFormat.TONES_PER_GROUP
                for (j in 0 until 4) {
                    var max1 = 0f
                    var max0 = 0f
                    for (t in 0 until FrameFormat.TONES_PER_GROUP) {
                        val e = energies[base + t]
                        if (BIT_SET[j][t]) {
                            if (e > max1) max1 = e
                        } else if (e > max0) {
                            max0 = e
                        }
                    }
                    out[s * FrameFormat.BITS_PER_SYMBOL + g * 4 + j] =
                        ((max1 - max0) / noise).coerceIn(-SOFT_CLIP, SOFT_CLIP)
                }
            }
        }
        return out
    }

    companion object {
        const val SOFT_CLIP = 8f
        private const val MIN_NOISE = 1e-20f

        /** BIT_SET[j][t]: bit j (MSB first) of the Gray code of tone index t. */
        private val BIT_SET = Array(4) { j -> BooleanArray(16) { t -> (Gray.encode(t) ushr (3 - j)) and 1 == 1 } }
    }
}
