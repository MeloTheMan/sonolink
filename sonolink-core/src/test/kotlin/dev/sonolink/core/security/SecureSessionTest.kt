package dev.sonolink.core.security

import dev.sonolink.core.api.IncomingMessage
import dev.sonolink.core.api.JoinFailure
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.packet.FragmentPayload
import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SecureSessionTest {
    private val appTag = 0x20
    private val secret = "the treasure is under the old oak".encodeToByteArray()

    private class Sniffed(val type: PacketType, val sealed: Boolean, val sessionId: Int, val bytes: ByteArray)

    private fun TestScope.room(seed: Long): Pair<SimulatedRoom, MutableList<Sniffed>> {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = seed)
        val heard = mutableListOf<Sniffed>()
        room.medium.setDropRule { _, _, frame ->
            PacketCodec.decode(frame)?.let { heard += Sniffed(it.type, it.flags.sealed, it.sessionId.value, frame) }
            false
        }
        return room to heard
    }

    private fun TestScope.inbox(link: SonoLink): MutableList<IncomingMessage> {
        val got = mutableListOf<IncomingMessage>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            link.currentSession.collect { s -> s?.let { launch { it.incoming.collect { m -> got += m } } } }
        }
        return got
    }

    private suspend fun SonoLink.discover(): SessionInfo =
        withTimeout(30_000) { discoveredSessions.first { it.isNotEmpty() }.first() }

    private fun ByteArray.containsBytes(needle: ByteArray): Boolean =
        (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }

    @Test
    fun rightCodeJoinsAndReceivesWrongCodeFailsAndReceivesNothing() = runTest {
        val (room, heard) = room(seed = 31)
        val a = room.device("Ana", appTag)
        val b = room.device("Bruno", appTag)
        val c = room.device("Chloe", appTag)
        val inB = inbox(b)
        val inC = inbox(c)
        listOf(a, b, c).forEach { it.start() }
        val host = a.createSession(SessionOptions("Pirates", capacity = 4, passphrase = "tide"))
        assertTrue(host.info.value.protected)

        val info = b.discover()
        assertTrue(info.protected)
        assertEquals(PassphraseCipher("tide", appTag).keyTag, info.keyTag)
        assertEquals(JoinResult.Failed(JoinFailure.WRONG_PASSPHRASE), c.joinSession(c.discover(), null))
        assertEquals(JoinResult.Failed(JoinFailure.WRONG_PASSPHRASE), c.joinSession(c.discover(), "storm"))
        val joined = b.joinSession(info, "tide")
        assertIs<JoinResult.Joined>(joined, "$joined")
        withTimeout(30_000) { host.members.first { it.size == 2 } }
        assertEquals(listOf("Ana", "Bruno"), joined.session.members.value.map { it.name })

        // A wrong code whose key tag would match (forged here) gets no answer: its sealed join is dropped.
        val wrong = PassphraseCipher("storm", appTag)
        val forged = c.discover().copy(keyTag = wrong.keyTag)
        assertEquals(JoinResult.Failed(JoinFailure.TIMEOUT), c.joinSession(forged, "storm"))
        assertEquals(2, host.members.value.size)

        val report = host.broadcast(secret)
        assertTrue(report.success, "$report")
        delay(2_000)
        assertContentEquals(secret, inB.single().data)
        assertEquals("Ana", inB.single().from.name)
        assertTrue(inC.isEmpty(), "C received ${inC.size} message(s)")
        assertTrue(heard.any { it.type == PacketType.DATA })
    }

    @Test
    fun forgedAndTamperedPacketsAreDropped() = runTest {
        val (room, heard) = room(seed = 33)
        val a = room.device("Ana", appTag)
        val b = room.device("Bruno", appTag)
        val inB = inbox(b)
        listOf(a, b).forEach { it.start() }
        val host = a.createSession(SessionOptions("Pirates", passphrase = "tide"))
        assertIs<JoinResult.Joined>(b.joinSession(b.discover(), "tide"))
        withTimeout(30_000) { host.members.first { it.size == 2 } }
        host.broadcastUnreliable(secret.copyOf(20))
        delay(3_000)
        assertEquals(1, inB.size, "the genuine datagram")
        val genuine = heard.last { it.type == PacketType.DATA && it.sessionId == host.id.value }
        val packet = PacketCodec.decode(genuine.bytes) ?: error("sniffed frame does not decode")

        val attacker = room.medium.radio("Mallory")
        attacker.start()
        // A copy with one ciphertext byte flipped (CRC recomputed), and a clear DATA claiming to come from Ana.
        val tampered = packet.payload.copyOf().also { it[6] = (it[6].toInt() xor 0x20).toByte() }
        val frames = listOf(
            Packet(packet.type, packet.flags, packet.sessionId, packet.source, packet.dest,
                (packet.sequence + 1) and 0xFFFF, tampered),
            Packet(PacketType.DATA, PacketFlags.NONE, packet.sessionId, a.address, Address.BROADCAST,
                (packet.sequence + 2) and 0xFFFF, FragmentPayload(0, 1, null, "forged".encodeToByteArray()).encode()),
        )
        for (f in frames) {
            attacker.transmit(PacketCodec.encode(f))
            delay(1_000)
        }
        delay(3_000)
        assertEquals(1, inB.size, "B accepted a forged or tampered packet: ${inB.map { it.data.decodeToString() }}")
        assertEquals(2, host.members.value.size)
    }

    @Test
    fun othersInTheRoomSeeNothingInClear() = runTest {
        val (room, heard) = room(seed = 32)
        val a = room.device("Ana", appTag)
        val b = room.device("Bruno", appTag)
        val d = room.device("Dora", appTag)
        val e = room.device("Emil", appTag)
        val inD = inbox(d)
        listOf(a, b, d, e).forEach { it.start() }
        val host = a.createSession(SessionOptions("Pirates", passphrase = "tide"))
        val sb = (b.joinSession(b.discover(), "tide") as JoinResult.Joined).session
        // D and E share an unprotected session in the same room.
        val plain = d.createSession(SessionOptions("Open table"))
        val other = withTimeout(30_000) { e.discoveredSessions.first { l -> l.any { !it.protected } } }
            .first { !it.protected }
        assertIs<JoinResult.Joined>(e.joinSession(other))
        withTimeout(30_000) { host.members.first { it.size == 2 } }
        assertTrue(host.broadcast(secret).success)
        assertTrue(sb.send(a.address, secret).success)
        delay(25_000) // heartbeats of both sessions
        assertTrue(inD.isEmpty(), "D received ${inD.size} message(s)")
        assertEquals(2, plain.members.value.size)

        val ours = heard.filter { it.sessionId == host.id.value }
        assertTrue(ours.any { it.type == PacketType.HEARTBEAT }, "no heartbeat heard")
        for (f in ours) {
            assertTrue(!f.bytes.containsBytes(secret), "secret in clear in a ${f.type} frame")
            assertTrue(!f.bytes.containsBytes("Bruno".encodeToByteArray()), "member name in clear in ${f.type}")
            if (f.type in Sealing.SEALED_TYPES) assertTrue(f.sealed, "${f.type} not sealed")
        }
        assertTrue(heard.filter { it.sessionId == plain.id.value }.none { it.sealed }, "open session sealed")
    }
}
