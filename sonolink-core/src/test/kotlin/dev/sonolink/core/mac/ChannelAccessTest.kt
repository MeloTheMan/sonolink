package dev.sonolink.core.mac

import dev.sonolink.core.api.Timing
import dev.sonolink.core.phy.FrameFormat
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.sim.SimulatedFrameMedium
import dev.sonolink.core.sim.SimulatedFrameMedium.Outcome
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChannelAccessTest {
    /** Draws [values] in order, then repeats the last one (clamped into the requested range). */
    private class FixedRandom(private vararg val values: Int) : Random() {
        private var next = 0

        private fun take(): Int = values[minOf(next++, values.size - 1)]

        override fun nextBits(bitCount: Int): Int = 0
        override fun nextInt(until: Int): Int = take().coerceIn(0, until - 1)
        override fun nextInt(from: Int, until: Int): Int = take().coerceIn(from, until - 1)
    }

    /** Records the virtual time of every transmit call. */
    private class RecordingRadio(private val inner: Radio, private val clock: Clock) : Radio by inner {
        val calls = mutableListOf<Long>()
        override suspend fun transmit(frame: ByteArray) {
            calls += clock.nowMs()
            inner.transmit(frame)
        }
    }

    private val timing = Timing()
    private val latency = 120L

    private fun TestScope.setup(names: Int, seed: Long = 1): Pair<SimulatedFrameMedium, List<RecordingRadio>> {
        val clock = Clock { testScheduler.currentTime }
        val medium = SimulatedFrameMedium(clock, seed, latencyMs = latency)
        return medium to List(names) { RecordingRadio(medium.radio("N$it"), clock) }
    }

    private fun TestScope.mac(radio: Radio, random: Random) =
        ChannelAccess(radio, Clock { testScheduler.currentTime }, random, timing, backgroundScope)

    @Test
    fun normalFrameWaitsForIdlePlusDifs() = runTest {
        val (_, radios) = setup(2)
        val (a, b) = radios
        val macA = mac(a, FixedRandom(0))
        launch { b.transmit(ByteArray(40)) }
        delay(500)
        macA.send(ByteArray(8), Priority.NORMAL)
        val busyEnd = latency + FrameFormat.airtimeMs(40)
        assertEquals(listOf(busyEnd + timing.difsMs), a.calls)
    }

    @Test
    fun normalFrameOnAnIdleChannelGoesAfterDifsAndBackoff() = runTest {
        val (_, radios) = setup(1)
        delay(10_000)
        val macA = mac(radios[0], FixedRandom(2))
        macA.send(ByteArray(8), Priority.NORMAL)
        assertEquals(listOf(10_000 + 2 * timing.slotMs), radios[0].calls, "idle long enough: only the backoff")
    }

    @Test
    fun backoffFreezesWhileBusy() = runTest {
        val (_, radios) = setup(2)
        val (a, b) = radios
        val macA = mac(a, FixedRandom(5, 1)) // backoff 5, then 1 extra slot when the countdown resumes
        macA.onRoundFailed() // cw = 8, so that a backoff of 5 slots is possible
        // A has never seen the channel busy, so its countdown starts at once: slots end at 150, 300, 450, 600...
        // B's frame is on the air from 520 (transmit at 400 + 120 ms latency): slots 1 to 3 counted, slot 4
        // interrupted. After B's frame: DIFS, then the 2 remaining slots plus 1 extra (a restart would need 5).
        launch {
            delay(400)
            b.transmit(ByteArray(20))
        }
        macA.send(ByteArray(8), Priority.NORMAL)
        val busyEnd = 400 + latency + FrameFormat.airtimeMs(20)
        assertEquals(listOf(busyEnd + timing.difsMs + 3 * timing.slotMs), a.calls, "frozen countdown, not restarted")
    }

    @Test
    fun reservationDelaysNormalButNotResponse() = runTest {
        val (_, radios) = setup(1)
        val a = radios[0]
        val macA = mac(a, FixedRandom(0))
        delay(1000)
        macA.reserve(6000)
        assertTrue(macA.send(ByteArray(8), Priority.RESPONSE, atMs = 1200))
        macA.send(ByteArray(8), Priority.NORMAL)
        assertEquals(listOf(1200L, 6000L), a.calls)
    }

    @Test
    fun ownHoldDelaysNormalUntilReleased() = runTest {
        val (_, radios) = setup(1)
        val a = radios[0]
        val macA = mac(a, FixedRandom(0))
        delay(1000)
        macA.hold(50_000)
        launch {
            delay(2000)
            macA.releaseHold()
        }
        macA.send(ByteArray(8), Priority.NORMAL)
        assertEquals(listOf(3000L), a.calls)
    }

    @Test
    fun responseIsDroppedWhenTheChannelStaysBusy() = runTest {
        val (_, radios) = setup(2)
        val (a, b) = radios
        val macA = mac(a, FixedRandom(0))
        launch { b.transmit(ByteArray(80)) }
        delay(500)
        assertFalse(macA.send(ByteArray(8), Priority.RESPONSE, atMs = 600))
        assertTrue(a.calls.isEmpty())
        // A response that finds the channel busy but clearing within 300 ms still goes.
        val busyEnd = latency + FrameFormat.airtimeMs(80)
        assertTrue(macA.send(ByteArray(8), Priority.RESPONSE, atMs = busyEnd - 200))
        assertEquals(listOf(busyEnd), a.calls)
    }

    @Test
    fun burstFramesFollowAfterTheBurstGap() = runTest {
        val (_, radios) = setup(1)
        val a = radios[0]
        val macA = mac(a, FixedRandom(0))
        delay(1000)
        macA.send(ByteArray(8), Priority.NORMAL)
        macA.send(ByteArray(8), Priority.BURST)
        val end = 1000 + latency + FrameFormat.airtimeMs(8)
        assertEquals(listOf(1000L, end + timing.burstGapMs), a.calls)
    }

    @Test
    fun contentionWindowDoublesAndResets() = runTest {
        val (_, radios) = setup(1)
        val macA = mac(radios[0], Random(1))
        assertEquals(4, macA.contentionWindow)
        macA.onRoundFailed()
        assertEquals(8, macA.contentionWindow)
        repeat(5) { macA.onRoundFailed() }
        assertEquals(32, macA.contentionWindow)
        macA.onRoundSucceeded()
        assertEquals(4, macA.contentionWindow)
    }

    @Test
    fun threeNodesTenFramesEachMostlyCollisionFree() {
        var clean = 0
        val perSeed = mutableListOf<String>()
        for (seed in 1L..10L) {
            runTest {
                val (medium, radios) = setup(3, seed)
                radios.forEach { it.start() }
                val macs = radios.mapIndexed { i, r -> mac(r, Random(seed * 10 + i)) }
                val jobs = macs.mapIndexed { i, m ->
                    launch { repeat(10) { m.send(ByteArray(20) { i.toByte() }, Priority.NORMAL) } }
                }
                jobs.forEach { it.join() }
                // A frame is clean when no other node lost it to a collision or to half-duplex.
                val byFrame = medium.trace.groupBy { it.from to it.endMs }
                assertEquals(30, byFrame.size, "seed $seed")
                val n = byFrame.values.count { events ->
                    events.none { it.outcome == Outcome.COLLISION || it.outcome == Outcome.HALF_DUPLEX }
                }
                clean += n
                assertTrue(n >= 18, "seed $seed: only $n/30 frames collision-free")
                perSeed += "seed $seed: $n/30 in ${testScheduler.currentTime} ms"
            }
        }
        println("ChannelAccessTest: $clean/300 frames collision-free; ${perSeed.joinToString("; ")}")
        assertTrue(clean >= 240, "only $clean/300 frames collision-free: $perSeed")
    }
}
