package dev.sonolink.core.fec

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class CrcTest {
    private val check = "123456789".encodeToByteArray()

    @Test
    fun standardCheckValues() {
        assertEquals(0xF4, Crc8.compute(check))
        assertEquals(0x29B1, Crc16.compute(check))
    }

    @Test
    fun emptyAndOffsets() {
        assertEquals(0, Crc8.compute(ByteArray(0)))
        assertEquals(0xFFFF, Crc16.compute(ByteArray(0)))
        val padded = byteArrayOf(9, 9) + check + byteArrayOf(9)
        assertEquals(0xF4, Crc8.compute(padded, 2, 9))
        assertEquals(0x29B1, Crc16.compute(padded, 2, 9))
    }

    @Test
    fun singleBitFlipChangesCrc() {
        for (bit in 0 until check.size * 8) {
            val copy = check.copyOf()
            copy[bit / 8] = (copy[bit / 8].toInt() xor (1 shl (bit % 8))).toByte()
            assertNotEquals(0xF4, Crc8.compute(copy), "bit=$bit")
            assertNotEquals(0x29B1, Crc16.compute(copy), "bit=$bit")
        }
    }
}
