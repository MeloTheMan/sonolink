package dev.sonolink.sonoclip.domain

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** A clip as carried by a clip message: the text and whether Android marked it as sensitive. */
data class ClipPayload(val text: String, val sensitive: Boolean) {
    override fun toString(): String = "ClipPayload(${text.length} chars, sensitive=$sensitive)" // never the text
}

/**
 * Clip message codec (design §2):
 *
 * ```
 * offset 0  version (1)
 * offset 1  flags: bit 0 compressed (raw Deflate), bit 1 sensitive, bits 2-7 reserved (0)
 * offset 2  payload: UTF-8 text, raw Deflate of it when compressed
 * ```
 *
 * The text is compressed only when that makes the message smaller.
 */
object ClipCodec {
    /** Current message version. */
    const val VERSION: Int = 1

    /** Longest text, in characters (UTF-16 units). */
    const val MAX_CHARS: Int = 10_000

    /** Largest encoded message, in bytes. */
    const val MAX_ENCODED_BYTES: Int = 2_048

    /** Inflating stops past this many bytes (zip bomb guard): 10,000 characters are at most 30,000 UTF-8 bytes. */
    const val MAX_INFLATED_BYTES: Int = 40_000

    private const val HEADER_BYTES = 2
    private const val FLAG_COMPRESSED = 0x01
    private const val FLAG_SENSITIVE = 0x02
    private const val KNOWN_FLAGS = FLAG_COMPRESSED or FLAG_SENSITIVE

    /** Which limit a text exceeds. */
    enum class Limit(val value: Int) {
        /** More than [MAX_CHARS] characters. */
        CHARACTERS(MAX_CHARS),

        /** More than [MAX_ENCODED_BYTES] bytes once encoded. */
        ENCODED_BYTES(MAX_ENCODED_BYTES),
    }

    /** Result of [encode]. */
    sealed interface EncodeResult {
        /** The message bytes. */
        class Encoded(val bytes: ByteArray, val compressed: Boolean) : EncodeResult {
            override fun toString(): String = "Encoded(${bytes.size} B, compressed=$compressed)"
        }

        /** The text exceeds [limit]. */
        data class TooLarge(val limit: Limit) : EncodeResult
    }

    /** Encodes [text]; compressed when smaller. */
    fun encode(text: String, sensitive: Boolean): EncodeResult {
        if (text.length > MAX_CHARS) return EncodeResult.TooLarge(Limit.CHARACTERS)
        val raw = text.encodeToByteArray()
        val deflated = deflate(raw)
        val compressed = deflated.size < raw.size
        val payload = if (compressed) deflated else raw
        if (HEADER_BYTES + payload.size > MAX_ENCODED_BYTES) return EncodeResult.TooLarge(Limit.ENCODED_BYTES)
        val flags = (if (compressed) FLAG_COMPRESSED else 0) or (if (sensitive) FLAG_SENSITIVE else 0)
        val out = ByteArray(HEADER_BYTES + payload.size)
        out[0] = VERSION.toByte()
        out[1] = flags.toByte()
        payload.copyInto(out, HEADER_BYTES)
        return EncodeResult.Encoded(out, compressed)
    }

    /**
     * Decodes a received message, or returns null for an unknown version, reserved flags, a corrupt or oversized
     * Deflate stream, invalid UTF-8 or a text over [MAX_CHARS]. Never throws.
     */
    fun decode(bytes: ByteArray): ClipPayload? {
        if (bytes.size < HEADER_BYTES) return null
        if (bytes[0].toInt() and 0xFF != VERSION) return null
        val flags = bytes[1].toInt() and 0xFF
        if (flags and KNOWN_FLAGS.inv() != 0) return null
        val body = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        val raw = if (flags and FLAG_COMPRESSED != 0) inflate(body) ?: return null else body
        val text = strictUtf8(raw) ?: return null
        if (text.length > MAX_CHARS) return null
        return ClipPayload(text, sensitive = flags and FLAG_SENSITIVE != 0)
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        try {
            deflater.setInput(raw)
            deflater.finish()
            val out = ByteArrayOutputStream(raw.size / 2 + 16)
            val chunk = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(chunk)
                out.write(chunk, 0, n)
            }
            return out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(body: ByteArray): ByteArray? {
        val inflater = Inflater(true)
        try {
            // Raw Deflate ("nowrap") may need one extra dummy input byte to report the end of the stream.
            inflater.setInput(body + 0)
            val out = ByteArrayOutputStream(body.size * 3)
            val chunk = ByteArray(1024)
            while (!inflater.finished()) {
                val n = inflater.inflate(chunk)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null // truncated
                out.write(chunk, 0, n)
                if (out.size() > MAX_INFLATED_BYTES) return null
            }
            return out.toByteArray()
        } catch (e: DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
    }

    private fun strictUtf8(raw: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }
}
