package dev.sonolink.core.transport

import dev.sonolink.core.api.DeliveryReport
import dev.sonolink.core.api.Timing
import dev.sonolink.core.mac.ChannelAccess
import dev.sonolink.core.mac.Priority
import dev.sonolink.core.packet.AckPayload
import dev.sonolink.core.packet.FragmentPayload
import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.security.Sealing
import dev.sonolink.core.security.SessionCipher
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/**
 * A reassembled message (`DATA` or `MEMBERS`) received by the [Transport].
 *
 * @property type packet type of the fragments.
 * @property sessionId session of the fragments.
 * @property source sender address.
 * @property broadcast true when the message was addressed to everyone.
 * @property data message bytes.
 * @property receivedAtMs time the last fragment ended.
 */
internal class InboundMessage(
    val type: PacketType,
    val sessionId: SessionId,
    val source: Address,
    val broadcast: Boolean,
    val data: ByteArray,
    val receivedAtMs: Long,
)

/**
 * Reliable and unreliable delivery of messages over [ChannelAccess] (design §7).
 *
 * Sending: one reliable send at a time. Fragments of at most 56 bytes go in windows of 8; each round sends, as one
 * burst, the fragments of the window that a remaining recipient misses; the last frame requests ACKs and lists the
 * recipients in slot order. A round with no ACK at all is followed by a probe round (last missing fragment only).
 * After [Timing.maxRounds] rounds a recipient still missing fragments of the window is marked failed.
 *
 * Receiving ([onPacket], called by the single inbound coroutine): reassembly keyed by (type, session, source,
 * sequence), delivery once in order, an LRU of 256 completed keys whose duplicates are re-acknowledged, expiry of
 * partial messages after [Timing.reassemblyExpiryMs], ACKs in the slot given by the rank in the recipient list.
 * Every heard frame with `ackSlots > 0` reserves the channel for its ACK slots.
 */
