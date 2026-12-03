package dev.sonolink.core.phy

import dev.sonolink.core.dsp.Fft
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FrameModulatorTest {
    @Test
    fun lengthEqualsTheAirtimeFormula() {
        val mod = FrameModulator(Profile.ULTRASONIC_ROBUST)
        for (len in listOf(1, 16, 160)) {
            val expected = 2048 + 384 + 6 * 960 + (16 * len + 12 + 7) / 8 * 960 + 480
            assertEquals(expected, FrameFormat.airtimeSamples(len), "len=$len")
            assertEquals(expected, mod.modulate(ByteArray(len) { it.toByte() }).size, "len=$len")
        }
        // Design examples: 16-byte ACK 0.86 s, 32-byte move 1.50 s.
        assertEquals(861, FrameFormat.airtimeMs(16))
        assertEquals(1501, FrameFormat.airtimeMs(32))
    }

    @Test
    fun peakDoesNotExceedOutputLevel() {
        for (level in listOf(0.5f, 0.2f)) {
            val wave = FrameModulator(Profile.ULTRASONIC_ROBUST, level).modulate(Random(1).nextBytes(32))
            val peak = wave.maxOf { abs(it) }
            assertTrue(peak <= level, "level=$level peak=$peak")
            assertTrue(peak >= 0.95f * level, "level=$level peak=$peak")
        }
    }

    @Test
    fun energyStaysInBandForBothProfiles() {
        for (profile in Profile.entries) {
            val wave = FrameModulator(profile).modulate(Random(2).nextBytes(32))
            val fraction = inBandFraction(wave, profile)
            assertTrue(fraction >= 0.95, "$profile in-band fraction=$fraction")
        }
    }

    @Test
    fun outOfRangeLengthsAreRejected() {
        val mod = FrameModulator(Profile.AUDIBLE_ROBUST)
        assertFailsWith<IllegalArgumentException> { mod.modulate(ByteArray(0)) }
        assertFailsWith<IllegalArgumentException> { mod.modulate(ByteArray(161)) }
        assertFailsWith<IllegalArgumentException> { FrameFormat.airtimeSamples(161) }
    }

    @Test
    fun profileBands() {
        assertEquals(17_750.0, Profile.ULTRASONIC_ROBUST.firstToneHz)
        assertEquals(19_687.5, Profile.ULTRASONIC_ROBUST.lastToneHz)
        assertEquals(4_000.0, Profile.AUDIBLE_ROBUST.firstToneHz)
        assertEquals(5_937.5, Profile.AUDIBLE_ROBUST.lastToneHz)
    }

    private fun inBandFraction(wave: FloatArray, profile: Profile): Double {
        val n = Fft.nextPowerOfTwo(wave.size)
        val re = DoubleArray(n) { if (it < wave.size) wave[it].toDouble() else 0.0 }
        val im = DoubleArray(n)
        Fft(n).forward(re, im)
        var total = 0.0
        var inBand = 0.0
        for (k in 0..n / 2) {
            val e = re[k] * re[k] + im[k] * im[k]
            total += e
            if (k * 48_000.0 / n in profile.bandLowHz..profile.bandHighHz) inBand += e
        }
        return inBand / total
    }
}
