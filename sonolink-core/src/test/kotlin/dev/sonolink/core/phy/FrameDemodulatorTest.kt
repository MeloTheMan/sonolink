package dev.sonolink.core.phy

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class FrameDemodulatorTest {
    private val profile = Profile.ULTRASONIC_ROBUST
    private val modulator = FrameModulator(profile)
    private val demodulator = FrameDemodulator(profile)
    private val payload = Random(42).nextBytes(32)
    private val wave = modulator.modulate(payload)

    private fun assertSingleFrame(buffer: FloatArray, expected: ByteArray, start: Int, label: String) {
        val frames = demodulator.decodeAll(buffer).filterIsInstance<DemodResult.Frame>()
        if (frames.size != 1) fail("$label: expected one frame, got ${demodulator.decodeAll(buffer)}")
        assertContentEquals(expected, frames[0].data, label)
        assertTrue(kotlin.math.abs(frames[0].startSample - start) <= 40, "$label: start ${frames[0].startSample}")
    }

    @Test
    fun cleanRoundTripForBothProfiles() {
        for (p in Profile.entries) {
            val mod = FrameModulator(p)
            val demod = FrameDemodulator(p)
            for (len in listOf(1, 32, 160)) {
                val data = Random(len).nextBytes(len)
                val frame = mod.modulate(data)
                val buffer = Channel.addNoise(Channel.embed(frame, frame.size + 6000, 3000), 1e-4, Random(1))
                val results = demod.decodeAll(buffer)
                val frames = results.filterIsInstance<DemodResult.Frame>()
                assertEquals(1, frames.size, "$p len=$len results=$results")
                assertContentEquals(data, frames[0].data, "$p len=$len")
                assertEquals(3000L, frames[0].startSample, "$p len=$len")
                assertTrue(frames[0].peak > 0.95f, "$p len=$len peak=${frames[0].peak}")
            }
        }
    }

    @Test
    fun randomOffsetWithNoiseAt10DbInBandSnr() {
        val sigma = Channel.sigmaForInBandSnr(wave, 10.0)
        for (seed in 1..20) {
            val rnd = Random(seed)
            val offset = rnd.nextInt(48_000)
            val buffer = Channel.addNoise(Channel.embed(wave, wave.size + 60_000, offset), sigma, rnd)
            assertSingleFrame(buffer, payload, offset, "seed=$seed offset=$offset")
        }
    }

    @Test
    fun attenuatedToFivePercent() {
        val weak = Channel.scale(wave, 0.05f)
        val sigma = Channel.sigmaForInBandSnr(weak, 20.0)
        val buffer = Channel.addNoise(Channel.embed(weak, wave.size + 10_000, 4321), sigma, Random(3))
        assertSingleFrame(buffer, payload, 4321, "5 % amplitude")
    }

    @Test
    fun fractionalDelay() {
        for (delay in listOf(0.25, 0.5, 0.77)) {
            val buffer = Channel.fractionalDelay(Channel.embed(wave, wave.size + 4000, 2000), delay)
            assertSingleFrame(Channel.addNoise(buffer, 1e-3, Random(4)), payload, 2000, "delay=$delay")
        }
    }

    @Test
    fun echoTaps() {
        val rooms = listOf(
            listOf(5.0 to 0.5),
            listOf(12.0 to 0.4, 25.0 to 0.3),
            listOf(30.0 to 0.5),
            listOf(7.0 to 0.5, 15.0 to 0.35, 30.0 to 0.25),
        )
        for ((index, taps) in rooms.withIndex()) {
            val clean = Channel.echo(Channel.embed(wave, wave.size + 6000, 1500), taps)
            val sigma = Channel.sigmaForInBandSnr(wave, 20.0)
            val buffer = Channel.addNoise(clean, sigma, Random(10 + index))
            assertSingleFrame(buffer, payload, 1500, "echo $taps")
        }
    }

    @Test
    fun frequencyShiftOfFifteenHz() {
        for (hz in listOf(-15.0, 15.0)) {
            val shifted = Channel.frequencyShift(Channel.embed(wave, wave.size + 4000, 2500), hz)
            assertSingleFrame(Channel.addNoise(shifted, 1e-3, Random(5)), payload, 2500, "shift=$hz")
        }
    }

    @Test
    fun corruptedHeaderGivesFailedDetection() {
        val header = FrameCoding.header(payload.size)
        header[1] = (header[1].toInt() xor 0x5A).toByte()
        val bad = modulator.modulate(payload, header)
        val buffer = Channel.addNoise(Channel.embed(bad, bad.size + 4000, 2000), 1e-4, Random(6))
        val results = demodulator.decodeAll(buffer)
        assertTrue(results.none { it is DemodResult.Frame }, "results=$results")
        assertTrue(results.any { it is DemodResult.HeaderFailed && kotlin.math.abs(it.startSample - 2000) < 40 },
            "results=$results")
    }

    @Test
    fun sixtySecondsOfNoiseGiveNoFrame() {
        val rnd = Random(60)
        val noise = FloatArray(60 * FrameFormat.SAMPLE_RATE) { (0.1 * Channel.gaussian(rnd)).toFloat() }
        val results = demodulator.decodeAll(noise)
        assertTrue(results.none { it is DemodResult.Frame }, "results=$results")
        val maxPeak = demodulator.correlate(noise.copyOf(10 * FrameFormat.SAMPLE_RATE)).max()
        println("60 s noise: ${results.size} false sync peaks; max correlation over 10 s = $maxPeak")
    }
}
