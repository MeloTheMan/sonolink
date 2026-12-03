package dev.sonolink.core.packet

import dev.sonolink.core.util.Address
import dev.sonolink.core.util.ByteReader
import dev.sonolink.core.util.ByteWriter

/**
 * Payload of `DATA` and `MEMBERS` packets (design §7.1):
 * `fragIndex(1) fragCount(1)`, then, only when the packet has `ACK_REQUEST`, `recipientCount(1)` and the
 * recipient addresses (2 bytes each, in ACK-slot order), then the chunk (at most [MAX_CHUNK] bytes).
 *
 * @property fragIndex index of this fragment (0 until [fragCount]).
 * @property fragCount number of fragments of the message (1..[MAX_FRAGMENTS]).
 * @property recipients recipients that must acknowledge, in slot order; null when no ACK is requested.
 * @property chunk the message bytes carried by this fragment.
 */
public class FragmentPayload(
    public val fragIndex: Int,
    public val fragCount: Int,
    public val recipients: List<Address>?,
    public val chunk: ByteArray,
) {
    /** Encoded bytes. */
    public fun encode(): ByteArray {
        require(fragCount in 1..MAX_FRAGMENTS && fragIndex in 0 until fragCount) {
            "bad fragment $fragIndex/$fragCount"
        }
        require(chunk.size <= MAX_CHUNK) { "chunk too long: ${chunk.size}" }
        val w = ByteWriter(3 + 2 * (recipients?.size ?: 0) + chunk.size).u8(fragIndex).u8(fragCount)
        recipients?.let { list ->
            require(list.size <= PacketFlags.MAX_ACK_SLOTS) { "too many recipients: ${list.size}" }
            w.u8(list.size)
            list.forEach { w.u16(it.value) }
        }
        return w.bytes(chunk).toByteArray()
    }

    override fun equals(other: Any?): Boolean =
        other is FragmentPayload && fragIndex == other.fragIndex && fragCount == other.fragCount &&
            recipients == other.recipients && chunk.contentEquals(other.chunk)

    override fun hashCode(): Int =
        ((fragIndex * 31 + fragCount) * 31 + recipients.hashCode()) * 31 + chunk.contentHashCode()

    override fun toString(): String = "Fragment($fragIndex/$fragCount, recipients=$recipients, ${chunk.size} B)"

    /** Limits and decoder. */
    public companion object {
        /** Largest chunk per fragment. */
        public const val MAX_CHUNK: Int = 56

        /** Largest message size. */
        public const val MAX_MESSAGE: Int = 4096

        /** Most fragments of one message (`ceil(4096 / 56)`). */
        public const val MAX_FRAGMENTS: Int = (MAX_MESSAGE + MAX_CHUNK - 1) / MAX_CHUNK

        /** Decodes [bytes]; [hasRecipients] is the packet's `ACK_REQUEST` flag. Returns null on malformed input. */
        public fun decode(bytes: ByteArray, hasRecipients: Boolean): FragmentPayload? {
            val r = ByteReader(bytes)
            val index = r.u8() ?: return null
            val count = r.u8() ?: return null
            if (count !in 1..MAX_FRAGMENTS || index >= count) return null
            val recipients = if (hasRecipients) {
                val n = r.u8() ?: return null
                if (n > PacketFlags.MAX_ACK_SLOTS) return null
                List(n) {
                    val a = Address(r.u16() ?: return null)
                    if (!a.isUnicast) return null
                    a
                }
            } else {
                null
            }
            if (r.remaining > MAX_CHUNK) return null
            return FragmentPayload(index, count, recipients, r.bytes(r.remaining) ?: return null)
        }
    }
}
