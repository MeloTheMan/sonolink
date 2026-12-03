package dev.sonolink.core.fec

/** CRC-8 with polynomial 0x07, initial value 0, no reflection, no final XOR (check value 0xF4). */
public object Crc8 {
    private val table = IntArray(256) { i ->
        var c = i
        repeat(8) { c = if (c and 0x80 != 0) ((c shl 1) xor 0x07) and 0xFF else (c shl 1) and 0xFF }
        c
    }

    /** CRC-8 of `data[offset until offset + length]`, in 0..255. */
    public fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0
        for (i in offset until offset + length) crc = table[crc xor (data[i].toInt() and 0xFF)]
        return crc
    }
}

/** CRC-16/CCITT-FALSE: polynomial 0x1021, initial value 0xFFFF, no reflection, no final XOR (check 0x29B1). */
public object Crc16 {
    private val table = IntArray(256) { i ->
        var c = i shl 8
        repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x1021) and 0xFFFF else (c shl 1) and 0xFFFF }
        c
    }

    /** CRC-16 of `data[offset until offset + length]`, in 0..65535. */
    public fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0xFFFF
        for (i in offset until offset + length) {
            crc = ((crc shl 8) and 0xFFFF) xor table[((crc ushr 8) xor (data[i].toInt() and 0xFF)) and 0xFF]
        }
        return crc
    }
}
