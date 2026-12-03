package dev.sonolink.check.net

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.util.Address
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetMessagesTest {
    private val samples: List<NetMessage> = listOf(
        NetMessage.Start(
            0xBEEF, -1234567890123L, Variants(doubling = false, jackOnAnything = true, handSize = 7),
            listOf(Address(0x0102), Address(0xFFFE), Address(1)),
        ),
        NetMessage.Start(1, 42L, Variants(), listOf(Address(7), Address(8))),
        NetMessage.Entry(3, 0, 0xFFFF, LogEntry.ByPlayer(Move.Play(listOf(Card(5))))),
        NetMessage.Entry(3, 65535, 0x1234, LogEntry.ByPlayer(Move.Draw)),
        NetMessage.Entry(
            3, 17, 0xABCD,
            LogEntry.ByPlayer(Move.Play(listOf(Card(10), Card(23)), command = Suit.CLUBS, check = true)),
        ),
        NetMessage.Entry(9, 4, 0, LogEntry.Out(2)),
        NetMessage.SyncRequest(9, 0, needStart = true),
        NetMessage.SyncRequest(9, 300, needStart = false),
        NetMessage.Log(9, 0, emptyList()),
        NetMessage.Log(
            9, 12,
            listOf(
                LogEntry.ByPlayer(Move.Draw),
                LogEntry.Out(1),
                LogEntry.ByPlayer(Move.Play(listOf(Card(52), Card(53)), check = true)),
            ),
        ),
        NetMessage.Status(0xFFFF, 120, 0x0F0F),
    )

    @Test
    fun everyTypeRoundTrips() {
        for (m in samples) assertEquals(m, NetCodec.decode(NetCodec.encode(m)), "round trip of $m")
    }

    @Test
    fun typeByteFirst() {
        val types = samples.map { NetCodec.encode(it)[0].toInt() }.toSet()
        assertEquals(setOf(1, 2, 3, 4, 5), types)
    }

    @Test
    fun singleCardEntryIsNineBytes() {
        val bytes = NetCodec.encode(NetMessage.Entry(1, 2, 3, LogEntry.ByPlayer(Move.Play(listOf(Card(0))))))
        assertEquals(9, bytes.size)
        assertEquals(8, NetCodec.encode(NetMessage.Entry(1, 2, 3, LogEntry.ByPlayer(Move.Draw))).size)
        assertEquals(7, NetCodec.encode(NetMessage.Status(1, 2, 3)).size)
    }

    @Test
    fun truncatedInputIsRejected() {
        for (m in samples) {
            val bytes = NetCodec.encode(m)
            for (len in 0 until bytes.size) {
                // A LOG with zero entries truncated to 5 bytes is still incomplete (count byte missing).
                assertNull(NetCodec.decode(bytes.copyOf(len)), "truncated to $len: $m")
            }
        }
    }

    @Test
    fun trailingBytesAreRejected() {
        for (m in samples) {
            assertNull(NetCodec.decode(NetCodec.encode(m) + 0), "trailing byte: $m")
        }
    }

    @Test
    fun unknownTypeAndBadFieldsAreRejected() {
        assertNull(NetCodec.decode(byteArrayOf(0, 0, 1, 0, 0, 0, 0)))
        assertNull(NetCodec.decode(byteArrayOf(6, 0, 1, 0, 0, 0, 0)))
        assertNull(NetCodec.decode(byteArrayOf(0x82.toByte(), 0, 1, 0, 0, 0, 0)))
        // Entry with a card code out of range.
        assertNull(NetCodec.decode(byteArrayOf(2, 0, 1, 0, 0, 0, 0, 1, 60)))
        // SyncRequest with needStart = 2.
        assertNull(NetCodec.decode(byteArrayOf(3, 0, 1, 0, 0, 2)))
        // Start with one player, and with a duplicate address.
        val start = NetCodec.encode(NetMessage.Start(1, 1L, Variants(), listOf(Address(5), Address(6))))
        val onePlayer = start.copyOf(start.size - 2).also { it[13] = 1 }
        assertNull(NetCodec.decode(onePlayer))
        val dup = start.copyOf().also { it[16] = 0; it[17] = 5 }
        assertNull(NetCodec.decode(dup))
        // Start with broadcast address as a player.
        val bcast = start.copyOf().also { it[16] = 0xFF.toByte(); it[17] = 0xFF.toByte() }
        assertNull(NetCodec.decode(bcast))
    }

    @Test
    fun randomBytesNeverThrow() {
        val seed = 20L
        val rnd = Random(seed)
        repeat(20_000) {
            val bytes = ByteArray(rnd.nextInt(0, 40)) { rnd.nextInt().toByte() }
            if (bytes.isNotEmpty()) bytes[0] = rnd.nextInt(0, 7).toByte()
            NetCodec.decode(bytes)?.let { m -> assertEquals(m, NetCodec.decode(NetCodec.encode(m)), "seed $seed") }
        }
    }
}
