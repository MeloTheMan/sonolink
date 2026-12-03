package dev.sonolink.core.radio

/**
 * A frame received from the medium.
 *
 * @property bytes the frame body (the packet bytes; integrity is checked by the packet CRC above).
 * @property startMs time the frame started on the air, in the receiver's clock.
 * @property endMs time the frame ended on the air (start + airtime).
 */
public class RxFrame(
    public val bytes: ByteArray,
    public val startMs: Long,
    public val endMs: Long,
) {
    override fun equals(other: Any?): Boolean =
        other is RxFrame && bytes.contentEquals(other.bytes) && startMs == other.startMs && endMs == other.endMs

    override fun hashCode(): Int = (bytes.contentHashCode() * 31 + startMs.hashCode()) * 31 + endMs.hashCode()

    override fun toString(): String = "RxFrame(len=${bytes.size}, startMs=$startMs, endMs=$endMs)"
}

/**
 * Carrier-sense view of the channel.
 *
 * @property busy true while another transmission is on the air (energy above the floor or a decoded header).
 * @property busyUntilMs when the current transmission is expected to end; equals the publication time when the
 *   end is unknown (energy-only detection) or the channel is idle.
 */
public data class ChannelState(val busy: Boolean, val busyUntilMs: Long) {
    /** Common values. */
    public companion object {
        /** Idle channel at time 0. */
        public val IDLE: ChannelState = ChannelState(busy = false, busyUntilMs = 0L)
    }
}
