package dev.sonolink.core.packet

import dev.sonolink.core.fec.Crc16
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.ByteReader
import dev.sonolink.core.util.ByteWriter

/*
 * Payload codecs of the session and transport packet types (design §5). Every `decode` returns null on
 * malformed input (short, trailing bytes, out-of-range field, reserved bit set) and never throws.
 */

/** Device and session names on the wire: UTF-8, at most [MAX_BYTES] bytes. */
public object WireName {
    /** Largest encoded name. */
    public const val MAX_BYTES: Int = 16

    /** UTF-8 bytes of [name], cut at a character boundary so that they fit in [MAX_BYTES]. */
    public fun encode(name: String): ByteArray {
        val full = name.encodeToByteArray()
        if (full.size <= MAX_BYTES) return full
        var end = 0
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            val len = String(Character.toChars(cp)).encodeToByteArray().size
            if (end + len > MAX_BYTES) break
            end += len
            i += Character.charCount(cp)
        }
        return full.copyOf(end)
    }

    internal fun write(w: ByteWriter, name: String) {
        val b = encode(name)
        w.u8(b.size).bytes(b)
    }

    internal fun read(r: ByteReader): String? {
        val len = r.u8() ?: return null
        if (len > MAX_BYTES) return null
        return r.bytes(len)?.decodeToString()
    }
}

/**
 * `BEACON`: `appTag(1) flags(1: bit 0 open, bit 1 protected) members(1) capacity(1) ageSec(2) keyTag(2)
 * nameLen(1) name`.
 *
 * @property appTag application tag (0..255).
 * @property open the session accepts new members.
 * @property protected the session uses a passphrase.
 * @property members current member count (0..255).
 * @property capacity maximum member count (0..255).
 * @property ageSec seconds since the session was created (0..65535, saturated).
 * @property keyTag key tag of a protected session, 0 otherwise.
 * @property name session name, at most 16 UTF-8 bytes on the wire.
 */
public data class BeaconPayload(
    val appTag: Int,
    val open: Boolean,
    val protected: Boolean,
    val members: Int,
    val capacity: Int,
    val ageSec: Int,
    val keyTag: Int,
    val name: String,
) {
    /** Encoded bytes; [ageSec] saturates at 65535. */
    public fun encode(): ByteArray {
        require(appTag in 0..0xFF && members in 0..0xFF && capacity in 0..0xFF && keyTag in 0..0xFFFF)
        val flags = (if (open) 1 else 0) or (if (protected) 2 else 0)
        val w = ByteWriter(24).u8(appTag).u8(flags).u8(members).u8(capacity)
            .u16(ageSec.coerceIn(0, 0xFFFF)).u16(keyTag)
        WireName.write(w, name)
        return w.toByteArray()
    }

    /** Decoder. */
    public companion object {
        /** Decodes [bytes] or returns null. */
        public fun decode(bytes: ByteArray): BeaconPayload? {
            val r = ByteReader(bytes)
            val appTag = r.u8() ?: return null
            val flags = r.u8() ?: return null
            if (flags and 0x03.inv() != 0) return null
            val members = r.u8() ?: return null
            val capacity = r.u8() ?: return null
            val age = r.u16() ?: return null
            val keyTag = r.u16() ?: return null
            val name = WireName.read(r) ?: return null
            if (r.remaining != 0) return null
            return BeaconPayload(appTag, flags and 1 != 0, flags and 2 != 0, members, capacity, age, keyTag, name)
        }
    }
}

/**
 * `JOIN_REQUEST`: `nameLen(1) name`.
 *
 * @property name the joiner's device name.
 */
public data class JoinRequestPayload(val name: String) {
    /** Encoded bytes. */
    public fun encode(): ByteArray = ByteWriter(17).also { WireName.write(it, name) }.toByteArray()

    /** Decoder. */
    public companion object {
        /** Decodes [bytes] or returns null. */
        public fun decode(bytes: ByteArray): JoinRequestPayload? {
            val r = ByteReader(bytes)
            val name = WireName.read(r) ?: return null
            return if (r.remaining == 0) JoinRequestPayload(name) else null
        }
    }
}

/** Why an advertiser refused a join. */
public enum class RejectReason(public val code: Int) {
    /** The session has reached its capacity. */
    FULL(1),

    /** The session is closed to new members. */
    CLOSED(2),
}

/**
 * `JOIN_REJECT`: `reason(1)`.
 *
 * @property reason why the join was refused.
 */
public data class JoinRejectPayload(val reason: RejectReason) {
    /** Encoded bytes. */
    public fun encode(): ByteArray = byteArrayOf(reason.code.toByte())

    /** Decoder. */
    public companion object {
        /** Decodes [bytes] or returns null. */
        public fun decode(bytes: ByteArray): JoinRejectPayload? {
            if (bytes.size != 1) return null
            val code = bytes[0].toInt() and 0xFF
            return RejectReason.entries.firstOrNull { it.code == code }?.let(::JoinRejectPayload)
        }
    }
}

