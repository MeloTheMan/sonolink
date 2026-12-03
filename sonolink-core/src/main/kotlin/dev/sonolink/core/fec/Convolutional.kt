package dev.sonolink.core.fec

/**
 * Rate-1/2 convolutional code, constraint length K = 7, generators 171 and 133 (octal), zero-terminated with
 * [TAIL_BITS] zero bits. Bits are taken from bytes MSB first. Coded bits are one bit per byte (0 or 1), two per
 * input bit: first generator 171, then 133.
 */
public object ConvolutionalCode {
    /** Constraint length. */
    public const val K: Int = 7

    /** Zero bits appended to terminate the trellis in state 0. */
    public const val TAIL_BITS: Int = K - 1

    internal const val G1: Int = 0b1111001 // 171 octal
    internal const val G2: Int = 0b1011011 // 133 octal
    internal const val STATES: Int = 1 shl (K - 1)

    /** Number of coded bits produced for [bytes] input bytes, tail included: `16 · bytes + 12`. */
    public fun codedBits(bytes: Int): Int = 2 * (8 * bytes + TAIL_BITS)

    /** Encodes [data] into `codedBits(data.size)` hard bits. */
    public fun encode(data: ByteArray): ByteArray {
        val out = ByteArray(codedBits(data.size))
        var state = 0
        var o = 0
        val total = 8 * data.size + TAIL_BITS
        for (i in 0 until total) {
            val bit = if (i < 8 * data.size) (data[i / 8].toInt() ushr (7 - i % 8)) and 1 else 0
            val reg = (state shl 1) or bit
            out[o++] = parity(reg and G1).toByte()
            out[o++] = parity(reg and G2).toByte()
            state = reg and (STATES - 1)
        }
        return out
    }

    internal fun parity(x: Int): Int = Integer.bitCount(x) and 1
}

/**
 * Soft-decision Viterbi decoder for [ConvolutionalCode]: 64 states, full traceback over the block, trellis
 * terminated in state 0.
 *
 * Soft input convention: a positive value means bit 1, negative means bit 0, 0 means erased (no information).
 * The decoder is a pure function; malformed sizes give `null`.
 */
public object Viterbi {
    // For each (state, input bit): the two expected coded bits packed as (g1 << 1) | g2.
    private val outputs = IntArray(ConvolutionalCode.STATES * 2) { idx ->
        val state = idx shr 1
        val bit = idx and 1
        val reg = (state shl 1) or bit
        (ConvolutionalCode.parity(reg and ConvolutionalCode.G1) shl 1) or
            ConvolutionalCode.parity(reg and ConvolutionalCode.G2)
    }

    /**
     * Decodes [byteCount] bytes from `ConvolutionalCode.codedBits(byteCount)` soft values starting at [offset] of
     * [soft]. Returns null if [soft] is too short or [byteCount] is not positive.
     */
    public fun decode(soft: FloatArray, byteCount: Int, offset: Int = 0): ByteArray? {
        if (byteCount <= 0) return null
        val steps = 8 * byteCount + ConvolutionalCode.TAIL_BITS
        if (offset < 0 || soft.size - offset < 2 * steps) return null
        val states = ConvolutionalCode.STATES
        var metric = DoubleArray(states) { if (it == 0) 0.0 else NEG_INF }
        var next = DoubleArray(states)
        // decisions[t * states + ns] = oldest bit of the predecessor state chosen for next state ns at step t.
        val decisions = ByteArray(steps * states)
        for (t in 0 until steps) {
            val s1 = soft[offset + 2 * t].toDouble()
            val s2 = soft[offset + 2 * t + 1].toDouble()
            // Branch gains for the four coded pairs 00, 01, 10, 11.
            val g00 = -s1 - s2
            val g01 = -s1 + s2
            val g10 = s1 - s2
            val g11 = s1 + s2
            for (ns in 0 until states) {
                val bit = ns and 1
                val p0 = ns ushr 1
                val p1 = p0 or (states shr 1)
                val m0 = metric[p0] + gain(outputs[(p0 shl 1) or bit], g00, g01, g10, g11)
                val m1 = metric[p1] + gain(outputs[(p1 shl 1) or bit], g00, g01, g10, g11)
                if (m1 > m0) {
                    next[ns] = m1
                    decisions[t * states + ns] = 1
                } else {
                    next[ns] = m0
                }
            }
            val tmp = metric
            metric = next
            next = tmp
        }
        val out = ByteArray(byteCount)
        var state = 0
        for (t in steps - 1 downTo 0) {
            val bit = state and 1
            if (t < 8 * byteCount && bit == 1) {
                out[t / 8] = (out[t / 8].toInt() or (1 shl (7 - t % 8))).toByte()
            }
            val x = decisions[t * states + state].toInt()
            state = (state ushr 1) or (x shl (ConvolutionalCode.K - 2))
        }
        return out
    }

    private fun gain(pair: Int, g00: Double, g01: Double, g10: Double, g11: Double): Double = when (pair) {
        0 -> g00
        1 -> g01
        2 -> g10
        else -> g11
    }

    private const val NEG_INF = -1e300
}

/** Gray code helpers for tone indices: neighbouring indices differ in exactly one bit. */
public object Gray {
    /** Gray code of [n]. */
    public fun encode(n: Int): Int = n xor (n ushr 1)

    /** Inverse of [encode]. */
    public fun decode(g: Int): Int {
        var n = g
        var shift = g ushr 1
        while (shift != 0) {
            n = n xor shift
            shift = shift ushr 1
        }
        return n
    }
}
