package dev.sonolink.core.security

import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketFlags
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PassphraseCipherTest {
    private val cipher = PassphraseCipher("blue whale", appTag = 0x10)
    private val source = Address(0x1234)
    private val header = ByteArray(PacketCodec.HEADER_SIZE) { (it * 7 + 1).toByte() }
    private val plain = "meet at the station at noon".encodeToByteArray()

    @Test
    fun roundTripAndSize() {
        for (size in listOf(0, 1, 16, 17, 73)) {
            val data = Random(size).nextBytes(size)
            val sealed = cipher.seal(header, source, nonce = 0x01020304, plaintext = data)
            assertEquals(size + SessionCipher.OVERHEAD, sealed.size)
            assertContentEquals(byteArrayOf(1, 2, 3, 4), sealed.copyOf(4))
            assertContentEquals(data, cipher.open(header, source, sealed), "size $size")
        }
    }

    @Test
    fun ciphertextHidesThePlaintextAndDependsOnNonceAndSource() {
        val a = cipher.seal(header, source, 1, plain)
        val b = cipher.seal(header, source, 2, plain)
        val c = cipher.seal(header, Address(0x1235), 1, plain)
        val body = { s: ByteArray -> s.copyOfRange(4, 4 + plain.size) }
        assertFalse(body(a).contentEquals(plain))
        assertFalse(body(a).contentEquals(body(b)))
        assertFalse(body(a).contentEquals(body(c)))
    }

    @Test
    fun tamperedHeaderNonceCiphertextOrTagIsRejected() {
        val sealed = cipher.seal(header, source, 99, plain)
        for (i in header.indices) {
            val h = header.copyOf().also { it[i] = (it[i].toInt() xor 0x01).toByte() }
            assertNull(cipher.open(h, source, sealed), "header byte $i")
        }
        for (i in sealed.indices) {
            val s = sealed.copyOf().also { it[i] = (it[i].toInt() xor 0x80).toByte() }
            assertNull(cipher.open(header, source, s), "sealed byte $i")
        }
        // The source address is authenticated through the header (bytes 4..5); a different IV source only
        // garbles the plaintext.
        assertFalse(plain.contentEquals(cipher.open(header, Address(0x4321), sealed)), "other source")
        assertNull(cipher.open(header, source, sealed.copyOf(SessionCipher.OVERHEAD - 1)), "truncated")
        assertNull(cipher.open(header, source, sealed.copyOf(sealed.size - 1)), "tag cut")
        assertNull(cipher.open(header, source, ByteArray(0)), "empty")
    }

    @Test
    fun differentPassphraseOrAppTagIsRejected() {
        val sealed = cipher.seal(header, source, 5, plain)
        assertNull(PassphraseCipher("blue whale!", 0x10).open(header, source, sealed))
        assertNull(PassphraseCipher("Blue whale", 0x10).open(header, source, sealed))
        assertNull(PassphraseCipher("blue whale", 0x20).open(header, source, sealed))
    }

    @Test
    fun keyTagIsStableAndDependsOnTheKey() {
        assertEquals(cipher.keyTag, PassphraseCipher("blue whale", 0x10).keyTag)
        assertTrue(cipher.keyTag in 0..0xFFFF)
        val tags = listOf("a", "b", "c", "d", "blue whale").map { PassphraseCipher(it, 0x10).keyTag }.toSet()
        assertEquals(5, tags.size, "tags $tags")
        assertNotEquals(cipher.keyTag, PassphraseCipher("blue whale", 0x20).keyTag)
        assertFalse(cipher.toString().contains("blue"))
    }

    @Test
    fun emptyPassphraseIsAProgrammerError() {
        assertFailsWith<IllegalArgumentException> { PassphraseCipher("", 0x10) }
    }

    @Test
    fun sealedPacketsRoundTripThroughTheCodec() {
        val packet = Packet(
            PacketType.DATA, PacketFlags.of(ackRequest = true, ackSlots = 2), SessionId(0x7777), source,
            Address.BROADCAST, 4242, plain,
        )
        val sealed = Sealing.seal(packet, cipher, nonce = 7)
        assertTrue(sealed.flags.sealed && sealed.flags.ackRequest && sealed.flags.ackSlots == 2)
        val wire = PacketCodec.encode(sealed)
        val decoded = PacketCodec.decode(wire) ?: error("codec rejected a sealed packet")
        val opened = Sealing.open(decoded, cipher) ?: error("not opened")
        assertContentEquals(plain, opened.payload)
        assertEquals(packet.sequence, opened.sequence)
        // Clearing the SEALED flag (and fixing the CRC) is detected.
        val stripped = Packet(decoded.type, PacketFlags.of(ackRequest = true, ackSlots = 2), decoded.sessionId,
            decoded.source, decoded.dest, decoded.sequence, decoded.payload)
        assertNull(Sealing.open(stripped, cipher))
        // A changed sequence number is detected.
        val replayed = Packet(decoded.type, decoded.flags, decoded.sessionId, decoded.source, decoded.dest,
            decoded.sequence + 1, decoded.payload)
        assertNull(Sealing.open(replayed, cipher))
        // Clear types are not sealed.
        val ack = Packet(PacketType.ACK, PacketFlags.NONE, SessionId(1), source, Address(2), 1, byteArrayOf(1, 2))
        assertEquals(ack, Sealing.seal(ack, cipher, 1))
    }
}
