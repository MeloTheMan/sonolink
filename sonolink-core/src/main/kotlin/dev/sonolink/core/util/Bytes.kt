package dev.sonolink.core.util

/*
 * Big-endian byte helpers shared by every binary codec.
 *
 * Readers take an explicit offset and do not check bounds themselves: codecs check the total length before
 * reading, so that `decode()` can return null on short input instead of throwing.
 */

/** Unsigned value of the byte at [offset] (0..255). */
public fun ByteArray.u8(offset: Int): Int = this[offset].toInt() and 0xFF

/** Unsigned big-endian 16-bit value starting at [offset] (0..65535). */
public fun ByteArray.u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)

/** Big-endian 32-bit value starting at [offset]. */
public fun ByteArray.i32(offset: Int): Int =
    (u8(offset) shl 24) or (u8(offset + 1) shl 16) or (u8(offset + 2) shl 8) or u8(offset + 3)

/** Big-endian 64-bit value starting at [offset]. */
public fun ByteArray.i64(offset: Int): Long =
    (i32(offset).toLong() shl 32) or (i32(offset + 4).toLong() and 0xFFFF_FFFFL)

/** Writes the low 8 bits of [value] at [offset]. */
public fun ByteArray.putU8(offset: Int, value: Int) {
    this[offset] = value.toByte()
}

/** Writes the low 16 bits of [value] big-endian at [offset]. */
public fun ByteArray.putU16(offset: Int, value: Int) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}

/** Writes [value] big-endian at [offset]. */
public fun ByteArray.putI32(offset: Int, value: Int) {
    this[offset] = (value ushr 24).toByte()
    this[offset + 1] = (value ushr 16).toByte()
    this[offset + 2] = (value ushr 8).toByte()
    this[offset + 3] = value.toByte()
}

/** Writes [value] big-endian at [offset]. */
public fun ByteArray.putI64(offset: Int, value: Long) {
    putI32(offset, (value ushr 32).toInt())
    putI32(offset + 4, value.toInt())
}

/**
 * Growable big-endian byte writer for codecs whose output length is not known in advance.
 */
public class ByteWriter(initialCapacity: Int = 32) {
    private var buf = ByteArray(maxOf(1, initialCapacity))

    /** Number of bytes written so far. */
    public var size: Int = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
    }

    /** Appends the low 8 bits of [value]. */
    public fun u8(value: Int): ByteWriter {
        ensure(1)
        buf.putU8(size, value)
        size += 1
        return this
    }

    /** Appends the low 16 bits of [value], big-endian. */
    public fun u16(value: Int): ByteWriter {
        ensure(2)
        buf.putU16(size, value)
        size += 2
        return this
    }

    /** Appends [value], big-endian. */
    public fun i32(value: Int): ByteWriter {
        ensure(4)
        buf.putI32(size, value)
        size += 4
        return this
    }

    /** Appends [value], big-endian. */
    public fun i64(value: Long): ByteWriter {
        ensure(8)
        buf.putI64(size, value)
        size += 8
        return this
    }

    /** Appends all of [bytes]. */
    public fun bytes(bytes: ByteArray): ByteWriter {
        ensure(bytes.size)
        bytes.copyInto(buf, size)
        size += bytes.size
        return this
    }

    /** A copy of the bytes written so far. */
    public fun toByteArray(): ByteArray = buf.copyOf(size)
}

/**
 * Bounds-checked big-endian reader for untrusted input. Every read returns null once the input is exhausted,
 * so decoders can bail out with `?: return null`.
 */
public class ByteReader(private val data: ByteArray, start: Int = 0) {
    /** Offset of the next byte to read. */
    public var position: Int = start
        private set

    /** Bytes left to read. */
    public val remaining: Int get() = data.size - position

    /** Next unsigned byte, or null if none is left. */
    public fun u8(): Int? {
        if (remaining < 1) return null
        return data.u8(position).also { position += 1 }
    }

    /** Next unsigned big-endian 16-bit value, or null if fewer than 2 bytes are left. */
    public fun u16(): Int? {
        if (remaining < 2) return null
        return data.u16(position).also { position += 2 }
    }

    /** Next big-endian 32-bit value, or null if fewer than 4 bytes are left. */
    public fun i32(): Int? {
        if (remaining < 4) return null
        return data.i32(position).also { position += 4 }
    }

    /** Next big-endian 64-bit value, or null if fewer than 8 bytes are left. */
    public fun i64(): Long? {
        if (remaining < 8) return null
        return data.i64(position).also { position += 8 }
    }

    /** Next [count] bytes, or null if [count] is negative or fewer bytes are left. */
    public fun bytes(count: Int): ByteArray? {
        if (count < 0 || remaining < count) return null
        return data.copyOfRange(position, position + count).also { position += count }
    }
}
