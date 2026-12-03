package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place radix-2 complex FFT of a fixed power-of-two [size].
 *
 * Twiddle factors and the bit-reversal table are computed once in the constructor, so [forward] and [inverse]
 * allocate nothing. The forward transform is unscaled (`X[k] = Σ x[n]·e^(−2πikn/N)`); the inverse divides by
 * [size], so `inverse(forward(x)) = x`. The instance holds no mutable state after construction, so one instance
 * may be shared, as long as concurrent callers pass their own arrays.
 *
 * @property size transform length, a power of two.
 */
public class Fft(public val size: Int) {
    private val cosTable: DoubleArray
    private val sinTable: DoubleArray
    private val bitReversed: IntArray

    init {
        require(size >= 2 && size and (size - 1) == 0) { "FFT size must be a power of two >= 2: $size" }
        val half = size / 2
        cosTable = DoubleArray(half) { cos(2.0 * PI * it / size) }
        sinTable = DoubleArray(half) { sin(2.0 * PI * it / size) }
        val bits = Integer.numberOfTrailingZeros(size)
        bitReversed = IntArray(size) { Integer.reverse(it) ushr (32 - bits) }
    }

    /** Forward transform of ([re], [im]) in place. Both arrays must have exactly [size] elements. */
    public fun forward(re: DoubleArray, im: DoubleArray) {
        transform(re, im, inverse = false)
    }

    /** Inverse transform of ([re], [im]) in place, scaled by 1/[size]. */
    public fun inverse(re: DoubleArray, im: DoubleArray) {
        transform(re, im, inverse = true)
        val scale = 1.0 / size
        for (i in 0 until size) {
            re[i] *= scale
            im[i] *= scale
        }
    }

    private fun transform(re: DoubleArray, im: DoubleArray, inverse: Boolean) {
        require(re.size == size && im.size == size) { "Arrays must have $size elements" }
        for (i in 0 until size) {
            val j = bitReversed[i]
            if (j > i) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= size) {
            val halfLen = len / 2
            val step = size / len
            var start = 0
            while (start < size) {
                var k = 0
                for (j in start until start + halfLen) {
                    val wr = cosTable[k]
                    val wi = sign * sinTable[k]
                    val l = j + halfLen
                    val xr = re[l] * wr - im[l] * wi
                    val xi = re[l] * wi + im[l] * wr
                    re[l] = re[j] - xr
                    im[l] = im[j] - xi
                    re[j] += xr
                    im[j] += xi
                    k += step
                }
                start += len
            }
            len *= 2
        }
    }

    /** Helpers for callers that need a power-of-two size. */
    public companion object {
        /** Smallest power of two that is greater than or equal to [n] (and at least 2). */
        public fun nextPowerOfTwo(n: Int): Int {
            var p = 2
            while (p < n) p *= 2
            return p
        }
    }
}
