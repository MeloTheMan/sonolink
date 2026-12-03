package dev.sonolink.core.radio

import dev.sonolink.core.phy.Profile
import dev.sonolink.core.sim.SimulatedAudioMedium
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModemRadioSimTest {
    private class Node(val radio: ModemRadio, val received: MutableList<RxFrame>)

    private fun TestScope.room(seed: Long, names: List<String>, farPairs: Set<Pair<Int, Int>> = emptySet()): List<Node> {
        val clock = Clock { testScheduler.currentTime }
        val medium = SimulatedAudioMedium(clock, noiseRms = 0.002, seed = seed)
        val ios = names.map { medium.node(it) }
        for (i in ios.indices) {
            for (j in i + 1 until ios.size) {
                medium.link(ios[i], ios[j], gain = if (i to j in farPairs) 0.05 else 0.3, delayMs = 3.0)
            }
        }
        return ios.map { io ->
            val radio = ModemRadio(io, Profile.ULTRASONIC_ROBUST, 0.5f, backgroundScope, clock)
            val list = mutableListOf<RxFrame>()
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { radio.received.collect { list += it } }
            Node(radio, list)
        }
    }

    @Test
    fun threeFramesReachBAndNoneEchoBackToA() = runTest {
        val (a, b) = room(seed = 1, names = listOf("A", "B"))
        a.radio.start()
        b.radio.start()
        delay(500)
        val frames = (1..3).map { Random(it).nextBytes(10 + 10 * it) }
        for (f in frames) {
            a.radio.transmit(f)
            delay(300)
        }
        delay(1000)
        assertEquals(3, b.received.size, "B received ${b.received}")
        for (i in frames.indices) assertContentEquals(frames[i], b.received[i].bytes, "frame $i")
        assertTrue(a.received.isEmpty(), "A heard its own frames: ${a.received}")
        a.radio.stop()
        b.radio.stop()
    }

    @Test
    fun simultaneousTransmissionsProduceNoWrongFrame() = runTest {
        val (a, b, c) = room(seed = 2, names = listOf("A", "B", "C"), farPairs = setOf(1 to 2))
        listOf(a, b, c).forEach { it.radio.start() }
        delay(500)
        val fa = Random(10).nextBytes(24)
        val fb = Random(11).nextBytes(24)
        val ja = launch { a.radio.transmit(fa) }
        val jb = launch { b.radio.transmit(fb) }
        ja.join()
        jb.join()
        delay(1000)
        assertTrue(a.received.all { it.bytes.contentEquals(fb) }, "A got ${a.received}")
        assertTrue(b.received.all { it.bytes.contentEquals(fa) }, "B got ${b.received}")
        // C hears A 16 dB louder than B: the stronger frame is captured, nothing else comes out. (At equal power
        // a third node may decode a corrupted body; the modem has no body check, the packet CRC-16 rejects it.)
        assertEquals(1, c.received.size, "C got ${c.received}")
        assertContentEquals(fa, c.received[0].bytes)
        // The room still works afterwards.
        val after = Random(12).nextBytes(16)
        b.radio.transmit(after)
        delay(1000)
        assertTrue(c.received.any { it.bytes.contentEquals(after) }, "C missed the frame after the collision")
        assertTrue(a.received.any { it.bytes.contentEquals(after) }, "A missed the frame after the collision")
    }

    @Test
    fun channelIsBusyAtTheListenerAndIdleAtTheTransmitter() = runTest {
        val (a, b) = room(seed = 3, names = listOf("A", "B"))
        a.radio.start()
        b.radio.start()
        delay(2500) // let the energy detector learn the noise floor
        val busyAtB = mutableListOf<Boolean>()
        val busyAtA = mutableListOf<Boolean>()
        val sampler = launch {
            repeat(40) {
                delay(50)
                busyAtB += b.radio.channel.value.busy
                busyAtA += a.radio.channel.value.busy
            }
        }
        a.radio.transmit(Random(4).nextBytes(32))
        sampler.join()
        assertTrue(busyAtB.count { it } >= 20, "B busy samples: $busyAtB")
        assertTrue(busyAtA.none { it }, "A busy samples: $busyAtA")
    }

    @Test
    fun sameSeedGivesTheSameResult() {
        fun scenario(seed: Long): List<Triple<Int, Long, Long>> {
            var out: List<Triple<Int, Long, Long>> = emptyList()
            runTest {
                val (a, b, c) = room(seed, listOf("A", "B", "C"))
                listOf(a, b, c).forEach { it.radio.start() }
                delay(300)
                val ja = launch { a.radio.transmit(Random(seed).nextBytes(16)) }
                delay(1200)
                c.radio.transmit(Random(seed + 1).nextBytes(20))
                ja.join()
                delay(1000)
                out = b.received.map { Triple(it.bytes.contentHashCode(), it.startMs, it.endMs) }
            }
            return out
        }
        val first = scenario(5)
        assertTrue(first.isNotEmpty())
        assertEquals(first, scenario(5))
    }
}
