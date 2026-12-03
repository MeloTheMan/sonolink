package dev.sonolink.core.phy

/**
 * Frame layout shared by both profiles (design §3.1):
 * chirp (2,048) + gap (384) + 6 header symbols + body symbols + tail (480), symbols of 960 samples at 48 kHz.
 */
public object FrameFormat {
    /** Sample rate of every waveform, in Hz. */
    public const val SAMPLE_RATE: Int = 48_000

    /** Samples per symbol (tone + guard). */
    public const val SYMBOL_SAMPLES: Int = 960

    /** Tone samples per symbol, also the analysis window. */
    public const val TONE_SAMPLES: Int = 768

    /** Silent guard samples after each tone. */
    public const val GUARD_SAMPLES: Int = SYMBOL_SAMPLES - TONE_SAMPLES

    /** Raised-cosine ramp length at each tone edge. */
    public const val RAMP_SAMPLES: Int = 48

    /** Bin spacing in Hz (`SAMPLE_RATE / TONE_SAMPLES`). */
    public const val BIN_HZ: Double = 62.5

    /** Number of tones: two groups of 16. */
    public const val TONES: Int = 32

    /** Tones per group; one tone of each group sounds in every symbol. */
    public const val TONES_PER_GROUP: Int = 16

    /** Coded bits per symbol (4 per group). */
    public const val BITS_PER_SYMBOL: Int = 8

    /** Sync chirp length. */
    public const val CHIRP_SAMPLES: Int = 2048

    /** Fraction of the chirp covered by its raised-cosine taper. */
    public const val CHIRP_TAPER: Double = 0.1

    /** Silence between the chirp and the first header symbol. */
    public const val CHIRP_GAP_SAMPLES: Int = 384

    /** Offset of the first header symbol from the frame start. */
    public const val HEADER_OFFSET: Int = CHIRP_SAMPLES + CHIRP_GAP_SAMPLES

    /** Header symbols: `[length][CRC-8]` coded to 44 bits, padded to 48. */
    public const val HEADER_SYMBOLS: Int = 6

    /** Offset of the first body symbol from the frame start. */
    public const val BODY_OFFSET: Int = HEADER_OFFSET + HEADER_SYMBOLS * SYMBOL_SAMPLES

    /** Silence after the last symbol. */
    public const val TAIL_SAMPLES: Int = 480

    /** Smallest body length in bytes. */
    public const val MIN_LENGTH: Int = 1

    /** Largest body length in bytes. */
    public const val MAX_LENGTH: Int = 160

    /** Number of body symbols for a body of [length] bytes: `ceil((16·length + 12) / 8)`. */
    public fun bodySymbols(length: Int): Int {
        requireLength(length)
        return (16 * length + 12 + BITS_PER_SYMBOL - 1) / BITS_PER_SYMBOL
    }

    /** Exact frame length in samples for a body of [length] bytes. */
    public fun airtimeSamples(length: Int): Int = BODY_OFFSET + bodySymbols(length) * SYMBOL_SAMPLES + TAIL_SAMPLES

    /** Frame airtime in milliseconds, rounded up. */
    public fun airtimeMs(length: Int): Long = (airtimeSamples(length).toLong() * 1000 + SAMPLE_RATE - 1) / SAMPLE_RATE

    /** Converts a sample count to milliseconds (rounded down). */
    public fun samplesToMs(samples: Long): Long = samples * 1000 / SAMPLE_RATE

    private fun requireLength(length: Int) {
        require(length in MIN_LENGTH..MAX_LENGTH) { "Frame length must be in $MIN_LENGTH..$MAX_LENGTH: $length" }
    }
}
