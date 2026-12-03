package dev.sonolink.core.security

import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType

/** Sealing of whole packets of a protected session (design §5 "Sealed if protected", §9). */
internal object Sealing {
    /** Types whose payload is sealed in a protected session; the others travel in clear. */
    val SEALED_TYPES: Set<PacketType> = setOf(
        PacketType.JOIN_REQUEST, PacketType.MEMBERS, PacketType.HEARTBEAT, PacketType.LEAVE, PacketType.DATA,
    )

    /** [packet] with `SEALED` set and its payload sealed by [cipher] with [nonce]; unchanged for clear types. */
    fun seal(packet: Packet, cipher: SessionCipher, nonce: Int): Packet {
        if (packet.type !in SEALED_TYPES) return packet
        val flags = PacketFlags(packet.flags.bits or SEALED_BIT)
        val header = header(packet, flags)
        val payload = cipher.seal(header, packet.source, nonce, packet.payload)
        return Packet(packet.type, flags, packet.sessionId, packet.source, packet.dest, packet.sequence, payload)
    }

    /**
     * The plaintext version of a received sealed [packet] (flags kept), or null when [cipher] does not
     * authenticate it.
     */
    fun open(packet: Packet, cipher: SessionCipher): Packet? {
        if (!packet.flags.sealed) return null
        val plain = cipher.open(header(packet, packet.flags), packet.source, packet.payload) ?: return null
        return Packet(packet.type, packet.flags, packet.sessionId, packet.source, packet.dest, packet.sequence, plain)
    }

    private fun header(packet: Packet, flags: PacketFlags): ByteArray {
        val out = ByteArray(PacketCodec.HEADER_SIZE)
        val empty = Packet(packet.type, flags, packet.sessionId, packet.source, packet.dest, packet.sequence, ByteArray(0))
        PacketCodec.writeHeader(out, empty)
        return out
    }

    private val SEALED_BIT = PacketFlags.of(sealed = true).bits
}
