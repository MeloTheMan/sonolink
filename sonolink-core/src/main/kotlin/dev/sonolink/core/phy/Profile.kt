package dev.sonolink.core.phy

/**
 * Acoustic profile: where in the spectrum the 32 tones of the modem sit. Every other modem number is shared
 * (see [FrameFormat]).
 *
 * @property firstBin index `b0` of the lowest tone, in bins of [FrameFormat.BIN_HZ].
 */
public enum class Profile(public val firstBin: Int) {
    /** Default near-ultrasonic profile, 17,750 to 19,687.5 Hz. Inaudible to most adults. */
    ULTRASONIC_ROBUST(284),

    /** Audible fallback, 4,000 to 5,937.5 Hz, for phones whose speaker or microphone cut the ultrasonic band. */
    AUDIBLE_ROBUST(64),
    ;

    /** Frequency of the lowest tone in Hz. */
    public val firstToneHz: Double get() = firstBin * FrameFormat.BIN_HZ

    /** Frequency of the highest tone in Hz. */
    public val lastToneHz: Double get() = (firstBin + FrameFormat.TONES - 1) * FrameFormat.BIN_HZ

    /** Lower edge of the in-band region used for energy and SNR measurements (first tone − 125 Hz). */
    public val bandLowHz: Double get() = firstToneHz - BAND_MARGIN_HZ

    /** Upper edge of the in-band region used for energy and SNR measurements (last tone + 125 Hz). */
    public val bandHighHz: Double get() = lastToneHz + BAND_MARGIN_HZ

    /** Frequency in Hz of tone [index] (0..31). */
    public fun toneHz(index: Int): Double = (firstBin + index) * FrameFormat.BIN_HZ

    private companion object {
        const val BAND_MARGIN_HZ = 2 * FrameFormat.BIN_HZ
    }
}
