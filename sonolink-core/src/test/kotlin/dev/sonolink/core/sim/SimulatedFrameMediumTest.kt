package dev.sonolink.core.sim

import dev.sonolink.core.phy.FrameFormat
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.sim.SimulatedFrameMedium.Outcome
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SimulatedFrameMediumTest {
    private class Rx(val radio: SimRadio, val frames: MutableList<Pair<Long, RxFrame>>)

    private fun TestScope.room(
        vararg names: String,
        seed: Long = 1,
        loss: Double = 0.0,
    ): Pair<SimulatedFrameMedium, List<Rx>> {
        val medium = SimulatedFrameMedium(Clock { testScheduler.currentTime }, seed, loss)
        val nodes = names.map { name ->
            val radio = medium.radio(name)
            val list = mutableListOf<Pair<Long, RxFrame>>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                radio.received.collect { list += testScheduler.currentTime to it }
            }
            Rx(radio, list)
        }
        return medium to nodes
    }

    private suspend fun startAll(nodes: List<Rx>) = nodes.forEach { it.radio.start() }

    @Test
    fun deliveryTimingIsLatencyPlusAirtime() = runTest {
        val (medium, nodes) = room("A", "B")
        val (a, b) = nodes
        startAll(nodes)
        delay(1000)
        val frame = Random(1).nextBytes(32)
        a.radio.transmit(frame)
        runCurrent()
        val air = FrameFormat.airtimeMs(32)
        assertEquals(1501L, air)
        assertEquals(1000 + medium.latencyMs + air, testScheduler.currentTime, "transmit returns at the frame end")
        assertEquals(1, b.frames.size)
        val (at, rx) = b.frames[0]
        assertContentEquals(frame, rx.bytes)
        assertEquals(1000 + medium.latencyMs, rx.startMs)
        assertEquals(rx.startMs + air, rx.endMs)
        assertEquals(rx.endMs, at, "delivered at the frame end")
        assertEquals(air, a.radio.airtimeMs(32))
    }

    @Test
    fun channelIsBusyWhileOnAirAtListenersOnly() = runTest {
        val (_, nodes) = room("A", "B")
        val (a, b) = nodes
        startAll(nodes)
        val job = launch { a.radio.transmit(ByteArray(16)) }
        delay(100)
        assertTrue(!b.radio.channel.value.busy, "busy before the latency elapsed")
        delay(100)
        assertTrue(b.radio.channel.value.busy)
        assertEquals(120 + FrameFormat.airtimeMs(16), b.radio.channel.value.busyUntilMs)
        assertTrue(!a.radio.channel.value.busy, "own transmission must not make the channel busy")
        job.join()
        assertTrue(!b.radio.channel.value.busy)
    }

    @Test
    fun lossRateWithinThreePercentOver2000Frames() = runTest {
        val (_, nodes) = room("A", "B", seed = 7, loss = 0.2)
        val (a, b) = nodes
        startAll(nodes)
        repeat(2000) { a.radio.transmit(byteArrayOf(it.toByte())) }
        val rate = 1.0 - b.frames.size / 2000.0
        assertTrue(abs(rate - 0.2) <= 0.03, "measured loss $rate for configured 0.2 (seed 7)")
    }

    @Test
    fun perLinkLossOverridesTheDefault() = runTest {
        val (medium, nodes) = room("A", "B", "C", seed = 8)
        val (a, b, c) = nodes
        startAll(nodes)
        medium.setLoss(a.radio, b.radio, 1.0)
        repeat(20) { a.radio.transmit(ByteArray(4)) }
        runCurrent()
        assertEquals(0, b.frames.size)
        assertEquals(20, c.frames.size)
    }

    @Test
    fun overlappingFramesAreLostAtTheReceiverThatHearsBoth() = runTest {
        val (medium, nodes) = room("A", "B", "C", "D")
        val (a, b, c, d) = nodes
        medium.setAudible(b.radio, d.radio, false)
        startAll(nodes)
        val ja = launch { a.radio.transmit(ByteArray(40) { 1 }) }
        delay(500)
        val jb = launch { b.radio.transmit(ByteArray(10) { 2 }) }
        ja.join()
        jb.join()
        assertTrue(c.frames.isEmpty(), "C heard both and must lose both: ${c.frames}")
        assertEquals(1, d.frames.size, "D hears only A")
        assertEquals(1, d.frames[0].second.bytes[0].toInt())
        assertTrue(medium.trace.any { it.to == "C" && it.outcome == Outcome.COLLISION })
    }

    @Test
    fun transmitterHearsNothingWhileOnAir() = runTest {
        val (medium, nodes) = room("A", "B")
        val (a, b) = nodes
        startAll(nodes)
        val ja = launch { a.radio.transmit(ByteArray(80)) }
        delay(1000)
        b.radio.transmit(ByteArray(8))
        ja.join()
        assertTrue(a.frames.isEmpty(), "A was on air during B's frame")
        assertTrue(b.frames.isEmpty(), "B was on air during A's frame")
        assertEquals(setOf(Outcome.HALF_DUPLEX), medium.trace.map { it.outcome }.toSet())
    }

    @Test
    fun inaudibleLinkNeverDelivers() = runTest {
        val (medium, nodes) = room("A", "B", loss = 0.0)
        val (a, b) = nodes
        medium.setAudible(a.radio, b.radio, false)
        startAll(nodes)
        val busySeen = mutableListOf<Boolean>()
        val sampler = launch { repeat(200) { delay(100); busySeen += b.radio.channel.value.busy } }
        repeat(20) { a.radio.transmit(ByteArray(4)) }
        sampler.join()
        assertTrue(b.frames.isEmpty())
        assertTrue(busySeen.none { it }, "an inaudible transmission made the channel busy")
    }

    @Test
    fun stoppedRadioReceivesNothing() = runTest {
        val (_, nodes) = room("A", "B")
        val (a, b) = nodes
        a.radio.start()
        a.radio.transmit(ByteArray(4))
        assertTrue(b.frames.isEmpty())
        b.radio.start()
        a.radio.transmit(ByteArray(4))
        runCurrent()
        assertEquals(1, b.frames.size)
    }

    @Test
    fun cancelledTransmissionIsDeliveredToNobody() = runTest {
        val (_, nodes) = room("A", "B")
        val (a, b) = nodes
        startAll(nodes)
        val job = launch { a.radio.transmit(ByteArray(40)) }
        delay(800)
        job.cancel()
        delay(5000)
        assertTrue(b.frames.isEmpty())
        assertTrue(!b.radio.channel.value.busy)
    }

    @Test
    fun sameSeedGivesTheSameTrace() {
        fun scenario(seed: Long): List<SimulatedFrameMedium.TraceEvent> {
            var trace: List<SimulatedFrameMedium.TraceEvent> = emptyList()
            runTest {
                val (medium, nodes) = room("A", "B", "C", seed = seed, loss = 0.3)
                startAll(nodes)
                val jobs = nodes.mapIndexed { i, n ->
                    launch {
                        val rnd = Random(i)
                        repeat(30) {
                            delay(rnd.nextLong(0, 3000))
                            n.radio.transmit(ByteArray(1 + rnd.nextInt(30)))
                        }
                    }
                }
                jobs.forEach { it.join() }
                trace = medium.trace
            }
            return trace
        }
        val first = scenario(11)
        assertEquals(180, first.size)
        assertEquals(first, scenario(11), "seed 11 gave two different traces")
        assertNotEquals(first, scenario(12), "seeds 11 and 12 gave the same trace")
    }
}
