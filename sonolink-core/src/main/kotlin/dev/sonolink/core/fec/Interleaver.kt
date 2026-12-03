package dev.sonolink.core.fec

/**
 * "Symbol spread" block interleaver of `N = bitsPerSymbol · symbols` coded bits.
 *
 * Coded bit `i` goes to symbol `i mod symbols`, slot `i div symbols`, that is output position
 * `(i mod symbols) · bitsPerSymbol + i div symbols`. Consecutive coded bits land in different symbols, so a lost
 * symbol costs isolated bits only, which the Viterbi decoder corrects.
 */
public object Interleaver {
    /** Output position of coded bit [i]. */
    public fun position(i: Int, symbols: Int, bitsPerSymbol: Int = 8): Int {
        require(i in 0 until symbols * bitsPerSymbol) { "Bit index out of range" }
        return (i % symbols) * bitsPerSymbol + i / symbols
    }

    /** Interleaves hard bits (one bit per byte, 0 or 1); `bits.size` must equal `symbols · bitsPerSymbol`. */
    public fun interleave(bits: ByteArray, symbols: Int, bitsPerSymbol: Int = 8): ByteArray {
        require(bits.size == symbols * bitsPerSymbol) { "Expected ${symbols * bitsPerSymbol} bits, got ${bits.size}" }
        val out = ByteArray(bits.size)
        for (i in bits.indices) out[position(i, symbols, bitsPerSymbol)] = bits[i]
        return out
    }

    /** Inverse of [interleave] for hard bits. */
    public fun deinterleave(bits: ByteArray, symbols: Int, bitsPerSymbol: Int = 8): ByteArray {
        require(bits.size == symbols * bitsPerSymbol) { "Expected ${symbols * bitsPerSymbol} bits, got ${bits.size}" }
        val out = ByteArray(bits.size)
        for (i in bits.indices) out[i] = bits[position(i, symbols, bitsPerSymbol)]
        return out
    }

    /** Inverse of [interleave] for soft values. */
    public fun deinterleave(soft: FloatArray, symbols: Int, bitsPerSymbol: Int = 8): FloatArray {
        require(soft.size == symbols * bitsPerSymbol) { "Expected ${symbols * bitsPerSymbol} values, got ${soft.size}" }
        val out = FloatArray(soft.size)
        for (i in soft.indices) out[i] = soft[position(i, symbols, bitsPerSymbol)]
        return out
    }
}
