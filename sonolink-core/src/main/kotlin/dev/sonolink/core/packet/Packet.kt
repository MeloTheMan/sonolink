package dev.sonolink.core.packet

import dev.sonolink.core.fec.Crc16
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId
import dev.sonolink.core.util.putU16
import dev.sonolink.core.util.putU8
import dev.sonolink.core.util.u16
import dev.sonolink.core.util.u8

/** Packet types and their 6-bit wire ids (design §5). */
public enum class PacketType(public val id: Int) {
    /** Session advertisement, unreliable. */
    BEACON(1),

    /** Request to join a session, sent to its advertiser and retried. */
    JOIN_REQUEST(2),

    /** Rejection of a join by the advertiser. */
    JOIN_REJECT(3),

    /** Member list fragment, sent reliably. */
    MEMBERS(4),

    /** Liveness and member-list hash, unreliable. */
    HEARTBEAT(5),

    /** A member leaves (sent twice). */
    LEAVE(6),

    /** Application message fragment, reliable or not. */
    DATA(7),

    /** Bitmap acknowledgement of fragments. */
    ACK(8),
    ;

    /** Lookup of wire ids. */
    public companion object {
        private val byId = entries.associateBy { it.id }

        /** The type with wire id [id], or null if unknown. */
        public fun fromId(id: Int): PacketType? = byId[id]
    }
}

/**
 * The flags byte: bit 0 `ACK_REQUEST`, bit 1 `SEALED`, bit 2 `MORE`, bits 4–6 `ackSlots`; bits 3 and 7 are
 * reserved and must be zero.
 *
 * @property bits the raw byte value (0..255).
 */
@JvmInline
public value class PacketFlags(public val bits: Int) {
    init {
        require(bits in 0..0xFF) { "Flags out of byte range: $bits" }
    }

    /** The receivers listed in the payload must acknowledge. */
    public val ackRequest: Boolean get() = bits and ACK_REQUEST != 0

    /** The payload is sealed with the session key. */
    public val sealed: Boolean get() = bits and SEALED != 0

    /** Another fragment of the same burst follows. */
    public val more: Boolean get() = bits and MORE != 0

    /** Number of ACK slots that follow this frame (0..7). */
    public val ackSlots: Int get() = (bits ushr 4) and 0x7

    /** True when no reserved bit is set. */
    public val isValid: Boolean get() = bits and RESERVED == 0

    override fun toString(): String = "PacketFlags(ack=$ackRequest, sealed=$sealed, more=$more, slots=$ackSlots)"

    /** Constructors and bit masks. */
    public companion object {
        private const val ACK_REQUEST = 0x01
        private const val SEALED = 0x02
        private const val MORE = 0x04
        private const val RESERVED = 0x88

        /** No flag set. */
        public val NONE: PacketFlags = PacketFlags(0)

        /** Largest value of [ackSlots]. */
        public const val MAX_ACK_SLOTS: Int = 7

        /** Builds a flags byte; [ackSlots] must be in 0..[MAX_ACK_SLOTS]. */
        public fun of(
            ackRequest: Boolean = false,
            sealed: Boolean = false,
            more: Boolean = false,
            ackSlots: Int = 0,
        ): PacketFlags {
            require(ackSlots in 0..MAX_ACK_SLOTS) { "ackSlots must be in 0..$MAX_ACK_SLOTS: $ackSlots" }
            var b = ackSlots shl 4
            if (ackRequest) b = b or ACK_REQUEST
            if (sealed) b = b or SEALED
            if (more) b = b or MORE
            return PacketFlags(b)
        }
    }
}

/**
 * A decoded packet (design §5).
 *
 * @property type packet type.
 * @property flags flags byte.
 * @property sessionId session the packet belongs to.
 * @property source sender address.
 * @property dest destination address, [Address.BROADCAST] for everyone.
 * @property sequence sender's 16-bit sequence number.
 * @property payload type-specific payload bytes.
 */
