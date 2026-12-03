package dev.sonolink.core.phy

import dev.sonolink.core.radio.ChannelState
import dev.sonolink.core.radio.RxFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StreamingReceiverTest {
    private val profile = Profile.ULTRASONIC_ROBUST
    private val modulator = FrameModulator(profile)
    private val rate = FrameFormat.SAMPLE_RATE

    private class Run(val frames: List<RxFrame>, val states: List<Pair<Long, ChannelState>>)

    private fun feed(stream: FloatArray, chunkSize: (Int) -> Int): Run {
        val receiver = StreamingReceiver(profile)
        val frames = mutableListOf<RxFrame>()
        val states = mutableListOf<Pair<Long, ChannelState>>()
        var pos = 0
        var index = 0
        while (pos < stream.size) {
            val n = minOf(chunkSize(index++), stream.size - pos)
            val chunk = stream.copyOfRange(pos, pos + n)
            pos += n
            val nowMs = pos.toLong() * 1000 / rate
            frames += receiver.process(chunk, nowMs)
            states += nowMs to receiver.channelState
        }
        return Run(frames, states)
    }

    @Test
    fun tenFramesInThirtySecondsOfNoiseWithRandomChunks() {
        val seed = 77
        val rnd = Random(seed)
        val sent = mutableListOf<Pair<Int, ByteArray>>()
        val stream = FloatArray(30 * rate)
        var pos = rate / 2
        repeat(10) {
            val data = rnd.nextBytes(4 + rnd.nextInt(17))
            val wave = modulator.modulate(data)
            wave.copyInto(stream, pos)
            sent += pos to data
            pos += wave.size + (0.2 * rate + rnd.nextDouble() * 1.8 * rate).toInt()
        }
        assertTrue(pos <= stream.size, "layout overflows 30 s: $pos")
        val sigma = Channel.sigmaForInBandSnr(modulator.modulate(sent[0].second), 15.0)
        val noisy = Channel.addNoise(stream, sigma, rnd)
        val run = feed(noisy) { 1 + rnd.nextInt(5000) }
        assertEquals(sent.size, run.frames.size, "seed=$seed frames=${run.frames}")
        for ((i, frame) in run.frames.withIndex()) {
            assertContentEquals(sent[i].second, frame.bytes, "seed=$seed frame $i")
            val expectedStartMs = sent[i].first.toLong() * 1000 / rate
            assertTrue(abs(frame.startMs - expectedStartMs) <= 2, "seed=$seed frame $i start ${frame.startMs}")
            val expectedEndMs = (sent[i].first + FrameFormat.airtimeSamples(frame.bytes.size)).toLong() * 1000 / rate
            assertTrue(abs(frame.endMs - expectedEndMs) <= 2, "seed=$seed frame $i end ${frame.endMs}")
        }
    }

    @Test
    fun busyFromHeaderDecodeUntilFrameEnd() {
        val data = Random(8).nextBytes(40)
        val wave = modulator.modulate(data)
        val start = rate
        val stream = Channel.embed(wave, wave.size + 4 * rate, start)
        val noisy = Channel.addNoise(stream, Channel.sigmaForInBandSnr(wave, 15.0), Random(9))
        val run = feed(noisy) { 960 }
        assertEquals(1, run.frames.size)
        val endMs = (start + wave.size).toLong() * 1000 / rate
        val headerMs = (start + FrameFormat.BODY_OFFSET).toLong() * 1000 / rate
        val announced = run.states.first { abs(it.second.busyUntilMs - endMs) <= 2 }
        assertTrue(announced.first in headerMs..headerMs + 300, "length busy published at ${announced.first}")
        for ((t, s) in run.states) {
            if (t in announced.first until endMs - 20) {
                assertTrue(s.busy && abs(s.busyUntilMs - endMs) <= 2, "t=$t state=$s")
            }
            if (t >= endMs + 300) assertFalse(s.busy, "t=$t state=$s")
        }
    }

    @Test
    fun maximumLengthFrameLongerThanTheReceiveBuffer() {
        val rnd = Random(31)
        val data = rnd.nextBytes(FrameFormat.MAX_LENGTH)
        val wave = modulator.modulate(data)
        assertTrue(wave.size > (1 shl 17), "a 160-byte frame should outlast the 2.7 s ring buffer")
        val stream = Channel.embed(wave, wave.size + 2 * rate, rate / 3)
        val noisy = Channel.addNoise(stream, Channel.sigmaForInBandSnr(wave, 12.0), rnd)
        val run = feed(noisy) { 1 + rnd.nextInt(5000) }
        assertEquals(1, run.frames.size, "frames=${run.frames}")
        assertContentEquals(data, run.frames[0].bytes)
    }

    @Test
    fun energyThresholdIsEightDbAboveTheFloor() {
        val rnd = Random(13)
        val sigma = 0.01
        val stream = FloatArray(7 * rate) { (sigma * Channel.gaussian(rnd)).toFloat() }
        // In-band noise power: sigma² over the 2,187.5 Hz in-band region of a 24 kHz wide spectrum.
        val noisePower = sigma * sigma * (profile.bandHighHz - profile.bandLowHz) / (rate / 2.0)
        fun amplitudeFor(totalOverFloorDb: Double) = sqrt(2 * noisePower * (Math.pow(10.0, totalOverFloorDb / 10) - 1))
        val weak = amplitudeFor(4.0)
        val strong = amplitudeFor(12.0)
        for (i in 3 * rate until (3.5 * rate).toInt()) stream[i] += (weak * sin(2 * PI * 18_500.0 * i / rate)).toFloat()
        for (i in 5 * rate until (5.5 * rate).toInt()) stream[i] += (strong * sin(2 * PI * 18_500.0 * i / rate)).toFloat()
        val run = feed(stream) { 960 }
        assertTrue(run.states.filter { it.first in 1000L until 4900L }.none { it.second.busy }, "busy at +4 dB")
        assertTrue(run.states.filter { it.first in 5100L..5600L }.count { it.second.busy } >= 10, "idle at +12 dB")
    }

    @Test
    fun energyBusyOnALoudInBandTone() {
        val rnd = Random(12)
        val stream = FloatArray(6 * rate) { (0.01 * Channel.gaussian(rnd)).toFloat() }
        for (i in 3 * rate until (3.5 * rate).toInt()) stream[i] += (0.3 * sin(2 * PI * 18_500.0 * i / rate)).toFloat()
        val run = feed(stream) { 960 }
        assertTrue(run.frames.isEmpty())
        assertTrue(run.states.filter { it.first in 1000L until 3000L }.none { it.second.busy }, "busy before tone")
        assertTrue(run.states.filter { it.first in 3100L..3600L }.count { it.second.busy } >= 10, "not busy on tone")
        assertTrue(run.states.filter { it.first >= 4000L }.none { it.second.busy }, "busy after tone")
    }
}
