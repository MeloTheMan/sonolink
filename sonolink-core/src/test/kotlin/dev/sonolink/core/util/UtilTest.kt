package dev.sonolink.core.util

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UtilTest {
    @Test
    fun bigEndianRoundTrip() {
        val buf = ByteArray(15)
        buf.putU8(0, 0xAB)
        buf.putU16(1, 0xBEEF)
        buf.putI32(3, 0x01020304)
        buf.putI64(7, -2L)
        assertEquals(0xAB, buf.u8(0))
        assertEquals(0xBEEF, buf.u16(1))
        assertEquals(0x01, buf.u8(3))
        assertEquals(0x01020304, buf.i32(3))
        assertEquals(-2L, buf.i64(7))
    }

    @Test
    fun writerAndReaderAgree() {
        val bytes = ByteWriter(1).u8(7).u16(0x1234).i32(-5).i64(Long.MAX_VALUE).bytes(byteArrayOf(9, 8)).toByteArray()
        assertEquals(1 + 2 + 4 + 8 + 2, bytes.size)
        assertContentEquals(byteArrayOf(7, 0x12, 0x34), bytes.copyOf(3))
        val r = ByteReader(bytes)
        assertEquals(7, r.u8())
        assertEquals(0x1234, r.u16())
        assertEquals(-5, r.i32())
        assertEquals(Long.MAX_VALUE, r.i64())
        assertContentEquals(byteArrayOf(9, 8), r.bytes(2))
        assertEquals(0, r.remaining)
        assertNull(r.u8())
        assertNull(r.u16())
        assertNull(r.bytes(1))
        assertNull(ByteReader(byteArrayOf(1)).bytes(-1))
    }

    @Test
    fun addressRangesAndFormatting() {
        assertTrue(Address.BROADCAST.isBroadcast)
        assertFalse(Address.BROADCAST.isUnicast)
        assertFalse(Address.INVALID.isUnicast)
        assertTrue(Address(0x1A2B).isUnicast)
        assertEquals("0x1A2B", Address(0x1A2B).toString())
        assertEquals("0x00FF", SessionId(0xFF).toString())
        assertFailsWith<IllegalArgumentException> { Address(0x10000) }
        assertFailsWith<IllegalArgumentException> { SessionId(-1) }
    }

    @Test
    fun clockFollowsVirtualTime() = runTest {
        val clock = Clock { testScheduler.currentTime }
        val start = clock.nowMs()
        delay(1_500)
        assertEquals(1_500, clock.nowMs() - start)
    }
}
