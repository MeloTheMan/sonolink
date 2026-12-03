package dev.sonolink.core.phy

import dev.sonolink.core.fec.ConvolutionalCode
import dev.sonolink.core.fec.Crc8
import dev.sonolink.core.fec.Gray
import dev.sonolink.core.fec.Interleaver
import dev.sonolink.core.fec.Scrambler
import dev.sonolink.core.fec.Viterbi

/**
 * Bit-level coding of the frame header and body (design §3.2), shared by the modulator and the demodulators.
 * Coded bits are one bit per byte, already interleaved and padded to whole symbols.
 */
internal object FrameCoding {
    private const val BPS = FrameFormat.BITS_PER_SYMBOL

    /** Interleaved coded bits of the header bytes `[length][crc]` (48 bits). */
    fun headerBits(header: ByteArray): ByteArray {
        val coded = ConvolutionalCode.encode(header).copyOf(FrameFormat.HEADER_SYMBOLS * BPS)
        return Interleaver.interleave(coded, FrameFormat.HEADER_SYMBOLS)
    }

    /** The two header bytes for a body of [length] bytes. */
    fun header(length: Int): ByteArray {
        val h = byteArrayOf(length.toByte(), 0)
        h[1] = Crc8.compute(h, 0, 1).toByte()
        return h
    }

    /** Interleaved coded bits of the scrambled body. */
    fun bodyBits(data: ByteArray): ByteArray {
        val symbols = FrameFormat.bodySymbols(data.size)
        val coded = ConvolutionalCode.encode(Scrambler.scramble(data)).copyOf(symbols * BPS)
        return Interleaver.interleave(coded, symbols)
    }

    /** Tone index (0..15) of group [group] (0 or 1) in symbol [symbol] of interleaved [bits]. */
    fun toneOf(bits: ByteArray, symbol: Int, group: Int): Int {
        var v = 0
        val base = symbol * BPS + group * 4
        for (j in 0 until 4) v = (v shl 1) or bits[base + j].toInt()
        return Gray.decode(v)
    }

    /** Decodes the body length from 48 interleaved header soft bits, or null when the CRC-8 or range check fails. */
    fun decodeHeader(soft: FloatArray): Int? {
        if (soft.size != FrameFormat.HEADER_SYMBOLS * BPS) return null
        val deinterleaved = Interleaver.deinterleave(soft, FrameFormat.HEADER_SYMBOLS)
        val header = Viterbi.decode(deinterleaved, 2) ?: return null
        val length = header[0].toInt() and 0xFF
        if (Crc8.compute(header, 0, 1) != (header[1].toInt() and 0xFF)) return null
        if (length !in FrameFormat.MIN_LENGTH..FrameFormat.MAX_LENGTH) return null
        return length
    }

    /** Decodes and descrambles a body of [length] bytes from its interleaved soft bits, or null on a size mismatch. */
    fun decodeBody(soft: FloatArray, length: Int): ByteArray? {
        if (length !in FrameFormat.MIN_LENGTH..FrameFormat.MAX_LENGTH) return null
        val symbols = FrameFormat.bodySymbols(length)
        if (soft.size != symbols * BPS) return null
        val deinterleaved = Interleaver.deinterleave(soft, symbols)
        val scrambled = Viterbi.decode(deinterleaved, length) ?: return null
        return Scrambler.scramble(scrambled)
    }
}
