package dev.sonolink.core.api

import dev.sonolink.core.radio.ChannelState
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SonoLinkApiTest {
    private class Device(val link: SonoLink) {
        val events = mutableListOf<SonoEvent>()
        val received = mutableListOf<IncomingMessage>()
    }

    private suspend fun TestScope.devices(room: SimulatedRoom, vararg names: String): List<Device> = names.map { name ->
        val d = Device(room.device(name, appTag = 0x20))
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { d.link.events.collect { d.events += it } }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            d.link.currentSession.collect { s -> s?.let { launch { it.incoming.collect { m -> d.received += m } } } }
        }
        d.link.start()
        d
    }

    private suspend fun SonoLink.joinFirst(): Session {
        val info = withTimeout(30_000) { discoveredSessions.first { it.isNotEmpty() }.first() }
        val result = joinSession(info)
        assertIs<JoinResult.Joined>(result, "$result")
        return result.session
    }

    @Test
    fun threeDevicesCreateJoinBroadcastSendAndLeave() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 3, loss = 0.05)
        val (a, b, c) = devices(room, "Ana", "Bruno", "Chloé")
        assertEquals(LinkState.RUNNING, a.link.state.value)
        val host = a.link.createSession(SessionOptions("Table", capacity = 4))
        assertEquals(host, a.link.currentSession.value)
        val sb = b.link.joinFirst()
        val sc = c.link.joinFirst()
        assertEquals(host.id, sb.id)
        withTimeout(60_000) { listOf(host, sb, sc).forEach { s -> s.members.first { it.size == 3 } } }
        assertEquals(listOf("Ana", "Bruno", "Chloé"), sc.members.value.map { it.name })
        assertEquals(c.link.address, sc.self.address)

        val hello = "hello table".encodeToByteArray()
        val report = host.broadcast(hello)
        assertEquals(setOf(b.link.address, c.link.address), report.delivered)
        assertTrue(report.success)
        val direct = Random(1).nextBytes(300)
        val progress = mutableListOf<Float>()
        assertTrue(sc.send(b.link.address, direct) { progress += it }.success)
        assertEquals(1f, progress.last())
        sb.broadcastUnreliable(byteArrayOf(42))
        delay(3000)

        assertContentEquals(hello, b.received.first { it.broadcast }.data)
        assertContentEquals(hello, c.received.first { it.broadcast }.data)
        val got = b.received.single { !it.broadcast }
        assertContentEquals(direct, got.data)
        assertEquals(Member(c.link.address, "Chloé"), got.from)
        assertTrue(a.received.none { !it.broadcast }, "direct message leaked to A")
        assertTrue(listOf(a, c).all { d -> d.received.any { it.data.contentEquals(byteArrayOf(42)) } })

        sc.leave()
        assertNull(c.link.currentSession.value)
        withTimeout(10_000) { host.members.first { it.size == 2 } }
        delay(100)
        assertTrue(a.events.any { it is SonoEvent.MemberJoined && it.member.name == "Bruno" })
        assertTrue(a.events.contains(SonoEvent.MemberLeft(Member(c.link.address, "Chloé"), LeaveReason.LEFT)))
        assertTrue(b.events.any { it is SonoEvent.MemberJoined && it.member.name == "Chloé" })
        listOf(a, b, c).forEach { it.link.stop() }
        assertEquals(LinkState.STOPPED, a.link.state.value)
    }

    @Test
    fun pauseStopsReceptionAndResumeRestoresIt() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 4)
        val (a, b) = devices(room, "Ana", "Bruno")
        val host = a.link.createSession(SessionOptions("Table"))
        val sb = b.link.joinFirst()
        withTimeout(30_000) { host.members.first { it.size == 2 } }
        b.link.pause()
        assertEquals(LinkState.PAUSED, b.link.state.value)
        val lost = host.broadcast(byteArrayOf(1))
        assertEquals(setOf(b.link.address), lost.failed)
        assertTrue(b.received.isEmpty(), "received while paused")
        assertEquals(sb, b.link.currentSession.value, "pause keeps the session")
        b.link.resume()
        assertEquals(LinkState.RUNNING, b.link.state.value)
        assertTrue(host.broadcast(byteArrayOf(2)).success)
        delay(100)
        assertEquals(listOf(2), b.received.map { it.data[0].toInt() })
        assertEquals(2, host.members.value.size, "a paused member is not removed before its timeout")
    }

    @Test
    fun aMuteMemberIsRemovedAndLearnsItFromTheNextMemberList() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 5)
        val (a, b, c) = devices(room, "Ana", "Bruno", "Chloé")
        val host = a.link.createSession(SessionOptions("Table"))
        val sb = b.link.joinFirst()
        c.link.joinFirst()
        withTimeout(60_000) { host.members.first { it.size == 3 } }
        // B still hears everybody, but nobody hears B any more.
        for (other in listOf(a, c)) {
            room.medium.setAudible(room.radioOf(b.link), room.radioOf(other.link), false, bothWays = false)
        }
        withTimeout(120_000) { b.link.currentSession.first { it == null } }
        delay(100)
        assertTrue(b.events.contains(SonoEvent.SessionLost(sb.id, LostReason.REMOVED)), "B events: ${b.events}")
        assertEquals(2, host.members.value.size)
        assertTrue(a.events.contains(SonoEvent.MemberLeft(Member(b.link.address, "Bruno"), LeaveReason.TIMEOUT)))
    }

    @Test
    fun estimateIsAvailableWithoutASession() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime })
        val link = room.device("Ana", 0x20)
        assertEquals(0, link.estimateSendMs(100, 0))
        val small = link.estimateSendMs(30, 1)
        val large = link.estimateSendMs(2000, 3)
        assertTrue(small in 1_000..10_000, "estimate $small")
        assertTrue(large > 10 * small, "estimate $large")
    }

    @Test
    fun misuseIsReportedAsProgrammerError() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime })
        val link = room.device("Ana", 0x20)
        assertFailsWith<IllegalStateException> { link.createSession(SessionOptions("x")) }
        link.start()
        link.createSession(SessionOptions("x"))
        assertFailsWith<IllegalStateException> { link.createSession(SessionOptions("y")) }
        assertFailsWith<IllegalArgumentException> { SessionOptions("z", capacity = 9) }
        assertFailsWith<IllegalArgumentException> { SonoLinkConfig("Ana", appTag = 256) }
    }

    @Test
    fun audioFailureOnStartIsALinkErrorAndMissingPermissionThrows() = runTest {
        class FailingRadio(private val error: Exception) : Radio {
            override val profile = Profile.ULTRASONIC_ROBUST
            override val received = emptyFlow<RxFrame>()
            override val channel = MutableStateFlow(ChannelState.IDLE)
            override fun airtimeMs(length: Int) = 1000L
            override suspend fun transmit(frame: ByteArray) = Unit
            override suspend fun start() = throw error
            override suspend fun stop() = Unit
        }
        val clock = Clock { testScheduler.currentTime }
        val broken = SonoLink(FailingRadio(IllegalStateException("mic busy")), SonoLinkConfig("A", 0x20),
            backgroundScope, clock, Random(1))
        val events = mutableListOf<SonoEvent>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { broken.events.collect { events += it } }
        broken.start()
        delay(1)
        assertEquals(LinkState.STOPPED, broken.state.value)
        assertEquals(listOf<SonoEvent>(SonoEvent.LinkError("mic busy")), events)
        val denied = SonoLink(FailingRadio(SecurityException("RECORD_AUDIO permission required")),
            SonoLinkConfig("A", 0x20), backgroundScope, clock, Random(1))
        assertFailsWith<SecurityException> { denied.start() }
    }
}
