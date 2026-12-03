package dev.sonolink.sonoclip.domain

import dev.sonolink.sonoclip.domain.ClipCodec.EncodeResult
import java.util.zip.Deflater
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipCodecTest {
    private fun encoded(text: String, sensitive: Boolean = false): EncodeResult.Encoded =
        assertIs<EncodeResult.Encoded>(ClipCodec.encode(text, sensitive))

    private fun randomText(length: Int, seed: Long): String {
        val random = Random(seed)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
    }

    private fun rawDeflate(data: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION, true)
        d.setInput(data)
        d.finish()
        val buf = ByteArray(data.size + 64)
        val n = d.deflate(buf)
        d.end()
        return buf.copyOf(n)
    }

    @Test
    fun shortTextRoundTripsUncompressed() {
        val e = encoded("hi")
        assertFalse(e.compressed)
        assertEquals(listOf<Byte>(1, 0, 'h'.code.toByte(), 'i'.code.toByte()), e.bytes.toList())
        assertEquals(ClipPayload("hi", false), ClipCodec.decode(e.bytes))
    }

    @Test
    fun longRepetitiveTextIsCompressed() {
        val text = "https://example.com/some/long/path?query=value ".repeat(150)
        val e = encoded(text)
        assertTrue(e.compressed)
        assertEquals(0x01, e.bytes[1].toInt())
        assertTrue(e.bytes.size < text.length / 10, "size ${e.bytes.size}")
        assertEquals(ClipPayload(text, false), ClipCodec.decode(e.bytes))
    }

    @Test
    fun compressionIsChosenOnlyWhenSmaller() {
        for (seed in 1L..20L) {
            val text = randomText(12, seed)
            val e = encoded(text)
            assertFalse(e.compressed, "seed $seed")
            assertEquals(2 + text.length, e.bytes.size, "seed $seed")
            assertEquals(text, ClipCodec.decode(e.bytes)?.text, "seed $seed")
        }
    }

    @Test
    fun unicodeAndEmptyTextsRoundTrip() {
        for (text in listOf("", "Café au lait", "Ndolè 🍲 Yaoundé", "日本語のテキスト".repeat(30))) {
            assertEquals(ClipPayload(text, false), ClipCodec.decode(encoded(text).bytes), text.take(10))
        }
    }

    @Test
    fun sensitiveFlagRoundTrips() {
        val e = encoded("hunter2", sensitive = true)
        assertEquals(0x02, e.bytes[1].toInt())
        assertEquals(ClipPayload("hunter2", true), ClipCodec.decode(e.bytes))
        val long = "password ".repeat(100)
        val c = encoded(long, sensitive = true)
        assertEquals(0x03, c.bytes[1].toInt())
        assertEquals(ClipPayload(long, true), ClipCodec.decode(c.bytes))
    }

    @Test
    fun limitsAreEnforced() {
        assertEquals(EncodeResult.TooLarge(ClipCodec.Limit.CHARACTERS), ClipCodec.encode("a".repeat(10_001), false))
        // 10,000 compressible characters fit.
        assertEquals("a".repeat(10_000), ClipCodec.decode(encoded("a".repeat(10_000)).bytes)?.text)
        // 2,100 incompressible characters do not fit in 2,048 bytes.
        assertEquals(
            EncodeResult.TooLarge(ClipCodec.Limit.ENCODED_BYTES),
            ClipCodec.encode(randomText(3_000, 7), false),
        )
        val fits = randomText(2_000, 7)
        val e = encoded(fits)
        assertTrue(e.bytes.size <= ClipCodec.MAX_ENCODED_BYTES)
        assertEquals(fits, ClipCodec.decode(e.bytes)?.text)
    }

    @Test
    fun badVersionReservedFlagsAndTruncationAreRejected() {
        val good = encoded("hello there").bytes
        assertNull(ClipCodec.decode(ByteArray(0)))
        assertNull(ClipCodec.decode(byteArrayOf(1)))
        assertNull(ClipCodec.decode(good.copyOf().also { it[0] = 2 }))
        assertNull(ClipCodec.decode(good.copyOf().also { it[0] = 0 }))
        assertNull(ClipCodec.decode(good.copyOf().also { it[1] = 0x04 }))
        assertNull(ClipCodec.decode(good.copyOf().also { it[1] = 0x80.toByte() }))
        assertNull(ClipCodec.decode(byteArrayOf(1, 0, 0xC3.toByte())), "truncated UTF-8")
    }

    @Test
    fun corruptDeflateIsRejected() {
        val c = encoded("compress me please, ".repeat(40)).bytes
        assertTrue(c[1].toInt() and 1 == 1)
        assertNull(ClipCodec.decode(c.copyOf(c.size / 2)), "truncated stream")
        assertNull(ClipCodec.decode(byteArrayOf(1, 1, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())), "bad block type")
        assertNull(ClipCodec.decode(byteArrayOf(1, 1)), "empty stream")
        // Random garbage marked as compressed never throws.
        for (seed in 1L..200L) {
            val junk = Random(seed).nextBytes(1 + Random(seed).nextInt(64))
            val r = runCatching { ClipCodec.decode(byteArrayOf(1, 1) + junk) }
            assertTrue(r.isSuccess, "seed $seed threw ${r.exceptionOrNull()}")
        }
    }

    @Test
    fun inflateBombIsStopped() {
        val bomb = rawDeflate(ByteArray(1_000_000) { 'a'.code.toByte() })
        assertTrue(bomb.size < ClipCodec.MAX_ENCODED_BYTES, "bomb is ${bomb.size} B")
        assertNull(ClipCodec.decode(byteArrayOf(1, 1) + bomb))
        // Over 10,000 characters but under the byte guard: still rejected.
        assertNull(ClipCodec.decode(byteArrayOf(1, 1) + rawDeflate(ByteArray(12_000) { 'b'.code.toByte() })))
    }
}
