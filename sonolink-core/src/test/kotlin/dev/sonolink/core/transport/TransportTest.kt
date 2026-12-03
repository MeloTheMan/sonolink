package dev.sonolink.core.transport

import dev.sonolink.core.api.DeliveryReport
import dev.sonolink.core.api.Timing
import dev.sonolink.core.mac.ChannelAccess
import dev.sonolink.core.packet.FragmentPayload
import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.phy.FrameFormat
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.sim.SimRadio
import dev.sonolink.core.sim.SimulatedFrameMedium
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TransportTest {
    private val session = SessionId(0x5A5A)
    private val timing = Timing()

    private class Node(val address: Address, val radio: SimRadio, val transport: Transport) {
        val messages = mutableListOf<InboundMessage>()
    }

    private class Room(val medium: SimulatedFrameMedium, val nodes: List<Node>)

    private fun TestScope.room(count: Int, seed: Long, loss: Double = 0.0): Room {
        val clock = Clock { testScheduler.currentTime }
        val medium = SimulatedFrameMedium(clock, seed, loss)
        val nodes = List(count) { i ->
            val radio = medium.radio("N$i")
            val address = Address(0x0100 + i)
            val random = Random(seed * 31 + i)
            val mac = ChannelAccess(radio, clock, random, timing, backgroundScope)
            lateinit var node: Node
            val transport = Transport(
                radio, mac, clock, random, timing, backgroundScope, SonoLogger.NONE,
                localAddress = { address },
                accepts = { it == session },
                onMessage = { node.messages += it },
            )
            node = Node(address, radio, transport)
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                radio.received.collect { frame ->
                    val packet = PacketCodec.decode(frame.bytes) ?: return@collect
                    if (packet.source != address) transport.onPacket(packet, frame)
                }
            }
            node
        }
        return Room(medium, nodes)
    }

    private suspend fun Room.startAll() = nodes.forEach { it.radio.start() }

    private suspend fun Node.broadcast(to: List<Node>, data: ByteArray, onProgress: ((Float) -> Unit)? = null) =
        transport.send(PacketType.DATA, session, Address.BROADCAST, to.map { it.address }, data, onProgress)

    private fun assertReceivedOnce(node: Node, from: Node, data: ByteArray, context: String) {
        val got = node.messages.filter { it.source == from.address && it.data.contentEquals(data) }
        assertEquals(1, got.size, "$context: ${node.address} got ${got.size} copies")
    }

    @Test
    fun unicastTenBytesAtNoLoss() = runTest {
        val r = room(2, seed = 1)
        r.startAll()
        val (a, b) = r.nodes
        val data = Random(1).nextBytes(10)
        val start = testScheduler.currentTime
        val report = a.transport.send(PacketType.DATA, session, b.address, listOf(b.address), data)
        println("TransportTest: unicast 10 B took ${testScheduler.currentTime - start} ms")
        assertEquals(DeliveryReport(setOf(b.address), emptySet()), report)
        assertEquals(1, b.messages.size)
        assertContentEquals(data, b.messages[0].data)
        assertEquals(false, b.messages[0].broadcast)
        assertEquals(PacketType.DATA, b.messages[0].type)
    }

    @Test
    fun broadcastToThreeAtTenPercentLoss() {
        for (seed in 1L..5L) {
            runTest {
                val r = room(4, seed, loss = 0.1)
                r.startAll()
                val (a, b, c, d) = r.nodes
                val data = Random(seed).nextBytes(32)
                val report = a.broadcast(listOf(b, c, d), data)
                assertTrue(report.success, "seed $seed: $report")
                for (n in listOf(b, c, d)) {
                    assertReceivedOnce(n, a, data, "seed $seed")
                    assertTrue(n.messages[0].broadcast)
                }
            }
        }
    }

    @Test
    fun twoThousandBytesToThreeRecipientsAtTenPercentLoss() = runTest {
        val r = room(4, seed = 2, loss = 0.1)
        r.startAll()
        val (a, b, c, d) = r.nodes
        val data = Random(2).nextBytes(2000)
        val start = testScheduler.currentTime
        val report = a.broadcast(listOf(b, c, d), data)
        val took = testScheduler.currentTime - start
        println("TransportTest: 2000 B to 3 at 10 % loss took $took ms (estimate ${a.transport.estimateMs(2000, 3)})")
        assertEquals(setOf(b.address, c.address, d.address), report.delivered, "seed 2")
        for (n in listOf(b, c, d)) assertReceivedOnce(n, a, data, "seed 2")
    }

    @Test
    fun unreachableRecipientIsReportedFailedWhileOthersSucceed() = runTest {
        val r = room(4, seed = 3)
        r.startAll()
        val (a, b, c, d) = r.nodes
        for (n in listOf(a, b, c)) r.medium.setAudible(n.radio, d.radio, false)
        val data = Random(3).nextBytes(100)
        val report = a.broadcast(listOf(b, c, d), data)
        assertEquals(DeliveryReport(setOf(b.address, c.address), setOf(d.address)), report)
        assertReceivedOnce(b, a, data, "seed 3")
        assertReceivedOnce(c, a, data, "seed 3")
        assertTrue(d.messages.isEmpty())
    }

    @Test
    fun duplicateIsReAcknowledgedButNotDeliveredTwice() = runTest {
        val r = room(2, seed = 4)
        r.startAll()
        val (a, b) = r.nodes
        r.medium.setLoss(b.radio, a.radio, 1.0, bothWays = false) // every ACK from B is lost
        val data = Random(4).nextBytes(20)
        val report = a.transport.send(PacketType.DATA, session, b.address, listOf(b.address), data)
        assertEquals(setOf(b.address), report.failed)
        assertReceivedOnce(b, a, data, "seed 4")
        val acksFromB = r.medium.trace.count { it.from == "N1" && it.length == Transport.ACK_PACKET_SIZE }
        assertEquals(timing.maxRounds, acksFromB, "B must acknowledge every copy")
    }

    @Test
    fun cancelStopsTransmissionWithinOneFrame() = runTest {
        val r = room(2, seed = 5)
        r.startAll()
        val (a, b) = r.nodes
        val job = launch { a.transport.send(PacketType.DATA, session, b.address, listOf(b.address), ByteArray(2000)) }
        delay(8000)
        job.cancel()
        val cancelAt = testScheduler.currentTime
        delay(60_000)
        val late = r.medium.trace.filter { it.from == "N0" && it.endMs > cancelAt }
        assertTrue(late.isEmpty(), "frames after cancel: $late")
        assertTrue(b.messages.isEmpty())
    }

    @Test
    fun progressIsMonotonicAndEndsAtOne() = runTest {
        val r = room(3, seed = 6, loss = 0.1)
        r.startAll()
        val (a, b, c) = r.nodes
        val progress = mutableListOf<Float>()
        val report = a.broadcast(listOf(b, c), ByteArray(600) { it.toByte() }) { progress += it }
        assertTrue(report.success, "seed 6: $report")
        assertTrue(progress.size >= 2, "progress: $progress")
        assertTrue(progress.zipWithNext().all { (x, y) -> y > x }, "not monotonic: $progress")
        assertEquals(1f, progress.last())
    }

    @Test
    fun threeNodesBroadcastingAtTheSameInstantAllDeliver() {
        for (seed in 1L..3L) {
            runTest {
                val r = room(3, seed)
                r.startAll()
                val data = r.nodes.map { Random(seed * 7 + it.address.value).nextBytes(40) }
                val reports = r.nodes.mapIndexed { i, n ->
                    async { n.broadcast(r.nodes - n, data[i]) }
                }.map { it.await() }
                assertTrue(reports.all { it.success }, "seed $seed: $reports")
                for ((i, sender) in r.nodes.withIndex()) {
                    for (rx in r.nodes - sender) assertReceivedOnce(rx, sender, data[i], "seed $seed")
                }
                println("TransportTest: 3 simultaneous broadcasts (seed $seed) done at ${testScheduler.currentTime} ms")
            }
        }
    }

    @Test
    fun estimateWithinFortyPercentOfMeasuredAtNoLoss() = runTest {
        val r = room(4, seed = 7)
        r.startAll()
        val (a, b, c, d) = r.nodes
        val cases = listOf(10 to listOf(b), 32 to listOf(b, c, d), 500 to listOf(b, c), 2000 to listOf(b, c, d))
        for ((bytes, to) in cases) {
            val start = testScheduler.currentTime
            assertTrue(a.broadcast(to, ByteArray(bytes)).success)
            val measured = testScheduler.currentTime - start
            val estimate = a.transport.estimateMs(bytes, to.size)
            println("TransportTest: $bytes B to ${to.size}: measured $measured ms, estimate $estimate ms")
            assertTrue(abs(estimate - measured) <= 0.4 * measured, "$bytes B to ${to.size}: $estimate vs $measured")
            delay(5000)
        }
    }

    @Test
    fun laterRoundsResendOnlyWhatKnownRecipientsMiss() = runTest {
        val r = room(3, seed = 11)
        r.startAll()
        val (a, b, c) = r.nodes
        val sentToC = mutableListOf<Int>()
        var droppedOnce = false
        r.medium.setDropRule { from, to, bytes ->
            val p = PacketCodec.decode(bytes) ?: return@setDropRule false
            if (from !== a.radio || p.type != PacketType.DATA) return@setDropRule false
            val index = FragmentPayload.decode(p.payload, p.flags.ackRequest)?.fragIndex ?: return@setDropRule false
            if (to === c.radio) sentToC += index
            if (to === b.radio && index == 1 && !droppedOnce) {
                droppedOnce = true
                true
            } else {
                false
            }
        }
        val report = a.broadcast(listOf(b, c), ByteArray(200) { it.toByte() })
        assertTrue(report.success, "seed 11: $report")
        assertEquals(listOf(0, 1, 2, 3, 1), sentToC, "round 2 must carry only the fragment B missed")
    }

    @Test
    fun aSilentRecipientIsProbedWithOneFragment() = runTest {
        val r = room(3, seed = 12)
        r.startAll()
        val (a, b, c) = r.nodes
        val sentToC = mutableListOf<Int>()
        var ackDropped = false
        r.medium.setDropRule { from, to, bytes ->
            val p = PacketCodec.decode(bytes) ?: return@setDropRule false
            if (p.type == PacketType.ACK && from === b.radio && !ackDropped) {
                ackDropped = true
                return@setDropRule true
            }
            if (from === a.radio && to === c.radio && p.type == PacketType.DATA) {
                FragmentPayload.decode(p.payload, p.flags.ackRequest)?.let { sentToC += it.fragIndex }
            }
            false
        }
        val report = a.broadcast(listOf(b, c), ByteArray(200) { it.toByte() })
        assertTrue(report.success, "seed 12: $report")
        assertEquals(listOf(0, 1, 2, 3, 3), sentToC, "B's ACK was lost: round 2 is a one-fragment probe")
        assertReceivedOnce(b, a, ByteArray(200) { it.toByte() }, "seed 12")
    }

    @Test
    fun maximumMessageSizeIsDeliveredAndLargerIsRejected() = runTest {
        val r = room(2, seed = 13)
        r.startAll()
        val (a, b) = r.nodes
        val data = Random(13).nextBytes(FragmentPayload.MAX_MESSAGE)
        val report = a.transport.send(PacketType.DATA, session, b.address, listOf(b.address), data)
        assertTrue(report.success, "seed 13: $report")
        assertReceivedOnce(b, a, data, "seed 13")
        assertEquals(74, FragmentPayload.MAX_FRAGMENTS)
        assertFailsWith<IllegalArgumentException> {
            a.transport.send(PacketType.DATA, session, b.address, listOf(b.address), ByteArray(4097))
        }
    }

    @Test
    fun partialMessageExpiresAfterSixtySeconds() = runTest {
        val r = room(1, seed = 8)
        val n = r.nodes[0]
        val src = Address(0x0999)
        fun fragment(index: Int) {
            val payload = FragmentPayload(index, 2, null, byteArrayOf(index.toByte())).encode()
            val p = Packet(PacketType.DATA, PacketFlags.NONE, session, src, Address.BROADCAST, 42, payload)
            val now = testScheduler.currentTime
            n.transport.onPacket(p, RxFrame(PacketCodec.encode(p), now - 500, now))
        }
        fragment(0)
        delay(timing.reassemblyExpiryMs + 1000)
        fragment(1)
        assertTrue(n.messages.isEmpty(), "an expired fragment was used")
        fragment(0)
        assertEquals(1, n.messages.size, "a fresh pair completes")
        assertContentEquals(byteArrayOf(0, 1), n.messages[0].data)
    }

    @Test
    fun otherSessionsAndOtherDestinationsAreIgnored() = runTest {
        val r = room(1, seed = 9)
        val n = r.nodes[0]
        fun deliver(sessionId: SessionId, dest: Address) {
            val payload = FragmentPayload(0, 1, null, byteArrayOf(1)).encode()
            val p = Packet(PacketType.DATA, PacketFlags.NONE, sessionId, Address(0x0999), dest, 1, payload)
            n.transport.onPacket(p, RxFrame(PacketCodec.encode(p), 0, 100))
        }
        deliver(SessionId(0x1111), Address.BROADCAST)
        deliver(session, Address(0x0777))
        assertTrue(n.messages.isEmpty())
        deliver(session, n.address)
        assertEquals(1, n.messages.size)
    }

    @Test
    fun unreliableDatagramIsDeliveredOnceWithoutAck() = runTest {
        val r = room(2, seed = 10)
        r.startAll()
        val (a, b) = r.nodes
        a.transport.sendUnreliable(session, Address.BROADCAST, byteArrayOf(5, 6, 7))
        delay(100)
        assertEquals(1, b.messages.size)
        assertContentEquals(byteArrayOf(5, 6, 7), b.messages[0].data)
        delay(5000)
        assertEquals(1, r.medium.trace.size, "no ACK for a datagram")
        assertEquals(PacketCodec.OVERHEAD + 2 + 3, r.medium.trace[0].length)
        assertTrue(FrameFormat.airtimeMs(17) < 1000)
    }
}
