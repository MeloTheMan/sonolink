package dev.sonolink.check.net

import dev.sonolink.check.log.MoveCodec
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.ByteReader
import dev.sonolink.core.util.ByteWriter

/**
 * Multiplayer messages, carried as the payload of `Session.broadcast` / `send` (design section 7.1). Byte 0 is
 * the type, every field is big-endian. Every message names its [gameId], so a new game in the same session never
 * mixes with an old one.
 */
sealed interface NetMessage {
    /** 16-bit id of the game the message belongs to. */
    val gameId: Int

    /** `START` (1): the host deals; seat i is played by [players]`[i]`. */
    data class Start(override val gameId: Int, val seed: Long, val variants: Variants, val players: List<Address>) :
        NetMessage {
        init {
            require(players.size in CheckRules.MIN_PLAYERS..CheckRules.MAX_PLAYERS) { "bad player count" }
        }
    }

    /** `ENTRY` (2): log entry number [index] (0-based); [hashAfter] is the log hash once it is appended. */
    data class Entry(override val gameId: Int, val index: Int, val hashAfter: Int, val entry: LogEntry) : NetMessage

    /** `SYNC_REQUEST` (3): "send me the entries from [fromIndex]", and the `START` too when [needStart]. */
    data class SyncRequest(override val gameId: Int, val fromIndex: Int, val needStart: Boolean) : NetMessage

    /** `LOG` (4): entries [fromIndex] .. fromIndex + entries.size - 1 of the sender's log. */
    data class Log(override val gameId: Int, val fromIndex: Int, val entries: List<LogEntry>) : NetMessage {
        init {
            require(entries.size <= MAX_LOG_ENTRIES) { "at most $MAX_LOG_ENTRIES entries per LOG" }
        }
    }

    /** `STATUS` (5): the host's log [length] and [hash]; an unacknowledged hint. */
    data class Status(override val gameId: Int, val length: Int, val hash: Int) : NetMessage

    /** Constants. */
    companion object {
        /** Largest number of entries in one [Log] message (the count is one byte). */
        const val MAX_LOG_ENTRIES: Int = 255
    }
}

/** Encoder and decoder of [NetMessage]. [decode] never throws on untrusted bytes. */
object NetCodec {
    const val START: Int = 1
    const val ENTRY: Int = 2
    const val SYNC_REQUEST: Int = 3
    const val LOG: Int = 4
    const val STATUS: Int = 5

    /** Wire bytes of [message]. */
    fun encode(message: NetMessage): ByteArray {
        val w = ByteWriter()
        when (message) {
            is NetMessage.Start -> {
                w.u8(START).u16(message.gameId).i64(message.seed).bytes(message.variants.encode())
                w.u8(message.players.size)
                message.players.forEach { w.u16(it.value) }
            }
            is NetMessage.Entry ->
                w.u8(ENTRY).u16(message.gameId).u16(message.index).u16(message.hashAfter)
                    .bytes(MoveCodec.encode(message.entry))
            is NetMessage.SyncRequest ->
                w.u8(SYNC_REQUEST).u16(message.gameId).u16(message.fromIndex).u8(if (message.needStart) 1 else 0)
            is NetMessage.Log -> {
                w.u8(LOG).u16(message.gameId).u16(message.fromIndex).u8(message.entries.size)
                for (e in message.entries) {
                    val bytes = MoveCodec.encode(e)
                    w.u8(bytes.size).bytes(bytes)
                }
            }
            is NetMessage.Status -> w.u8(STATUS).u16(message.gameId).u16(message.length).u16(message.hash)
        }
        return w.toByteArray()
    }

    /** The message in [bytes], or null when they are truncated, too long, of an unknown type or malformed. */
    fun decode(bytes: ByteArray): NetMessage? {
        val r = ByteReader(bytes)
        val msg = when (r.u8()) {
            START -> decodeStart(r)
            ENTRY -> {
                val gameId = r.u16() ?: return null
                val index = r.u16() ?: return null
                val hash = r.u16() ?: return null
                val entry = MoveCodec.decode(r.bytes(r.remaining) ?: return null) ?: return null
                NetMessage.Entry(gameId, index, hash, entry)
            }
            SYNC_REQUEST -> {
                val gameId = r.u16() ?: return null
                val from = r.u16() ?: return null
                val needStart = when (r.u8()) {
                    0 -> false
                    1 -> true
                    else -> return null
                }
                NetMessage.SyncRequest(gameId, from, needStart)
            }
            LOG -> decodeLog(r)
            STATUS -> NetMessage.Status(r.u16() ?: return null, r.u16() ?: return null, r.u16() ?: return null)
            else -> null
        } ?: return null
        return if (r.remaining == 0) msg else null
    }

    private fun decodeStart(r: ByteReader): NetMessage? {
        val gameId = r.u16() ?: return null
        val seed = r.i64() ?: return null
        val variants = Variants.decode(r.bytes(Variants.ENCODED_SIZE) ?: return null) ?: return null
        val count = r.u8() ?: return null
        if (count !in CheckRules.MIN_PLAYERS..CheckRules.MAX_PLAYERS) return null
        val players = ArrayList<Address>(count)
        repeat(count) {
            val a = r.u16() ?: return null
            if (a !in Address.MIN_UNICAST..Address.MAX_UNICAST) return null
            players += Address(a)
        }
        if (players.toSet().size != count) return null
        return NetMessage.Start(gameId, seed, variants, players)
    }

    private fun decodeLog(r: ByteReader): NetMessage? {
        val gameId = r.u16() ?: return null
        val from = r.u16() ?: return null
        val count = r.u8() ?: return null
        val entries = ArrayList<LogEntry>(count)
        repeat(count) {
            val len = r.u8() ?: return null
            entries += MoveCodec.decode(r.bytes(len) ?: return null) ?: return null
        }
        return NetMessage.Log(gameId, from, entries)
    }
}
