package dev.sonolink.core.util

/**
 * A 16-bit device address.
 *
 * Valid unicast addresses are `0x0001..0xFFFE`. [BROADCAST] (`0xFFFF`) targets every device and [INVALID]
 * (`0x0000`) is never used on the wire as a source.
 */
@JvmInline
public value class Address(public val value: Int) {
    init {
        require(value in 0..0xFFFF) { "Address out of 16-bit range: $value" }
    }

    /** True for the broadcast address `0xFFFF`. */
    public val isBroadcast: Boolean get() = value == BROADCAST_VALUE

    /** True for an address a single device may own (`0x0001..0xFFFE`). */
    public val isUnicast: Boolean get() = value in MIN_UNICAST..MAX_UNICAST

    /** Four-digit upper-case hexadecimal form, for example `0x1A2B`. */
    override fun toString(): String = "0x" + value.toString(16).uppercase().padStart(4, '0')

    /** Well-known addresses and range limits. */
    public companion object {
        private const val BROADCAST_VALUE = 0xFFFF

        /** Smallest unicast address. */
        public const val MIN_UNICAST: Int = 0x0001

        /** Largest unicast address. */
        public const val MAX_UNICAST: Int = 0xFFFE

        /** Destination that every device accepts. */
        public val BROADCAST: Address = Address(BROADCAST_VALUE)

        /** Reserved value that never identifies a device. */
        public val INVALID: Address = Address(0)
    }
}

/** A 16-bit session identifier, chosen at random by the device that creates the session. */
@JvmInline
public value class SessionId(public val value: Int) {
    init {
        require(value in 0..0xFFFF) { "SessionId out of 16-bit range: $value" }
    }

    /** Four-digit upper-case hexadecimal form, for example `0x00FF`. */
    override fun toString(): String = "0x" + value.toString(16).uppercase().padStart(4, '0')
}