/**
 * One entry of a member list.
 *
 * @property address member address.
 * @property name member device name.
 */
public data class MemberEntry(val address: Address, val name: String)

/**
 * The `MEMBERS` message, carried reliably as transport fragments:
 * `version(2) flags(1: bit 0 open) capacity(1) count(1)` then per member `address(2) nameLen(1) name`, in join
 * order.
 *
 * @property version member-list version, incremented by every change (0..65535, wraps).
 * @property open the session accepts new members.
 * @property capacity maximum member count.
 * @property members members in join order.
 */
public data class MembersPayload(
    val version: Int,
    val open: Boolean,
    val capacity: Int,
    val members: List<MemberEntry>,
) {
    /** Encoded bytes. */
    public fun encode(): ByteArray {
        require(version in 0..0xFFFF && capacity in MIN_CAPACITY..MAX_MEMBERS && members.size <= MAX_MEMBERS)
        val w = ByteWriter(5 + members.size * 19).u16(version).u8(if (open) 1 else 0).u8(capacity)
        writeEntries(w, members)
        return w.toByteArray()
    }

    /** Hash of the member list (CRC-16 of the encoded entries); equal lists give equal hashes. */
    public fun hash(): Int = hashOf(members)

    /** Limits, decoder and hash. */
    public companion object {
        /** Largest session (one sender plus 7 ACK slots). */
        public const val MAX_MEMBERS: Int = 8

        /** Smallest capacity of a session. */
        public const val MIN_CAPACITY: Int = 2

        /** Hash of [members]: CRC-16 of `count(1)` followed by the encoded entries. */
        public fun hashOf(members: List<MemberEntry>): Int {
            val w = ByteWriter(1 + members.size * 19)
            writeEntries(w, members)
            return Crc16.compute(w.toByteArray())
        }

        private fun writeEntries(w: ByteWriter, members: List<MemberEntry>) {
            w.u8(members.size)
            for (m in members) {
                w.u16(m.address.value)
                WireName.write(w, m.name)
            }
        }

        /**
         * Decodes [bytes] or returns null; addresses must be unicast and distinct, at most [MAX_MEMBERS] members and
         * a capacity in [MIN_CAPACITY]..[MAX_MEMBERS].
         */
        public fun decode(bytes: ByteArray): MembersPayload? {
            val r = ByteReader(bytes)
            val version = r.u16() ?: return null
            val flags = r.u8() ?: return null
            if (flags and 0x01.inv() != 0) return null
            val capacity = r.u8() ?: return null
            if (capacity !in MIN_CAPACITY..MAX_MEMBERS) return null
            val count = r.u8() ?: return null
            if (count > MAX_MEMBERS) return null
            val members = ArrayList<MemberEntry>(count)
            repeat(count) {
                val address = Address(r.u16() ?: return null)
                if (!address.isUnicast || members.any { it.address == address }) return null
                members += MemberEntry(address, WireName.read(r) ?: return null)
            }
            if (r.remaining != 0) return null
            return MembersPayload(version, flags and 1 != 0, capacity, members)
        }
    }
}

/**
 * `HEARTBEAT`: `membersVersion(2) membersHash(2)`.
 *
 * @property membersVersion version of the sender's member list.
 * @property membersHash [MembersPayload.hashOf] of the sender's member list.
 */
public data class HeartbeatPayload(val membersVersion: Int, val membersHash: Int) {
    /** Encoded bytes. */
    public fun encode(): ByteArray = ByteWriter(4).u16(membersVersion).u16(membersHash).toByteArray()

    /** Decoder. */
    public companion object {
        /** Decodes [bytes] or returns null. */
        public fun decode(bytes: ByteArray): HeartbeatPayload? {
            if (bytes.size != 4) return null
            val r = ByteReader(bytes)
            return HeartbeatPayload(r.u16() ?: return null, r.u16() ?: return null)
        }
    }
}

/**
 * `ACK`: `sequence(2) windowStart(1) bitmap(1)`. Bit `k` of [bitmap] means fragment `windowStart + k` was received.
 *
 * @property sequence sequence number of the acknowledged message.
 * @property windowStart index of the first fragment of the acknowledged window.
 * @property bitmap received fragments of the window.
 */
public data class AckPayload(val sequence: Int, val windowStart: Int, val bitmap: Int) {
    /** Encoded bytes. */
    public fun encode(): ByteArray {
        require(sequence in 0..0xFFFF && windowStart in 0..0xFF && bitmap in 0..0xFF)
        return ByteWriter(4).u16(sequence).u8(windowStart).u8(bitmap).toByteArray()
    }

    /** Decoder. */
    public companion object {
        /** Decodes [bytes] or returns null. */
        public fun decode(bytes: ByteArray): AckPayload? {
            if (bytes.size != 4) return null
            val r = ByteReader(bytes)
            return AckPayload(r.u16() ?: return null, r.u8() ?: return null, r.u8() ?: return null)
        }
    }
}
