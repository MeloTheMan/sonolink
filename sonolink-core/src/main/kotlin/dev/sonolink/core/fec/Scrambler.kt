package dev.sonolink.core.fec

/**
 * PN9 scrambler (x⁹ + x⁵ + 1, seed 0x1FF). XORs data bytes with a fixed pseudo-random sequence so that runs of
 * equal bytes do not turn into runs of the same tone. Scrambling twice restores the input.
 */
public object Scrambler {
    /** Sequence period in bits. */
    public const val PERIOD_BITS: Int = 511

    /** The first [length] bytes of the PN9 sequence, bits packed MSB first. */
    public fun sequence(length: Int): ByteArray {
        val out = ByteArray(length)
        var reg = 0x1FF
        for (i in 0 until length) {
            var byte = 0
            repeat(8) {
                val bit = reg and 1
                byte = (byte shl 1) or bit
                val feedback = (reg xor (reg ushr 5)) and 1
                reg = (reg ushr 1) or (feedback shl 8)
            }
            out[i] = byte.toByte()
        }
        return out
    }

    /** A new array: [data] XOR the PN9 sequence. Its own inverse. */
    public fun scramble(data: ByteArray): ByteArray {
        val seq = sequence(data.size)
        return ByteArray(data.size) { (data[it].toInt() xor seq[it].toInt()).toByte() }
    }
}
