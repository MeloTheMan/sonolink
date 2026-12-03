package dev.sonolink.core.api

import dev.sonolink.core.phy.Profile
import dev.sonolink.core.radio.ModemRadio
import dev.sonolink.core.sim.SimulatedAudioMedium
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** The whole stack on real waveforms: SonoLink → … → ModemRadio → SimulatedAudioMedium (S-R14.1). */
class SonoLinkE2eTest {
    @Test
    fun threeNodesJoinBroadcastAndSendOnRealWaveforms() = runTest(timeout = 60.seconds) {
        val wallStart = System.nanoTime()
        val clock = Clock { testScheduler.currentTime }
        val medium = SimulatedAudioMedium(clock, noiseRms = 0.003, seed = 16)
        val ios = listOf("A", "B", "C").map { medium.node(it) }
        medium.link(ios[0], ios[1], gain = 0.3, delayMs = 2.0)
        medium.link(ios[0], ios[2], gain = 0.15, delayMs = 4.0)
        medium.link(ios[1], ios[2], gain = 0.08, delayMs = 6.0)
        val links = ios.mapIndexed { i, io ->
            val radio = ModemRadio(io, Profile.ULTRASONIC_ROBUST, 0.5f, backgroundScope, clock)
            SonoLink(radio, SonoLinkConfig(io.name, appTag = 0x20), backgroundScope, clock, Random(160L + i))
        }
        val (a, b, c) = links
        val received = links.map { mutableListOf<IncomingMessage>() }
        links.forEachIndexed { i, link ->
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                link.currentSession.collect { s -> s?.let { launch { it.incoming.collect { m -> received[i] += m } } } }
            }
            link.start()
        }
        val host = a.createSession(SessionOptions("E2E"))
        for (joiner in listOf(b, c)) {
            val info = withTimeout(30_000) { joiner.discoveredSessions.first { it.isNotEmpty() }.first() }
            assertEquals(host.id, info.id)
            val result = joiner.joinSession(info)
            assertIs<JoinResult.Joined>(result, "${joiner.config.deviceName}: $result")
            println("SonoLinkE2eTest: ${joiner.config.deviceName} joined at ${testScheduler.currentTime} ms")
        }
        withTimeout(60_000) {
            links.forEach { l -> l.currentSession.value!!.members.first { it.size == 3 } }
        }

        val message = Random(40).nextBytes(40)
        val report = host.broadcast(message)
        println("SonoLinkE2eTest: broadcast report $report at ${testScheduler.currentTime} ms")
        assertTrue(report.success, "broadcast: $report")
        val direct = "from C to B".encodeToByteArray()
        val sc = c.currentSession.value!!
        val unicast = sc.send(b.address, direct)
        assertTrue(unicast.success, "unicast: $unicast")
        delay(500)

        for (i in 1..2) {
            val got = received[i].filter { it.broadcast && it.from.address == a.address }
            assertEquals(1, got.size, "node $i broadcast copies")
            assertContentEquals(message, got[0].data)
        }
        val atB = received[1].single { !it.broadcast }
        assertContentEquals(direct, atB.data)
        assertEquals(Member(c.address, "C"), atB.from)
        assertTrue(received[0].none { !it.broadcast }, "A got the direct message")
        val wallMs = (System.nanoTime() - wallStart) / 1_000_000
        println("SonoLinkE2eTest: done at ${testScheduler.currentTime} ms virtual, $wallMs ms wall")
        links.forEach { it.stop() }
    }
}
