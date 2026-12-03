package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.cos

/**
 * Goertzel energy of one frequency over a window of samples.
 *
 * For an integer [bin] `k`, the result equals `|X[k]|²` of an unscaled FFT of the same `length` samples.
 */
public object Goertzel {
    /** Energy of bin [bin] (cycles per window, may be fractional) over `x[offset until offset + length]`. */
    public fun energy(x: FloatArray, offset: Int, length: Int, bin: Double): Double =
        energyWithCoefficient(x, offset, length, coefficient(bin, length))

    /** Energy of [frequencyHz] over `x[offset until offset + length]` at [sampleRate]. */
    public fun energyAt(x: FloatArray, offset: Int, length: Int, frequencyHz: Double, sampleRate: Int): Double =
        energy(x, offset, length, frequencyHz * length / sampleRate)

    /** The recursion coefficient `2·cos(2πk/N)` for [bin] `k` and window [length] `N`. */
    public fun coefficient(bin: Double, length: Int): Double = 2.0 * cos(2.0 * PI * bin / length)

    /** Goertzel recursion with a precomputed [coefficient]; allocation-free. */
    public fun energyWithCoefficient(x: FloatArray, offset: Int, length: Int, coefficient: Double): Double {
        var s1 = 0.0
        var s2 = 0.0
        for (i in offset until offset + length) {
            val s0 = x[i] + coefficient * s1 - s2
            s2 = s1
            s1 = s0
        }
        return s1 * s1 + s2 * s2 - coefficient * s1 * s2
    }
}
