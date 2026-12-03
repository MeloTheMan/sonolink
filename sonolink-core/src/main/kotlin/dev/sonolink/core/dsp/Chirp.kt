package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.sin

/** Linear chirp generator. */
public object Chirp {
    /**
     * Linear chirp from [startHz] to [endHz] over [length] samples at [sampleRate], peak [amplitude], with a Tukey
     * taper covering the fraction [taper] of the length (raised-cosine edges).
     */
    public fun linear(
        startHz: Double,
        endHz: Double,
        length: Int,
        sampleRate: Int,
        amplitude: Float,
        taper: Double = 0.1,
    ): FloatArray {
        require(length >= 2) { "Chirp length must be >= 2" }
        val window = Windows.tukey(length, taper)
        val duration = length.toDouble() / sampleRate
        val rate = (endHz - startHz) / duration
        return FloatArray(length) { i ->
            val t = i.toDouble() / sampleRate
            val phase = 2.0 * PI * (startHz * t + 0.5 * rate * t * t)
            (amplitude * window[i] * sin(phase)).toFloat()
        }
    }
}