internal class Transport(
    private val radio: Radio,
    private val mac: ChannelAccess,
    private val clock: Clock,
    random: Random,
    private val timing: Timing,
    private val scope: CoroutineScope,
    private val logger: SonoLogger,
    private val localAddress: () -> Address,
    private val accepts: (SessionId) -> Boolean,
    private val onMessage: (InboundMessage) -> Unit,
    private val cipherFor: (SessionId) -> SessionCipher? = { null },
) {
    private data class Key(val type: PacketType, val session: SessionId, val source: Address, val sequence: Int)

    private class Partial(val count: Int, val broadcast: Boolean, var lastMs: Long) {
        val chunks = arrayOfNulls<ByteArray>(count)
        var received = 0
    }

    private class Ack(val source: Address, val payload: AckPayload)

    private class SendState(val sequence: Int, val inbox: Channel<Ack>)

    private val sequence = AtomicInteger(random.nextInt(0x10000))
    private val nonces = Random(random.nextLong())
    private val sendMutex = Mutex()

    @Volatile private var current: SendState? = null

    private val partials = HashMap<Key, Partial>()
    private val completed = object : LinkedHashMap<Key, Boolean>(COMPLETED_CAPACITY, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Boolean>?): Boolean =
            size > COMPLETED_CAPACITY
    }

    /** Length in milliseconds of one ACK slot: ACK airtime plus [Timing.ackGuardMs]. */
    val ackSlotMs: Long = radio.airtimeMs(ACK_PACKET_SIZE) + timing.ackGuardMs

    /** Next 16-bit sequence number of this device (shared by every packet it sends). */
    fun nextSequence(): Int = sequence.getAndIncrement() and 0xFFFF

    /**
     * Sends [data] reliably to [recipients] (this device is ignored if listed) and returns who got it. [dest] is
     * the packet destination: the single recipient, or [Address.BROADCAST]. Cancelling the caller stops the
     * transmission within one frame and produces no report.
     */
    suspend fun send(
        type: PacketType,
        sessionId: SessionId,
        dest: Address,
        recipients: Collection<Address>,
        data: ByteArray,
        onProgress: ((Float) -> Unit)? = null,
    ): DeliveryReport = sendMutex.withLock {
        require(data.size <= FragmentPayload.MAX_MESSAGE) { "message too long: ${data.size}" }
        val me = localAddress()
        val targets = recipients.filter { it != me }.distinct()
        require(targets.size <= PacketFlags.MAX_ACK_SLOTS) { "too many recipients: ${targets.size}" }
        if (targets.isEmpty()) {
            onProgress?.invoke(1f)
            return DeliveryReport(emptySet(), emptySet())
        }
        val seq = nextSequence()
        val chunks = split(data)
        val state = SendState(seq, Channel(Channel.UNLIMITED))
        current = state
        try {
            Sender(type, sessionId, dest, me, seq, chunks, targets, state.inbox, onProgress).run()
        } finally {
            current = null
            mac.releaseHold()
        }
    }

    private inner class Sender(
        private val type: PacketType,
        private val sessionId: SessionId,
        private val dest: Address,
        private val me: Address,
        private val seq: Int,
        private val chunks: List<ByteArray>,
        targets: List<Address>,
        private val inbox: Channel<Ack>,
        private val onProgress: ((Float) -> Unit)?,
    ) {
        private val count = chunks.size
        private val got = targets.associateWith { BooleanArray(count) }
        private val active = LinkedHashSet(targets)
        private val failed = LinkedHashSet<Address>()
        private var reported = 0f

        suspend fun run(): DeliveryReport {
            for (ws in 0 until count step WINDOW) {
                val window = ws until minOf(ws + WINDOW, count)
                // Recipients whose bitmap for this window is known (they answered at least once).
                val known = HashSet<Address>()
                var first = true
                for (round in 0 until timing.maxRounds) {
                    val needy = active.filter { r -> window.any { !got.getValue(r)[it] } }
                    if (needy.isEmpty()) break
                    val repair = window.filter { i -> needy.any { it in known && !got.getValue(it)[i] } }
                    val indices = when {
                        first -> window.filter { i -> needy.any { !got.getValue(it)[i] } }
                        repair.isNotEmpty() -> repair
                        // Nobody we know misses anything: probe with one fragment to collect bitmaps cheaply.
                        else -> listOf(window.last { i -> needy.any { !got.getValue(it)[i] } })
                    }
                    first = false
                    known += round(indices, needy, ws)
                    val complete = needy.all { r -> window.all { got.getValue(r)[it] } }
                    if (complete) mac.onRoundSucceeded() else mac.onRoundFailed()
                    reportProgress()
                }
                val lost = active.filter { r -> window.any { !got.getValue(r)[it] } }
                if (lost.isNotEmpty()) logger.debug("transport: seq=$seq window $ws failed for ${lost.size}")
                active -= lost.toSet()
                failed += lost
                reportProgress()
            }
            return DeliveryReport(active.toSet(), failed.toSet())
        }

        /** Sends one burst and collects the ACKs; returns the recipients that answered. */
        private suspend fun round(indices: List<Int>, needy: List<Address>, ws: Int): Set<Address> {
            while (inbox.tryReceive().isSuccess) Unit // stale ACKs of earlier rounds
            for ((k, i) in indices.withIndex()) {
                val last = k == indices.lastIndex
                val flags = if (last) {
                    PacketFlags.of(ackRequest = true, ackSlots = needy.size)
                } else {
                    PacketFlags.of(more = true)
                }
                val payload = FragmentPayload(i, count, if (last) needy else null, chunks[i]).encode()
                val bytes = encode(Packet(type, flags, sessionId, me, dest, seq, payload))
                mac.send(bytes, if (k == 0) Priority.NORMAL else Priority.BURST)
            }
            val waitUntil = clock.nowMs() + timing.latencyMarginMs + needy.size * ackSlotMs
            mac.hold(waitUntil)
            val answered = HashSet<Address>()
            withTimeoutOrNull(waitUntil - clock.nowMs()) {
                while (answered.size < needy.size) {
                    val ack = inbox.receive()
                    if (ack.source !in needy || ack.payload.windowStart != ws) continue
                    answered += ack.source
                    val bits = got.getValue(ack.source)
                    for (k in 0 until WINDOW) {
                        if (ack.payload.bitmap and (1 shl k) != 0 && ws + k < count) bits[ws + k] = true
                    }
                }
            }
            mac.releaseHold()
            return answered
        }

        private fun reportProgress() {
            val callback = onProgress ?: return
            val done = if (active.isEmpty()) {
                count
            } else {
                (0 until count).count { i -> active.all { got.getValue(it)[i] } }
            }
            val p = done.toFloat() / count
            if (p > reported) {
                reported = p
                callback(p)
            }
        }
    }

    /**
     * Sends [data] (at most 56 bytes) as one `DATA` frame without ACK or retry. Receivers deliver it once.
     */
    suspend fun sendUnreliable(sessionId: SessionId, dest: Address, data: ByteArray) {
        require(data.size <= FragmentPayload.MAX_CHUNK) { "unreliable message too long: ${data.size}" }
        sendPacket(PacketType.DATA, sessionId, dest, FragmentPayload(0, 1, null, data).encode())
    }

    /** Sends one packet of [type] with NORMAL priority, no ACK. */
    suspend fun sendPacket(type: PacketType, sessionId: SessionId, dest: Address, payload: ByteArray) {
        val packet = Packet(type, PacketFlags.NONE, sessionId, localAddress(), dest, nextSequence(), payload)
        mac.send(encode(packet), Priority.NORMAL)
    }

    /** Encodes [packet], sealed first when its session is protected and its type is one that is sealed. */
    private fun encode(packet: Packet): ByteArray {
        val cipher = cipherFor(packet.sessionId) ?: return PacketCodec.encode(packet)
        return PacketCodec.encode(Sealing.seal(packet, cipher, nonces.nextInt()))
    }

    /** Reserves the channel for the ACK slots announced by [packet] (also for packets this device cannot read). */
    fun reserveSlots(packet: Packet, frame: RxFrame) {
        val slots = packet.flags.ackSlots
        if (slots > 0) mac.reserve(frame.endMs + timing.sifsMs + slots * ackSlotMs)
    }

    /**
     * Handles a received [packet] carried by [frame]: reserves the ACK slots it announces, and processes it when
     * it is a `DATA`, `MEMBERS` or `ACK` packet. Must be called from a single coroutine.
     */
    fun onPacket(packet: Packet, frame: RxFrame) {
        reserveSlots(packet, frame)
        when (packet.type) {
            PacketType.DATA, PacketType.MEMBERS -> onFragment(packet, frame)
            PacketType.ACK -> onAck(packet)
            else -> Unit
        }
    }

    private fun onAck(packet: Packet) {
        if (packet.dest != localAddress()) return
        val ack = AckPayload.decode(packet.payload) ?: return
        val state = current ?: return
        if (ack.sequence == state.sequence) state.inbox.trySend(Ack(packet.source, ack))
    }

    private fun onFragment(packet: Packet, frame: RxFrame) {
        val me = localAddress()
        if (packet.dest != me && !packet.dest.isBroadcast) return
        if (!accepts(packet.sessionId)) return
        val frag = FragmentPayload.decode(packet.payload, packet.flags.ackRequest) ?: return
        val now = clock.nowMs()
        partials.entries.removeAll { now - it.value.lastMs > timing.reassemblyExpiryMs }
        val key = Key(packet.type, packet.sessionId, packet.source, packet.sequence)
        val rank = frag.recipients?.indexOf(me) ?: -1
        val ws = frag.fragIndex / WINDOW * WINDOW
        if (completed.containsKey(key)) {
            completed[key] = true // refresh LRU position
            if (rank >= 0) scheduleAck(packet, frame, rank, ws, fullBitmap(ws, frag.fragCount))
            return
        }
        val partial = partials.getOrPut(key) { Partial(frag.fragCount, packet.dest.isBroadcast, now) }
        if (partial.count != frag.fragCount) return
        partial.lastMs = now
        if (partial.chunks[frag.fragIndex] == null) {
            partial.chunks[frag.fragIndex] = frag.chunk
            partial.received++
        }
        if (partial.received == partial.count) {
            partials -= key
            completed[key] = true
            if (rank >= 0) scheduleAck(packet, frame, rank, ws, fullBitmap(ws, frag.fragCount))
            val data = ByteArray(partial.chunks.sumOf { it?.size ?: 0 })
            var offset = 0
            for (c in partial.chunks) {
                val chunk = c ?: continue
                chunk.copyInto(data, offset)
                offset += chunk.size
            }
            onMessage(
                InboundMessage(packet.type, packet.sessionId, packet.source, partial.broadcast, data, frame.endMs),
            )
        } else if (rank >= 0) {
            var bitmap = 0
            for (k in 0 until WINDOW) {
                if (ws + k < partial.count && partial.chunks[ws + k] != null) bitmap = bitmap or (1 shl k)
            }
            scheduleAck(packet, frame, rank, ws, bitmap)
        }
    }

    private fun fullBitmap(ws: Int, count: Int): Int = (1 shl minOf(WINDOW, count - ws)) - 1

    private fun scheduleAck(packet: Packet, frame: RxFrame, rank: Int, ws: Int, bitmap: Int) {
        val ack = Packet(
            PacketType.ACK, PacketFlags.NONE, packet.sessionId, localAddress(), packet.source, nextSequence(),
            AckPayload(packet.sequence, ws, bitmap).encode(),
        )
        val at = frame.endMs + timing.sifsMs + rank * ackSlotMs
        scope.launch { mac.send(PacketCodec.encode(ack), Priority.RESPONSE, at) }
    }

    /**
     * Estimated duration in milliseconds of a reliable send of [bytes] to [recipients] at no loss, plus 15 % for
     * expected repairs (design §7.2).
     */
    fun estimateMs(bytes: Int, recipients: Int, sealed: Boolean = false): Long =
        estimateMs(bytes, recipients, timing, sealed) { radio.airtimeMs(it) }

    private fun split(data: ByteArray): List<ByteArray> {
        if (data.isEmpty()) return listOf(ByteArray(0))
        return (data.indices step FragmentPayload.MAX_CHUNK).map {
            data.copyOfRange(it, minOf(it + FragmentPayload.MAX_CHUNK, data.size))
        }
    }

    companion object {
        /** Fragments per window (one bit each in an ACK bitmap). */
        const val WINDOW: Int = 8

        /** Size of an encoded ACK packet. */
        const val ACK_PACKET_SIZE: Int = PacketCodec.OVERHEAD + 4

        /** Per-frame allowance for audio output latency in the estimate. */
        private const val FRAME_LATENCY_MS = 100L

        private const val COMPLETED_CAPACITY = 256

        /** [Transport.estimateMs] as a pure function of the timing and the airtime formula ([sealed]: protected). */
        fun estimateMs(
            bytes: Int,
            recipients: Int,
            timing: Timing,
            sealed: Boolean = false,
            airtimeMs: (Int) -> Long,
        ): Long {
            val extra = if (sealed) SessionCipher.OVERHEAD else 0
            if (recipients <= 0) return 0
            val count = maxOf(1, (bytes + FragmentPayload.MAX_CHUNK - 1) / FragmentPayload.MAX_CHUNK)
            val ackSlot = airtimeMs(ACK_PACKET_SIZE) + timing.ackGuardMs
            val meanBackoff = (timing.cwMin - 1) * timing.slotMs / 2
            var total = 0L
            for (ws in 0 until count step WINDOW) {
                val frames = minOf(WINDOW, count - ws)
                total += timing.difsMs + meanBackoff + (frames - 1) * timing.burstGapMs
                for (k in 0 until frames) {
                    val i = ws + k
                    val chunk = (bytes - i * FragmentPayload.MAX_CHUNK).coerceIn(0, FragmentPayload.MAX_CHUNK)
                    val list = if (k == frames - 1) 1 + 2 * recipients else 0
                    total += airtimeMs(PacketCodec.OVERHEAD + 2 + list + chunk + extra) + FRAME_LATENCY_MS
                }
                // The sender stops waiting once the last ACK has arrived.
                total += timing.sifsMs + recipients * ackSlot - timing.ackGuardMs + FRAME_LATENCY_MS
            }
            return total * 115 / 100
        }
    }
}
