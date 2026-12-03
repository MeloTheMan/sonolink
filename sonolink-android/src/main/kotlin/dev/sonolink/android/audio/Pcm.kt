package dev.sonolink.android.audio

import kotlin.math.roundToInt

/** Conversions between 16-bit PCM and the SDK's float samples in [-1, 1]. Pure, no Android dependency. */
object Pcm {
    private const val SCALE_IN = 1f / 32768f
    private const val SCALE_OUT = 32767f

    /** Converts the first [count] samples of [src] into [dst] (offset 0): `s / 32768`, so the result is in [-1, 1). */
    fun toFloat(src: ShortArray, count: Int, dst: FloatArray) {
        require(count in 0..src.size && count <= dst.size) { "count $count out of range" }
        for (i in 0 until count) dst[i] = src[i] * SCALE_IN
    }

    /** Converts [src] to 16-bit PCM, clipping to [-1, 1] and rounding to the nearest step. NaN becomes 0. */
    fun toShort(src: FloatArray): ShortArray {
        val out = ShortArray(src.size)
        for (i in src.indices) {
            val v = src[i]
            out[i] = when {
                v.isNaN() -> 0
                v >= 1f -> Short.MAX_VALUE
                v <= -1f -> (-Short.MAX_VALUE).toShort()
                else -> (v * SCALE_OUT).roundToInt().toShort()
            }
        }
        return out
    }
}

/** Microphone source used for capture. */
enum class CaptureSource(
    /** The `MediaRecorder.AudioSource` constant. */
    val androidSource: Int,
) {
    /** Raw microphone signal, no processing at all (best for 18 kHz). */
    UNPROCESSED(android.media.MediaRecorder.AudioSource.UNPROCESSED),

    /** Tuned for speech recognition: no echo cancelling or noise suppression on most devices. */
    VOICE_RECOGNITION(android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION),
    ;

    companion object {
        /**
         * Picks the source from the value of `AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED`
         * (`"true"` when supported, null or anything else otherwise). `MIC` and `VOICE_COMMUNICATION` are never
         * used: their echo cancelling and noise suppression remove the 18 kHz band.
         */
        fun choose(unprocessedSupportProperty: String?): CaptureSource =
            if (unprocessedSupportProperty == "true") UNPROCESSED else VOICE_RECOGNITION
    }
}

/** Buffer sizing and chunking constants of the Android audio layer. Pure. */
object AudioBuffers {
    /** Samples per capture read: one symbol, 20 ms at 48 kHz. */
    const val READ_SAMPLES: Int = 960

    /** Minimum buffer: 200 ms of 16-bit mono at 48 kHz, so a late read loop does not drop samples. */
    const val MIN_BUFFER_BYTES: Int = 9_600 * 2

    /** Buffer size in bytes from `getMinBufferSize()`: at least twice the minimum and [MIN_BUFFER_BYTES]. */
    fun bufferBytes(minBufferSize: Int): Int = maxOf(minBufferSize * 2, MIN_BUFFER_BYTES)

    /**
     * True when the playback head has passed [targetFrames], both counted from the same origin. Works across
     * the 32-bit wrap of `AudioTrack.getPlaybackHeadPosition()`.
     */
    fun playedPast(headFrames: Int, targetFrames: Int): Boolean = headFrames - targetFrames >= 0
}
