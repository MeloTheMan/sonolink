package dev.sonolink.check.log

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move

/**
 * Wire form of a log entry (design section 4).
 *
 * Byte 0: bits 0-2 card count (0 = Draw), bit 3 CHECK, bit 4 has command, bits 5-6 command suit, bit 7 clear;
 * then one byte per card code. An `Out` entry is `0x80, seat`.
 */
object MoveCodec {
    private const val COUNT_MASK = 0x07
    private const val CHECK_BIT = 0x08
    private const val COMMAND_BIT = 0x10
    private const val SUIT_SHIFT = 5
    private const val SUIT_MASK = 0x60
    private const val OUT_MARKER = 0x80

    /** Encoded bytes of [entry]. */
    fun encode(entry: LogEntry): ByteArray = when (entry) {
        is LogEntry.Out -> byteArrayOf(OUT_MARKER.toByte(), entry.seat.toByte())
        is LogEntry.ByPlayer -> when (val move = entry.move) {
            Move.Draw -> byteArrayOf(0)
            is Move.Play -> {
                require(move.cards.size in 1..CheckRules.MAX_CARDS_PER_PLAY) { "bad card count ${move.cards.size}" }
                var head = move.cards.size
                if (move.check) head = head or CHECK_BIT
                move.command?.let { head = head or COMMAND_BIT or (it.ordinal shl SUIT_SHIFT) }
                ByteArray(1 + move.cards.size).also { out ->
                    out[0] = head.toByte()
                    move.cards.forEachIndexed { i, card -> out[1 + i] = card.code.toByte() }
                }
            }
        }
    }

    /** Decodes exactly one entry spanning all of [bytes]; null on any malformed input. */
    fun decode(bytes: ByteArray): LogEntry? {
        if (bytes.isEmpty()) return null
        val head = bytes[0].toInt() and 0xFF
        if (head == OUT_MARKER) {
            if (bytes.size != 2) return null
            val seat = bytes[1].toInt() and 0xFF
            return if (seat < CheckRules.MAX_PLAYERS) LogEntry.Out(seat) else null
        }
        if (head and OUT_MARKER != 0) return null
        val count = head and COUNT_MASK
        val hasCommand = head and COMMAND_BIT != 0
        if (!hasCommand && head and SUIT_MASK != 0) return null
        if (count == 0) {
            return if (head == 0 && bytes.size == 1) LogEntry.ByPlayer(Move.Draw) else null
        }
        if (count > CheckRules.MAX_CARDS_PER_PLAY || bytes.size != 1 + count) return null
        val cards = ArrayList<Card>(count)
        for (i in 1..count) cards += Card.fromCodeOrNull(bytes[i].toInt() and 0xFF) ?: return null
        val command = if (hasCommand) Suit.entries[(head and SUIT_MASK) ushr SUIT_SHIFT] else null
        return LogEntry.ByPlayer(Move.Play(cards, command, check = head and CHECK_BIT != 0))
    }
}

/** Chained 16-bit hash of a log: `h0 = 0xFFFF`, `h(n) = CRC-16(start = h(n-1), bytes of entry n)`. */
object LogHash {
    /** Hash of the empty log. */
    const val INITIAL: Int = 0xFFFF

    /** Hash after appending [entryBytes] to a log whose hash is [previous]. */
    fun next(previous: Int, entryBytes: ByteArray): Int = crc16(previous, entryBytes)

    /** Hash after appending [entry]. */
    fun next(previous: Int, entry: LogEntry): Int = next(previous, MoveCodec.encode(entry))

    /** CRC-16/CCITT (polynomial 0x1021, no reflection) of [bytes], starting from [start]. */
    fun crc16(start: Int, bytes: ByteArray): Int {
        var crc = start and 0xFFFF
        for (b in bytes) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            repeat(8) {
                crc = if (crc and 0x8000 != 0) (crc shl 1) xor 0x1021 else crc shl 1
                crc = crc and 0xFFFF
            }
        }
        return crc
    }
}
