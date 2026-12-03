package dev.sonolink.android

import dev.sonolink.core.phy.FrameModulator
import dev.sonolink.core.phy.Profile
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SoundCheckTest {
    /** [frame] at [offset] samples in Gaussian noise of RMS [noise], times [gain] (a speaker-to-mic loopback). */
    private fun capture(frame: FloatArray, offset: Int, gain: Float, noise: Double, seed: Int): FloatArray {
        val random = Random(seed)
        val out = FloatArray(offset + frame.size + 24_000)
        for (i in out.indices) {
            val u1 = random.nextDouble().coerceAtLeast(1e-12)
            val g = kotlin.math.sqrt(-2 * kotlin.math.ln(u1)) * kotlin.math.cos(2 * Math.PI * random.nextDouble())
            out[i] = (noise * g).toFloat()
        }
        for (i in frame.indices) out[offset + i] += frame[i] * gain
        return out
    }

    @Test
    fun probeHeardFromOwnSpeakerIsOk() {
        for (profile in Profile.entries) {
            val frame = FrameModulator(profile).modulate(SoundCheck.probe(profile))
            for (seed in 1..3) {
                val check = SoundCheck.evaluate(profile, capture(frame, 14_400 + seed * 377, 0.2f, 0.005, seed))
                assertTrue(check.ok, "$profile seed $seed: $check")
                assertTrue(check.peakCorrelation > 0.6f, "$profile seed $seed: $check")
            }
        }
    }

    @Test
    fun silenceOtherFramesAndTheOtherProfileAreNotOk() {
        val p = Profile.ULTRASONIC_ROBUST
        val noise = SoundCheck.evaluate(p, capture(FloatArray(0), 48_000, 0f, 0.01, 7))
        assertFalse(noise.ok)
        assertTrue(noise.peakCorrelation < 0.4f, "noise peak ${noise.peakCorrelation}")
        val other = FrameModulator(p).modulate("not the probe!!!".encodeToByteArray())
        assertFalse(SoundCheck.evaluate(p, capture(other, 9_600, 0.2f, 0.005, 8)).ok, "another frame")
        val audible = FrameModulator(Profile.AUDIBLE_ROBUST).modulate(SoundCheck.probe(Profile.AUDIBLE_ROBUST))
        assertFalse(SoundCheck.evaluate(p, capture(audible, 9_600, 0.2f, 0.005, 9)).ok, "other profile")
        val frame = FrameModulator(p).modulate(SoundCheck.probe(p))
        val cut = capture(frame, 9_600, 0.2f, 0.005, 10).copyOf(9_600 + frame.size / 2)
        assertFalse(SoundCheck.evaluate(p, cut).ok, "probe cut in half")
        assertEquals(ProfileCheck(false, 0f), SoundCheck.evaluate(p, FloatArray(0)))
    }

    @Test
    fun probesDifferPerProfileAndConcatKeepsOrder() {
        assertEquals(16, SoundCheck.probe(Profile.ULTRASONIC_ROBUST).size)
        assertFalse(SoundCheck.probe(Profile.ULTRASONIC_ROBUST).contentEquals(SoundCheck.probe(Profile.AUDIBLE_ROBUST)))
        val joined = SoundCheck.concat(listOf(floatArrayOf(1f, 2f), floatArrayOf(), floatArrayOf(3f)))
        assertTrue(joined.contentEquals(floatArrayOf(1f, 2f, 3f)))
    }

    @Test
    fun recommendationPrefersUltrasonic() {
        val good = ProfileCheck(true, 0.8f)
        val bad = ProfileCheck(false, 0.2f)
        val u = Profile.ULTRASONIC_ROBUST
        val a = Profile.AUDIBLE_ROBUST
        assertEquals(u, SoundCheckReport(mapOf(u to good, a to good)).recommended)
        assertEquals(a, SoundCheckReport(mapOf(u to bad, a to good)).recommended)
        assertNull(SoundCheckReport(mapOf(u to bad, a to bad)).recommended)
        assertNull(SoundCheckReport(emptyMap()).recommended)
        assertTrue(SoundCheckReport(mapOf(u to good)).ok(u))
        assertFalse(SoundCheckReport(mapOf(u to good)).ok(a))
    }
}
