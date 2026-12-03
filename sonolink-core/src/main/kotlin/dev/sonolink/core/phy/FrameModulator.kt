package dev.sonolink.core.phy

import dev.sonolink.core.dsp.Chirp
import dev.sonolink.core.dsp.Windows
import kotlin.math.PI
import kotlin.math.sin

/**
 * Turns 1..160 bytes into a 48 kHz mono waveform (design §3.1–3.2): sync chirp at [outputLevel], then header and
 * body symbols of two simultaneous tones at `outputLevel / 2` each, with raised-cosine ramps on every tone edge.
 *
 * Waveforms are precomputed once per instance; [modulate] is a pure function of its input.
 *
 * @property profile acoustic profile of the produced frames.
 * @property outputLevel peak amplitude of the waveform, in (0, 1].
 */
public class FrameModulator(public val profile: Profile, public val outputLevel: Float = 0.5f) {
    init {
        require(outputLevel > 0f && outputLevel <= 1f) { "outputLevel must be in (0, 1]: $outputLevel" }
    }

    private val chirp: FloatArray = syncChirp(profile, outputLevel)

    private val tones: Array<FloatArray> = Array(FrameFormat.TONES) { index ->
        val ramp = Windows.raisedCosineRamp(FrameFormat.RAMP_SAMPLES)
        val n = FrameFormat.TONE_SAMPLES
        val bin = profile.firstBin + index
        FloatArray(n) { i ->
            val gain = when {
                i < ramp.size -> ramp[i]
                i >= n - ramp.size -> ramp[n - 1 - i]
                else -> 1f
            }
            (outputLevel / 2 * gain * sin(2.0 * PI * bin * i / n)).toFloat()
        }
    }

    /** Airtime in samples of a frame carrying [length] bytes. */
    public fun airtimeSamples(length: Int): Int = FrameFormat.airtimeSamples(length)

    /**
     * Modulates [data] (1..160 bytes) into a waveform of exactly `airtimeSamples(data.size)` samples.
     *
     * @throws IllegalArgumentException if the length is out of range (a programmer error).
     */
    public fun modulate(data: ByteArray): FloatArray = modulate(data, FrameCoding.header(data.size))

    /** Modulates with explicit header bytes; tests use it to send a header with a wrong CRC. */
    internal fun modulate(data: ByteArray, header: ByteArray): FloatArray {
        require(data.size in FrameFormat.MIN_LENGTH..FrameFormat.MAX_LENGTH) {
            "Frame length must be in ${FrameFormat.MIN_LENGTH}..${FrameFormat.MAX_LENGTH}: ${data.size}"
        }
        val out = FloatArray(FrameFormat.airtimeSamples(data.size))
        chirp.copyInto(out, 0)
        writeSymbols(out, FrameFormat.HEADER_OFFSET, FrameCoding.headerBits(header), FrameFormat.HEADER_SYMBOLS)
        writeSymbols(out, FrameFormat.BODY_OFFSET, FrameCoding.bodyBits(data), FrameFormat.bodySymbols(data.size))
        return out
    }

    private fun writeSymbols(out: FloatArray, offset: Int, bits: ByteArray, symbols: Int) {
        for (s in 0 until symbols) {
            val a = tones[FrameCoding.toneOf(bits, s, 0)]
            val b = tones[FrameFormat.TONES_PER_GROUP + FrameCoding.toneOf(bits, s, 1)]
            val start = offset + s * FrameFormat.SYMBOL_SAMPLES
            for (i in 0 until FrameFormat.TONE_SAMPLES) out[start + i] = a[i] + b[i]
        }
    }

    internal companion object {
        /** The sync chirp of [profile] at peak [level]: first tone to last tone, 2,048 samples, 10 % taper. */
        fun syncChirp(profile: Profile, level: Float): FloatArray = Chirp.linear(
            profile.firstToneHz,
            profile.lastToneHz,
            FrameFormat.CHIRP_SAMPLES,
            FrameFormat.SAMPLE_RATE,
            level,
            FrameFormat.CHIRP_TAPER,
        )
    }
}
