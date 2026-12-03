package dev.sonolink.android.audio

import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PcmTest {
    @Test
    fun shortToFloatScalesToUnitRange() {
        val src = shortArrayOf(0, 16384, -16384, Short.MAX_VALUE, Short.MIN_VALUE, 99)
        val dst = FloatArray(6) { 42f }
        Pcm.toFloat(src, 5, dst)
        assertEquals(0f, dst[0])
        assertEquals(0.5f, dst[1])
        assertEquals(-0.5f, dst[2])
        assertEquals(32767f / 32768f, dst[3])
        assertEquals(-1f, dst[4])
        assertEquals(42f, dst[5], "samples past count are untouched")
    }

    @Test
    fun floatToShortClipsAndRounds() {
        val out = Pcm.toShort(floatArrayOf(0f, 1f, -1f, 1.7f, -3f, 0.5f, Float.NaN, 1e-6f))
        assertEquals(0, out[0].toInt())
        assertEquals(32767, out[1].toInt())
        assertEquals(-32767, out[2].toInt())
        assertEquals(32767, out[3].toInt())
        assertEquals(-32767, out[4].toInt())
        assertEquals(16384, out[5].toInt()) // 16383.5 rounds up
        assertEquals(0, out[6].toInt())
        assertEquals(0, out[7].toInt())
    }

    @Test
    fun roundTripErrorBelowOneStep() {
        val seed = 7
        val rnd = Random(seed)
        val src = FloatArray(10_000) { rnd.nextFloat() * 2f - 1f }
        val back = FloatArray(src.size)
        Pcm.toFloat(Pcm.toShort(src), src.size, back)
        for (i in src.indices) {
            // Half a step of rounding plus at most one step from the 32767 / 32768 scale asymmetry.
            assertTrue(abs(src[i] - back[i]) < 2f / 32768f, "seed $seed index $i: ${src[i]} -> ${back[i]}")
        }
    }

    @Test
    fun badCountRejected() {
        assertFailsWith<IllegalArgumentException> { Pcm.toFloat(ShortArray(4), 5, FloatArray(8)) }
        assertFailsWith<IllegalArgumentException> { Pcm.toFloat(ShortArray(8), 8, FloatArray(4)) }
    }

    @Test
    fun bufferSizeHasFloorAndDoublesMinimum() {
        assertEquals(19_200, AudioBuffers.bufferBytes(3_840))
        assertEquals(40_000, AudioBuffers.bufferBytes(20_000))
        assertEquals(19_200, AudioBuffers.bufferBytes(-2))
    }

    @Test
    fun playbackHeadComparisonSurvivesWrap() {
        assertTrue(AudioBuffers.playedPast(100, 100))
        assertTrue(!AudioBuffers.playedPast(99, 100))
        assertTrue(AudioBuffers.playedPast(Int.MIN_VALUE + 5, Int.MAX_VALUE - 5))
        assertTrue(!AudioBuffers.playedPast(Int.MAX_VALUE - 5, Int.MIN_VALUE + 5))
    }
}