public class Packet(
    public val type: PacketType,
    public val flags: PacketFlags,
    public val sessionId: SessionId,
    public val source: Address,
    public val dest: Address,
    public val sequence: Int,
    public val payload: ByteArray,
) {
    init {
        require(sequence in 0..0xFFFF) { "sequence out of 16-bit range: $sequence" }
    }

    /** Encoded size in bytes (header + payload + CRC). */
    public val encodedSize: Int get() = PacketCodec.OVERHEAD + payload.size

    override fun equals(other: Any?): Boolean =
        other is Packet && type == other.type && flags == other.flags && sessionId == other.sessionId &&
            source == other.source && dest == other.dest && sequence == other.sequence &&
            payload.contentEquals(other.payload)

    override fun hashCode(): Int {
        var h = type.hashCode()
        h = h * 31 + flags.bits
        h = h * 31 + sessionId.value
        h = h * 31 + source.value
        h = h * 31 + dest.value
        h = h * 31 + sequence
        return h * 31 + payload.contentHashCode()
    }

    override fun toString(): String =
        "Packet($type, $flags, session=$sessionId, $source->$dest, seq=$sequence, payload=${payload.size} B)"
}

/**
 * Binary packet format, big-endian:
 * `[ver:2|type:6][flags][session id:2][source:2][dest:2][sequence:2][payload…][CRC-16:2]`.
 */
public object PacketCodec {
    /** Protocol version carried in the two top bits of byte 0. */
    public const val VERSION: Int = 1

    /** Header size in bytes. */
    public const val HEADER_SIZE: Int = 10

    /** Header plus CRC. */
    public const val OVERHEAD: Int = HEADER_SIZE + 2

    /** Largest encoded packet: one modem frame. */
    public const val MAX_PACKET_SIZE: Int = 160

    /** Largest payload. */
    public const val MAX_PAYLOAD: Int = MAX_PACKET_SIZE - OVERHEAD

    /** Encodes [packet]; throws [IllegalArgumentException] if the payload is too long or a reserved flag is set. */
    public fun encode(packet: Packet): ByteArray {
        require(packet.payload.size <= MAX_PAYLOAD) { "payload too long: ${packet.payload.size} > $MAX_PAYLOAD" }
        require(packet.flags.isValid) { "reserved flag bits set: ${packet.flags.bits}" }
        val out = ByteArray(packet.encodedSize)
        writeHeader(out, packet)
        packet.payload.copyInto(out, HEADER_SIZE)
        out.putU16(out.size - 2, Crc16.compute(out, 0, out.size - 2))
        return out
    }

    /** Writes the 10 header bytes of [packet] at the start of [out] (also used to authenticate sealed packets). */
    public fun writeHeader(out: ByteArray, packet: Packet) {
        out.putU8(0, (VERSION shl 6) or packet.type.id)
        out.putU8(1, packet.flags.bits)
        out.putU16(2, packet.sessionId.value)
        out.putU16(4, packet.source.value)
        out.putU16(6, packet.dest.value)
        out.putU16(8, packet.sequence)
    }

    /**
     * Decodes [bytes]; returns null when the input is too short or too long, the CRC does not match, the version
     * or type is unknown, or a reserved flag bit is set. Never throws.
     */
    public fun decode(bytes: ByteArray): Packet? {
        if (bytes.size < OVERHEAD || bytes.size > MAX_PACKET_SIZE) return null
        if (Crc16.compute(bytes, 0, bytes.size - 2) != bytes.u16(bytes.size - 2)) return null
        val b0 = bytes.u8(0)
        if (b0 ushr 6 != VERSION) return null
        val type = PacketType.fromId(b0 and 0x3F) ?: return null
        val flags = PacketFlags(bytes.u8(1))
        if (!flags.isValid) return null
        return Packet(
            type = type,
            flags = flags,
            sessionId = SessionId(bytes.u16(2)),
            source = Address(bytes.u16(4)),
            dest = Address(bytes.u16(6)),
            sequence = bytes.u16(8),
            payload = bytes.copyOfRange(HEADER_SIZE, bytes.size - 2),
        )
    }
}
