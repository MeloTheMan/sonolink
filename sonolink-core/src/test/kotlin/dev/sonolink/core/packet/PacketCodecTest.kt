package dev.sonolink.core.packet

import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PacketCodecTest {
    private fun packet(
        type: PacketType = PacketType.DATA,
        flags: PacketFlags = PacketFlags.NONE,
        payload: ByteArray = byteArrayOf(1, 2, 3),
    ) = Packet(type, flags, SessionId(0xBEEF), Address(0x1234), Address.BROADCAST, 0xFFFE, payload)

    @Test
    fun packetRoundTripForEveryTypeAndFlagCombination() {
        val rnd = Random(1)
        for (type in PacketType.entries) {
            for (slots in 0..PacketFlags.MAX_ACK_SLOTS) {
                val flags =
                    PacketFlags.of(ackRequest = slots % 2 == 0, sealed = slots % 3 == 0, more = slots > 3, slots)
                for (len in listOf(0, 1, 40, PacketCodec.MAX_PAYLOAD)) {
                    val p = packet(type, flags, rnd.nextBytes(len))
                    val bytes = PacketCodec.encode(p)
                    assertEquals(PacketCodec.OVERHEAD + len, bytes.size)
                    assertEquals(p, PacketCodec.decode(bytes), "type=$type slots=$slots len=$len")
                }
            }
        }
    }

    @Test
    fun headerLayoutIsBigEndianWithVersionInTopBits() {
        val p = Packet(
            PacketType.ACK, PacketFlags.of(ackRequest = true, ackSlots = 3), SessionId(0x0102), Address(0x0304),
            Address(0x0506), 0x0708, byteArrayOf(9),
        )
        val b = PacketCodec.encode(p)
        assertContentEquals(byteArrayOf(0x48, 0x31, 1, 2, 3, 4, 5, 6, 7, 8, 9), b.copyOf(11))
    }

    @Test
    fun aFlippedBitAnywhereIsRejected() {
        val rnd = Random(2)
        for (len in listOf(0, 7, 60, PacketCodec.MAX_PAYLOAD)) {
            val bytes = PacketCodec.encode(packet(payload = rnd.nextBytes(len), flags = PacketFlags.of(more = true)))
            for (bit in 0 until bytes.size * 8) {
                val copy = bytes.copyOf()
                copy[bit / 8] = (copy[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
                assertNull(PacketCodec.decode(copy), "len=$len bit=$bit accepted")
            }
        }
    }

    @Test
    fun malformedPacketsAreRejected() {
        val good = PacketCodec.encode(packet())
        assertNull(PacketCodec.decode(ByteArray(0)))
        assertNull(PacketCodec.decode(good.copyOf(good.size - 1)), "truncated")
        assertNull(PacketCodec.decode(ByteArray(PacketCodec.MAX_PACKET_SIZE + 1)), "too long")
        assertNull(PacketCodec.decode(withValidCrc(good) { it[0] = 0x00 }), "type 0")
        assertNull(PacketCodec.decode(withValidCrc(good) { it[0] = 0x7F }), "unknown type 63")
        assertNull(PacketCodec.decode(withValidCrc(good) { it[0] = (0x80 or 7).toByte() }), "version 2")
        assertNull(PacketCodec.decode(withValidCrc(good) { it[1] = 0x08 }), "reserved bit 3")
        assertNull(PacketCodec.decode(withValidCrc(good) { it[1] = 0x80.toByte() }), "reserved bit 7")
        assertFailsWith<IllegalArgumentException> { PacketCodec.encode(packet(payload = ByteArray(149))) }
    }

    @Test
    fun randomByteArraysNeverThrow() {
        val rnd = Random(3)
        var accepted = 0
        repeat(10_000) { i ->
            val bytes = rnd.nextBytes(rnd.nextInt(0, 170))
            if (PacketCodec.decode(bytes) != null) accepted++
            // Payload decoders must not throw either.
            BeaconPayload.decode(bytes)
            JoinRequestPayload.decode(bytes)
            JoinRejectPayload.decode(bytes)
            MembersPayload.decode(bytes)
            HeartbeatPayload.decode(bytes)
            AckPayload.decode(bytes)
            FragmentPayload.decode(bytes, hasRecipients = i % 2 == 0)
        }
        assertTrue(accepted <= 2, "random arrays accepted as packets: $accepted")
    }

    @Test
    fun beaconRoundTripAndMalformed() {
        val b = BeaconPayload(0x20, open = true, protected = false, members = 3, capacity = 8, ageSec = 1234,
            keyTag = 0xABCD, name = "Kitchen table")
        assertEquals(b, BeaconPayload.decode(b.encode()))
        val p = b.copy(open = false, protected = true, name = "")
        assertEquals(p, BeaconPayload.decode(p.encode()))
        assertEquals(0xFFFF, BeaconPayload.decode(b.copy(ageSec = 1_000_000).encode())?.ageSec)
        val enc = b.encode()
        assertNull(BeaconPayload.decode(enc.copyOf(enc.size - 1)), "truncated")
        assertNull(BeaconPayload.decode(enc + 0), "trailing byte")
        assertNull(BeaconPayload.decode(enc.copyOf().also { it[1] = 4 }), "reserved flag")
        assertNull(BeaconPayload.decode(enc.copyOf().also { it[8] = 17 }), "name too long")
    }

    @Test
    fun namesAreCutToSixteenUtf8BytesAtACharacterBoundary() {
        assertEquals("abcdefghijklmnop", roundTripName("abcdefghijklmnopqrst"))
        val accents = "ééééééééé" // 2 bytes each: 8 fit
        assertEquals("éééééééé", roundTripName(accents))
        val emoji = "abc\uD83C\uDCCF\uD83C\uDCCF\uD83C\uDCCF\uD83C\uDCCF" // 3 + 4 x 4 bytes: 3 cards fit
        assertEquals("abc\uD83C\uDCCF\uD83C\uDCCF\uD83C\uDCCF", roundTripName(emoji))
    }

    private fun roundTripName(name: String): String? =
        JoinRequestPayload.decode(JoinRequestPayload(name).encode())?.name

    @Test
    fun joinPayloadsRoundTripAndMalformed() {
        val j = JoinRequestPayload("Ana")
        assertEquals(j, JoinRequestPayload.decode(j.encode()))
        assertNull(JoinRequestPayload.decode(byteArrayOf(5, 65)), "truncated")
        assertNull(JoinRequestPayload.decode(ByteArray(0)))
        for (reason in RejectReason.entries) {
            assertEquals(JoinRejectPayload(reason), JoinRejectPayload.decode(JoinRejectPayload(reason).encode()))
        }
        assertNull(JoinRejectPayload.decode(byteArrayOf(3)), "unknown reason")
        assertNull(JoinRejectPayload.decode(byteArrayOf(1, 0)), "trailing byte")
    }

    @Test
    fun membersRoundTripHashAndMalformed() {
        val list = listOf(MemberEntry(Address(0x0010), "Ana"), MemberEntry(Address(0x0200), "Bruno"),
            MemberEntry(Address(0xFFFE), "Chloé"))
        val m = MembersPayload(version = 7, open = true, capacity = 4, members = list)
        assertEquals(m, MembersPayload.decode(m.encode()))
        val empty = MembersPayload(0xFFFF, open = false, capacity = 8, members = emptyList())
        assertEquals(empty, MembersPayload.decode(empty.encode()))
        assertEquals(m.hash(), m.copy(version = 8, open = false).hash(), "hash covers the entries only")
        assertNotEquals(m.hash(), m.copy(members = list.reversed()).hash())
        assertNotEquals(m.hash(), m.copy(members = list.dropLast(1)).hash())
        val enc = m.encode()
        assertNull(MembersPayload.decode(enc.copyOf(enc.size - 1)), "truncated")
        assertNull(MembersPayload.decode(enc + 0), "trailing byte")
        assertNull(MembersPayload.decode(enc.copyOf().also { it[2] = 2 }), "reserved flag")
        val dup = m.copy(members = listOf(list[0], list[0])).encode()
        assertNull(MembersPayload.decode(dup), "duplicate address")
        val broadcast = m.copy(members = listOf(MemberEntry(Address.BROADCAST, "x"))).encode()
        assertNull(MembersPayload.decode(broadcast), "broadcast address as member")
        val nine = enc.copyOf().also { it[4] = 9 }
        assertNull(MembersPayload.decode(nine), "more than 8 members")
        assertNull(MembersPayload.decode(enc.copyOf().also { it[3] = 9 }), "capacity above 8")
        assertNull(MembersPayload.decode(enc.copyOf().also { it[3] = 1 }), "capacity below 2")
        assertFailsWith<IllegalArgumentException> {
            MembersPayload(1, true, 8, List(9) { MemberEntry(Address(it + 1), "m") }).encode()
        }
    }

    @Test
    fun heartbeatAndAckRoundTripAndMalformed() {
        val h = HeartbeatPayload(0x1234, 0xFEDC)
        assertEquals(h, HeartbeatPayload.decode(h.encode()))
        assertNull(HeartbeatPayload.decode(h.encode().copyOf(3)))
        assertNull(HeartbeatPayload.decode(h.encode() + 0))
        val a = AckPayload(0xFFFF, 72, 0xA5)
        assertEquals(a, AckPayload.decode(a.encode()))
        assertNull(AckPayload.decode(a.encode().copyOf(3)))
        assertNull(AckPayload.decode(a.encode() + 0))
    }

    @Test
    fun fragmentRoundTripAndMalformed() {
        val rnd = Random(4)
        val withRecipients = FragmentPayload(7, 74, listOf(Address(1), Address(0x8000)), rnd.nextBytes(56))
        assertEquals(withRecipients, FragmentPayload.decode(withRecipients.encode(), hasRecipients = true))
        val plain = FragmentPayload(0, 1, null, ByteArray(0))
        assertEquals(plain, FragmentPayload.decode(plain.encode(), hasRecipients = false))
        assertNull(FragmentPayload.decode(byteArrayOf(1, 1), hasRecipients = false), "index >= count")
        assertNull(FragmentPayload.decode(byteArrayOf(0, 75), hasRecipients = false), "too many fragments")
        assertNull(FragmentPayload.decode(byteArrayOf(0, 0), hasRecipients = false), "zero fragments")
        assertNull(FragmentPayload.decode(byteArrayOf(0, 1, 2, 0, 1), hasRecipients = true), "truncated list")
        assertNull(FragmentPayload.decode(byteArrayOf(0, 1, 8), hasRecipients = true), "more than 7 recipients")
        assertNull(FragmentPayload.decode(byteArrayOf(0, 1) + ByteArray(57), hasRecipients = false), "chunk > 56")
    }

    private fun withValidCrc(bytes: ByteArray, edit: (ByteArray) -> Unit): ByteArray {
        val copy = bytes.copyOf()
        edit(copy)
        val crc = dev.sonolink.core.fec.Crc16.compute(copy, 0, copy.size - 2)
        copy[copy.size - 2] = (crc ushr 8).toByte()
        copy[copy.size - 1] = crc.toByte()
        return copy
    }
}
