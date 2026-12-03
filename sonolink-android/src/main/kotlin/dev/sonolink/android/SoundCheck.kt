package dev.sonolink.android

import dev.sonolink.core.phy.DemodResult
import dev.sonolink.core.phy.FrameDemodulator
import dev.sonolink.core.phy.Profile

/**
 * Result of the sound check of one profile.
 *
 * @property ok the probe frame was decoded from the device's own microphone.
 * @property peakCorrelation highest normalized sync correlation heard, in [0, 1] (about 0.4 is the detection
 *   threshold; a clean loopback is usually above 0.7).
 */
data class ProfileCheck(val ok: Boolean, val peakCorrelation: Float)

/**
 * Result of [SonoLinkAndroid.soundCheck]: which profiles this phone decodes from its own speaker (S-R13.6).
 *
 * @property results one entry per checked profile.
 */
data class SoundCheckReport(val results: Map<Profile, ProfileCheck>) {
    /** True when [profile] was checked and its probe decoded. */
    fun ok(profile: Profile): Boolean = results[profile]?.ok == true

    /** The profile to suggest: ultrasonic when it works, else audible when it works, else null. */
    val recommended: Profile?
        get() = SoundCheck.PREFERENCE.firstOrNull { ok(it) }
}

/** Pure part of the sound check: the probe frame and the decision on captured samples (unit-tested on the JVM). */
internal object SoundCheck {
    /** Profiles in order of preference. */
    val PREFERENCE: List<Profile> = listOf(Profile.ULTRASONIC_ROBUST, Profile.AUDIBLE_ROBUST)

    /** Silence recorded before the probe is played, in milliseconds. */
    const val LEAD_MS: Long = 300

    /** Recording kept after the probe ended (output latency and echo), in milliseconds. */
    const val TAIL_MS: Long = 500

    /** The known 16-byte probe of [profile]; the profile name is part of it so that the two probes differ. */
    fun probe(profile: Profile): ByteArray {
        val text = "SonoLink check " + if (profile == Profile.ULTRASONIC_ROBUST) "U" else "A"
        return text.encodeToByteArray().copyOf(PROBE_SIZE)
    }

    /** Decides whether [captured] (48 kHz mono) contains the probe of [profile]. Never throws. */
    fun evaluate(profile: Profile, captured: FloatArray): ProfileCheck {
        if (captured.isEmpty()) return ProfileCheck(false, 0f)
        val demod = FrameDemodulator(profile)
        val peak = demod.correlate(captured).maxOrNull()?.takeIf { it.isFinite() } ?: 0f
        val expected = probe(profile)
        val ok = demod.decodeAll(captured).any { it is DemodResult.Frame && it.data.contentEquals(expected) }
        return ProfileCheck(ok, peak.coerceIn(0f, 1f))
    }

    /** Concatenates captured chunks into one buffer. */
    fun concat(chunks: List<FloatArray>): FloatArray {
        val out = FloatArray(chunks.sumOf { it.size })
        var offset = 0
        for (c in chunks) {
            c.copyInto(out, offset)
            offset += c.size
        }
        return out
    }

    private const val PROBE_SIZE = 16
}
