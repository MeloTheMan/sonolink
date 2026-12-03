package dev.sonolink.core.dsp

import kotlin.math.PI
import kotlin.math.cos

/** Window and ramp shapes used to keep tone and chirp edges spectrally clean. */
public object Windows {
    /**
     * Rising raised-cosine ramp of [length] samples, strictly between 0 and 1:
     * `r[i] = 0.5·(1 − cos(π·(i + 0.5)/length))`. Its mirror `r[length − 1 − i]` is the falling ramp.
     */
    public fun raisedCosineRamp(length: Int): FloatArray {
        require(length >= 1) { "Ramp length must be >= 1" }
        return FloatArray(length) { (0.5 * (1.0 - cos(PI * (it + 0.5) / length))).toFloat() }
    }

    /**
     * Tukey (tapered cosine) window of [length] samples: flat at 1 with raised-cosine edges that together cover
     * the fraction [alpha] of the window (each edge `alpha / 2`). `alpha = 0` is rectangular.
     */
    public fun tukey(length: Int, alpha: Double): FloatArray {
        require(length >= 1) { "Window length must be >= 1" }
        require(alpha in 0.0..1.0) { "alpha must be in [0, 1]" }
        val edge = (alpha * length / 2).toInt()
        val w = FloatArray(length) { 1f }
        if (edge == 0) return w
        val ramp = raisedCosineRamp(edge)
        for (i in 0 until edge) {
            w[i] = ramp[i]
            w[length - 1 - i] = ramp[i]
        }
        return w
    }
}
