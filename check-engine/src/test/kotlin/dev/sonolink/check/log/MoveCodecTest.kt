package dev.sonolink.check.log

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MoveCodecTest {
    private fun roundTrip(entry: LogEntry): ByteArray {
        val bytes = MoveCodec.encode(entry)
        assertEquals(entry, MoveCodec.decode(bytes))
        return bytes
    }

    @Test
    fun everyMoveShapeRoundTrips() {
        assertContentEquals(byteArrayOf(0), roundTrip(LogEntry.ByPlayer(Move.Draw)))
        assertContentEquals(byteArrayOf(0x80.toByte(), 3), roundTrip(LogEntry.Out(3)))
        for (code in 0 until 54) {
            for (check in listOf(false, true)) {
                val bytes = roundTrip(LogEntry.ByPlayer(Move.Play(listOf(Card(code)), check = check)))
                assertEquals(2, bytes.size)
            }
        }
        for (suit in Suit.entries) {
            val jacks = Move.Play(listOf(Card.of(11, Suit.HEARTS), Card.of(11, Suit.CLUBS)), command = suit)
            assertEquals(3, roundTrip(LogEntry.ByPlayer(jacks)).size)
            roundTrip(LogEntry.ByPlayer(jacks.copy(check = true)))
        }
        val four = Move.Play(Suit.entries.map { Card.of(7, it) }, check = true)
        assertContentEquals(byteArrayOf(0x0C, 6, 19, 32, 45), roundTrip(LogEntry.ByPlayer(four)))
        roundTrip(LogEntry.ByPlayer(Move.Play(listOf(Card.JOKER_2, Card.JOKER_1))))
    }

    @Test
    fun headerBitsFollowTheSpec() {
        val play = Move.Play(listOf(Card.of(11, Suit.SPADES)), command = Suit.CLUBS, check = true)
        // count 1 | check 0x08 | hasCommand 0x10 | clubs (3) << 5
        assertEquals(0x01 or 0x08 or 0x10 or (3 shl 5), MoveCodec.encode(LogEntry.ByPlayer(play))[0].toInt() and 0xFF)
    }

    @Test
    fun malformedBytesDecodeToNull() {
        val bad = listOf(
            byteArrayOf(),
            byteArrayOf(0, 0), // Draw with a trailing byte
            byteArrayOf(0x08), // Draw with CHECK
            byteArrayOf(0x01), // one card announced, none present
            byteArrayOf(0x02, 1), // two cards announced, one present
            byteArrayOf(0x01, 1, 2), // trailing byte
            byteArrayOf(0x01, 54), // bad card code
            byteArrayOf(0x01, -1), // bad card code (255)
            byteArrayOf(0x05, 1, 2, 3, 4, 5), // five cards
            byteArrayOf(0x21, 1), // suit bits without the command bit
            byteArrayOf(0x80.toByte()), // Out without seat
            byteArrayOf(0x80.toByte(), 6), // Out with a seat past the table
            byteArrayOf(0x80.toByte(), 1, 2), // Out with a trailing byte
            byteArrayOf(0x81.toByte(), 1), // unknown high-bit entry
        )
        for (bytes in bad) assertNull(MoveCodec.decode(bytes), bytes.joinToString())
    }

    @Test
    fun crc16IsCcittFalse() {
        // Standard check value of CRC-16/CCITT-FALSE for "123456789".
        assertEquals(0x29B1, LogHash.crc16(0xFFFF, "123456789".toByteArray()))
    }
}
