package dev.sonolink.core.session

import dev.sonolink.core.api.IncomingMessage
import dev.sonolink.core.api.JoinFailure
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.LeaveReason
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoEvent
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.core.packet.FragmentPayload
import dev.sonolink.core.packet.HeartbeatPayload
import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.sim.SimRadio
import dev.sonolink.core.sim.SimulatedFrameMedium
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SessionManagerTest {
    private class Node(val name: String, val radio: SimRadio, val manager: SessionManager) {
        val events = mutableListOf<Pair<Long, SonoEvent>>()
        val received = mutableListOf<IncomingMessage>()
        val session: Session? get() = manager.current.value
    }

    private fun TestScope.room(seed: Long, loss: Double = 0.0): SimulatedFrameMedium =
        SimulatedFrameMedium(Clock { testScheduler.currentTime }, seed, loss)

    private suspend fun TestScope.node(
        medium: SimulatedFrameMedium,
        name: String,
        seed: Long,
        appTag: Int = 0x20,
    ): Node {
        val radio = medium.radio(name)
        val manager = SessionManager(
            radio, SonoLinkConfig(name, appTag), backgroundScope, Clock { testScheduler.currentTime }, Random(seed),
            SonoLogger.NONE,
        )
        val node = Node(name, radio, manager)
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.events.collect { node.events += testScheduler.currentTime to it }
        }
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            manager.current.collect { s -> s?.let { launch { it.incoming.collect { m -> node.received += m } } } }
        }
        radio.start()
        manager.start()
        return node
    }

    private suspend fun Node.discover(timeoutMs: Long = 30_000): SessionInfo =
        withTimeout(timeoutMs) { manager.discovered.first { it.isNotEmpty() }.first() }

    private suspend fun Node.join(info: SessionInfo): Session {
        val result = manager.joinSession(info, null)
        assertIs<JoinResult.Joined>(result, "$name: $result")
        return result.session
    }

    private suspend fun awaitMembers(nodes: List<Node>, count: Int, timeoutMs: Long = 60_000) = withTimeout(timeoutMs) {
        for (n in nodes) {
            val s = n.session ?: error("${n.name} is in no session")
            s.members.first { it.size == count }
        }
    }

    @Test
    fun heartbeatHashMismatchMakesTheAdvertiserResendMembers() = runTest {
        val medium = room(13)
        val nodes = listOf(node(medium, "A", 131), node(medium, "B", 132), node(medium, "C", 133))
        nodes[0].manager.createSession(SessionOptions("Table"))
        nodes[1].join(nodes[1].discover())
        nodes[2].join(nodes[2].discover())
        awaitMembers(nodes, 3)
        val adv = nodes.minBy { it.manager.address.value }
        val victim = (nodes - adv).first()
        var cut = true
        val log = mutableListOf<Triple<Long, String, PacketType>>() // (time, from, type) delivered to anyone
        medium.setDropRule { from, to, bytes ->
            val p = PacketCodec.decode(bytes) ?: return@setDropRule false
            log += Triple(testScheduler.currentTime, from.name, p.type)
            // Only the member lists are lost: the victim keeps hearing the advertiser's other packets.
            cut && from === adv.radio && to === victim.radio && p.type == PacketType.MEMBERS
        }
        val d = node(medium, "D", 134)
        d.join(d.discover())
        awaitMembers(nodes - victim + d, 4)
        // Long enough for the join publication (6 rounds) to end with the victim marked failed: what reaches the
        // victim afterwards is a resend triggered by its heartbeat.
        delay(45_000)
        assertEquals(3, victim.session!!.members.value.size, "the victim must have missed the update")
        cut = false
        val restored = testScheduler.currentTime
        withTimeout(60_000) { victim.session!!.members.first { it.size == 4 } }
        println("SessionManagerTest: member list converged ${testScheduler.currentTime - restored} ms after restore")
        assertTrue(log.any { it.second == victim.name && it.third == PacketType.HEARTBEAT })
        assertEquals(adv.session!!.members.value, victim.session!!.members.value)
        // With equal hashes, heartbeats cause no further MEMBERS from the advertiser.
        delay(20_000) // let a publication still on its way finish
        val quietFrom = testScheduler.currentTime
        delay(60_000)
        val heartbeats = log.count { it.first > quietFrom && it.third == PacketType.HEARTBEAT }
        val resends = log.count { it.first > quietFrom && it.second == adv.name && it.third == PacketType.MEMBERS }
        assertTrue(heartbeats >= 2, "only $heartbeats heartbeats in 60 s")
        assertEquals(0, resends, "MEMBERS resent although every hash matches")
    }

    @Test
    fun ownAddressPacketsAreIgnoredAndAClashOutsideASessionRedrawsTheAddress() = runTest {
        val medium = room(14)
        val a = node(medium, "A", 141)
        val b = node(medium, "B", 142)
        val impostor = medium.radio("X")
        impostor.start()
        val s = a.manager.createSession(SessionOptions("Table"))
        b.join(b.discover())
        awaitMembers(listOf(a, b), 2)
        // A DATA packet that claims B's own address as source, sent to B: dropped, B's address kept.
        val bAddress = b.manager.address
        val payload = FragmentPayload(0, 1, null, byteArrayOf(7)).encode()
        val forged = Packet(PacketType.DATA, PacketFlags.NONE, s.id, bAddress, Address.BROADCAST, 1, payload)
        impostor.transmit(PacketCodec.encode(forged))
        delay(500)
        assertTrue(b.received.none { it.data.contentEquals(byteArrayOf(7)) }, "own-address packet delivered")
        assertEquals(bAddress, b.manager.address, "address must not change inside a session")
        // Outside a session, hearing its own address makes a device pick a new one.
        val c = node(medium, "C", 143)
        val cAddress = c.manager.address
        val clash = Packet(PacketType.HEARTBEAT, PacketFlags.NONE, SessionId(1), cAddress, Address.BROADCAST, 1,
            HeartbeatPayload(0, 0).encode())
        impostor.transmit(PacketCodec.encode(clash))
        delay(500)
        assertTrue(c.manager.address != cAddress, "address not redrawn after a clash")
        assertTrue(c.manager.address.isUnicast)
    }

    @Test
    fun beaconsComeEveryTenSecondsPlusOrMinusTwo() = runTest {
        val medium = room(15)
        val a = node(medium, "A", 151)
        node(medium, "B", 152)
        val times = mutableListOf<Long>()
        medium.setDropRule { from, _, bytes ->
            val beacon = from === a.radio && PacketCodec.decode(bytes)?.type == PacketType.BEACON
            if (beacon) times += testScheduler.currentTime
            false
        }
        val s = a.manager.createSession(SessionOptions("Table"))
        delay(120_000)
        assertTrue(times.size >= 10, "beacons: $times")
        val first = times.first()
        assertTrue(first in 500..3_000, "first beacon at $first ms")
        val gaps = times.zipWithNext { x, y -> y - x }
        println("SessionManagerTest: beacon gaps $gaps")
        // 10 s ± 2 s drawn at a 250 ms tick, plus a MAC delay of at most one DIFS and a few slots.
        assertTrue(gaps.all { it in 7_500..12_800 }, "beacon gaps $gaps")
        s.setOpen(false)
        val closedAt = testScheduler.currentTime
        delay(30_000)
        assertTrue(times.none { it > closedAt + 3_000 }, "beacon after close: $times")
    }

    @Test
    fun discoveryWithinFifteenSeconds() = runTest {
        val medium = room(1)
        val a = node(medium, "A", 11)
        val b = node(medium, "B", 12)
        val s = a.manager.createSession(SessionOptions("Table"))
        val start = testScheduler.currentTime
        val info = b.discover(15_000)
        println("SessionManagerTest: discovered after ${testScheduler.currentTime - start} ms")
        assertEquals(s.id, info.id)
        assertEquals("Table", info.name)
        assertEquals(1, info.members)
        assertEquals(8, info.capacity)
        assertTrue(info.open)
        assertEquals(a.manager.address, info.advertiser)
        assertTrue(a.manager.discovered.value.isEmpty(), "own session must not be listed")
    }

    @Test
    fun twoDevicesJoinOneAfterTheOtherAndMemberListsAgree() = runTest {
        val medium = room(2, loss = 0.05)
        val a = node(medium, "A", 21)
        val b = node(medium, "B", 22)
        val c = node(medium, "C", 23)
        a.manager.createSession(SessionOptions("Table"))
        val start = testScheduler.currentTime
        b.join(b.discover())
        println("SessionManagerTest: B joined after ${testScheduler.currentTime - start} ms")
        c.join(c.discover())
        println("SessionManagerTest: C joined after ${testScheduler.currentTime - start} ms")
        awaitMembers(listOf(a, b, c), 3)
        val lists = listOf(a, b, c).map { n -> n.session!!.members.value }
        assertEquals(lists[0], lists[1])
        assertEquals(lists[0], lists[2])
        assertEquals(listOf("A", "B", "C"), lists[0].map { it.name }, "join order")
        assertTrue(a.events.any { (_, e) -> e is SonoEvent.MemberJoined && e.member.name == "C" })
        assertTrue(b.events.any { (_, e) -> e is SonoEvent.MemberJoined && e.member.name == "C" })
        assertEquals(3, a.session!!.info.value.members)
    }

    @Test
    fun capacityReachedGivesFull() = runTest {
        val medium = room(3)
        val a = node(medium, "A", 31)
        val b = node(medium, "B", 32)
        val c = node(medium, "C", 33)
        a.manager.createSession(SessionOptions("Duo", capacity = 2))
        val info = b.discover()
        b.join(info)
        assertEquals(JoinResult.Failed(JoinFailure.FULL), c.manager.joinSession(c.discover(), null))
        assertEquals(null, c.session)
    }

    @Test
    fun closedSessionGivesClosed() = runTest {
        val medium = room(4)
        val a = node(medium, "A", 41)
        val c = node(medium, "C", 43)
        val s = a.manager.createSession(SessionOptions("Table"))
        val info = c.discover()
        s.setOpen(false)
        assertEquals(JoinResult.Failed(JoinFailure.CLOSED), c.manager.joinSession(info, null))
        // Closing stops the beacons: the session disappears from discovery.
        delay(40_000)
        assertTrue(c.manager.discovered.value.isEmpty(), "closed session still discovered")
        s.setOpen(true)
        assertEquals(s.id, c.discover(15_000).id)
    }

    @Test
    fun noAnswerGivesTimeout() = runTest {
        val medium = room(5)
        val b = node(medium, "B", 52)
        val ghost = SessionInfo(SessionId(0x4242), "Ghost", 0x20, 1, 8, 0, true, false, null, Address(0x0042))
        val start = testScheduler.currentTime
        assertEquals(JoinResult.Failed(JoinFailure.TIMEOUT), b.manager.joinSession(ghost, null))
        val took = testScheduler.currentTime - start
        assertTrue(took in 16_000..22_000, "timeout after $took ms")
        assertEquals(null, b.session)
    }

    @Test
    fun silentMemberIsRemovedAfterSixtySeconds() = runTest {
        val medium = room(6)
        val a = node(medium, "A", 61)
        val b = node(medium, "B", 62)
        a.manager.createSession(SessionOptions("Table"))
        b.join(b.discover())
        awaitMembers(listOf(a, b), 2)
        delay(30_000) // heartbeats keep B in
        assertEquals(2, a.session!!.members.value.size)
        medium.setAudible(b.radio, a.radio, false, bothWays = false)
        val cut = testScheduler.currentTime
        withTimeout(120_000) { a.session!!.members.first { it.size == 1 } }
        val after = testScheduler.currentTime - cut
        delay(100) // let the event collector run
        assertTrue(after in 35_000..61_000, "removed $after ms after the cut (last heard before the cut)")
        val left = a.events.map { it.second }.filterIsInstance<SonoEvent.MemberLeft>().single()
        assertEquals(LeaveReason.TIMEOUT, left.reason)
        assertEquals("B", left.member.name)
    }

    @Test
    fun leaveRemovesAtOnce() = runTest {
        val medium = room(7)
        val a = node(medium, "A", 71)
        val b = node(medium, "B", 72)
        val c = node(medium, "C", 73)
        a.manager.createSession(SessionOptions("Table"))
        b.join(b.discover())
        c.join(c.discover())
        awaitMembers(listOf(a, b, c), 3)
        val start = testScheduler.currentTime
        c.session!!.leave()
        assertEquals(null, c.session)
        withTimeout(5_000) {
            a.session!!.members.first { it.size == 2 }
            b.session!!.members.first { it.size == 2 }
        }
        println("SessionManagerTest: leave seen after ${testScheduler.currentTime - start} ms")
        delay(100) // let the event collector run
        val left = a.events.map { it.second }.filterIsInstance<SonoEvent.MemberLeft>().single()
        assertEquals(LeaveReason.LEFT, left.reason)
    }

    @Test
    fun advertiserLeavesAndTheNextOneKeepsBeaconing() = runTest {
        val medium = room(8)
        val nodes = listOf(node(medium, "A", 81), node(medium, "B", 82), node(medium, "C", 83))
        nodes[0].manager.createSession(SessionOptions("Table"))
        nodes[1].join(nodes[1].discover())
        nodes[2].join(nodes[2].discover())
        awaitMembers(nodes, 3)
        val advertiser = nodes.minBy { it.manager.address.value }
        val rest = nodes - advertiser
        val id = advertiser.session!!.id
        advertiser.session!!.leave()
        awaitMembers(rest, 2, 10_000)
        val next = rest.minBy { it.manager.address.value }
        assertEquals(next.manager.address, rest[0].session!!.info.value.advertiser)
        val d = node(medium, "D", 84)
        val info = d.discover(15_000)
        assertEquals(id, info.id)
        assertEquals(next.manager.address, info.advertiser)
        d.join(info)
        awaitMembers(rest + d, 3)
    }

    @Test
    fun twoSessionsInTheSameRoomDoNotMix() = runTest {
        val medium = room(9)
        val a = node(medium, "A", 91)
        val b = node(medium, "B", 92)
        val c = node(medium, "C", 93)
        val d = node(medium, "D", 94)
        val s1 = a.manager.createSession(SessionOptions("One"))
        b.join(b.discover())
        val s2 = c.manager.createSession(SessionOptions("Two"))
        val info2 = withTimeout(30_000) { d.manager.discovered.first { l -> l.any { it.id == s2.id } } }
            .first { it.id == s2.id }
        d.join(info2)
        awaitMembers(listOf(a, b), 2)
        awaitMembers(listOf(c, d), 2)
        assertTrue(s1.broadcast(byteArrayOf(1)).success)
        assertTrue(s2.broadcast(byteArrayOf(2)).success)
        delay(2000)
        assertEquals(listOf(1), b.received.map { it.data[0].toInt() })
        assertEquals(listOf(2), d.received.map { it.data[0].toInt() })
        assertTrue(a.received.isEmpty() && c.received.isEmpty())
        assertEquals(setOf("A", "B"), a.session!!.members.value.map { it.name }.toSet())
        assertEquals(setOf("C", "D"), d.session!!.members.value.map { it.name }.toSet())
    }

    @Test
    fun differentAppTagIsNotDiscovered() = runTest {
        val medium = room(10)
        val a = node(medium, "A", 101, appTag = 0x20)
        val e = node(medium, "E", 105, appTag = 0x10)
        val f = node(medium, "F", 106, appTag = 0x20)
        a.manager.createSession(SessionOptions("Check"))
        f.discover(15_000)
        delay(30_000)
        assertTrue(e.manager.discovered.value.isEmpty(), "other app's session discovered")
    }

    @Test
    fun discoveredSessionExpiresAfterThirtyFiveSeconds() = runTest {
        val medium = room(11)
        val a = node(medium, "A", 111)
        val b = node(medium, "B", 112)
        a.manager.createSession(SessionOptions("Table"))
        b.discover()
        medium.setAudible(a.radio, b.radio, false)
        val cut = testScheduler.currentTime
        withTimeout(60_000) { b.manager.discovered.first { it.isEmpty() } }
        val after = testScheduler.currentTime - cut
        assertTrue(after in 20_000..36_000, "expired $after ms after the cut")
    }

    @Test
    fun directMessageReachesOnlyItsRecipient() = runTest {
        val medium = room(12)
        val a = node(medium, "A", 121)
        val b = node(medium, "B", 122)
        val c = node(medium, "C", 123)
        a.manager.createSession(SessionOptions("Table"))
        b.join(b.discover())
        c.join(c.discover())
        awaitMembers(listOf(a, b, c), 3)
        val report = c.session!!.send(b.manager.address, byteArrayOf(9, 9))
        assertTrue(report.success)
        delay(1000)
        assertEquals(1, b.received.size)
        assertEquals("C", b.received[0].from.name)
        assertTrue(!b.received[0].broadcast)
        assertTrue(a.received.isEmpty())
    }
}
