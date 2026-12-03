package dev.sonolink.core.api

import dev.sonolink.core.packet.MembersPayload
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId

/**
 * Configuration of a [SonoLink] instance. The defaults are usable as-is apart from the device name and app tag.
 *
 * @property deviceName name shown to the other members (at most 16 UTF-8 bytes are sent).
 * @property appTag one byte that keeps apps apart (Check Games `0x20`, SonoClip `0x10`).
 * @property profile acoustic profile.
 * @property outputLevel peak level of the modem output, in (0, 1].
 * @property timing protocol timing constants.
 */
public data class SonoLinkConfig(
    val deviceName: String,
    val appTag: Int,
    val profile: Profile = Profile.ULTRASONIC_ROBUST,
    val outputLevel: Float = 0.5f,
    val timing: Timing = Timing(),
) {
    init {
        require(appTag in 0..0xFF) { "appTag must fit in one byte: $appTag" }
        require(outputLevel > 0f && outputLevel <= 1f) { "outputLevel must be in (0, 1]: $outputLevel" }
    }
}

/**
 * Options of a new session.
 *
 * @property name session name shown in discovery (at most 16 UTF-8 bytes are sent).
 * @property capacity maximum number of members, creator included (2..8).
 * @property passphrase optional group code; when set (not empty) the session is protected: its packets are
 *   encrypted and authenticated with a key derived from the code, and only devices with the same code can join.
 */
public data class SessionOptions(val name: String, val capacity: Int = 8, val passphrase: String? = null) {
    init {
        require(capacity in 2..MAX_CAPACITY) { "capacity must be in 2..$MAX_CAPACITY: $capacity" }
    }

    /** Never prints the passphrase. */
    override fun toString(): String =
        "SessionOptions(name=$name, capacity=$capacity, protected=${!passphrase.isNullOrEmpty()})"

    /** Limits. */
    public companion object {
        /** Largest session: one sender plus 7 ACK slots. */
        public const val MAX_CAPACITY: Int = MembersPayload.MAX_MEMBERS
    }
}

/**
 * A session as seen in discovery, or the current session's own description.
 *
 * @property id session id.
 * @property name session name.
 * @property appTag app tag of the session.
 * @property members member count.
 * @property capacity maximum member count.
 * @property ageSec seconds since the session was created, as last heard.
 * @property open the session accepts new members.
 * @property protected the session uses a passphrase.
 * @property keyTag key tag of a protected session, null otherwise.
 * @property advertiser address of the member that sends the beacons and answers joins.
 */
public data class SessionInfo(
    val id: SessionId,
    val name: String,
    val appTag: Int,
    val members: Int,
    val capacity: Int,
    val ageSec: Int,
    val open: Boolean,
    val protected: Boolean,
    val keyTag: Int?,
    val advertiser: Address,
)

/**
 * A session member.
 *
 * @property address member address.
 * @property name member device name.
 */
public data class Member(val address: Address, val name: String)

/**
 * A message received in a session.
 *
 * @property from sender (name `"?"` if the sender is not in the local member list yet).
 * @property data message bytes.
 * @property broadcast true when it was sent to every member, false for a direct message.
 * @property receivedAtMs time the last fragment ended, in the link clock.
 */
public class IncomingMessage(
    public val from: Member,
    public val data: ByteArray,
    public val broadcast: Boolean,
    public val receivedAtMs: Long,
) {
    override fun toString(): String = "IncomingMessage(from=$from, ${data.size} B, broadcast=$broadcast)"
}

/** Why a join failed. */
public enum class JoinFailure {
    /** No answer after every retry. */
    TIMEOUT,

    /** The session is full. */
    FULL,

    /** The session is closed to new members. */
    CLOSED,

    /**
     * The passphrase does not match the beacon key tag, a protected session was joined without one, or an
     * unprotected session was joined with one. A wrong code whose key tag happens to match ends in [TIMEOUT].
     */
    WRONG_PASSPHRASE,
}

/** Result of [SonoLink.joinSession]. */
public sealed interface JoinResult {
    /** The device is a member of [session]. */
    public data class Joined(val session: Session) : JoinResult

    /** The join failed for [reason]. */
    public data class Failed(val reason: JoinFailure) : JoinResult
}

/** Why a member disappeared from the list. */
public enum class LeaveReason {
    /** It announced that it leaves. */
    LEFT,

    /** It was not heard for [Timing.memberTimeoutMs]. */
    TIMEOUT,

    /** A newer member list from another member no longer contains it. */
    REMOVED,
}

/** Why the current session ended without [Session.leave]. */
public enum class LostReason {
    /** A newer member list no longer contains this device. */
    REMOVED,
}

/** Events of a [SonoLink] instance. */
public sealed interface SonoEvent {
    /** [member] joined the current session. */
    public data class MemberJoined(val member: Member) : SonoEvent

    /** [member] left the current session. */
    public data class MemberLeft(val member: Member, val reason: LeaveReason) : SonoEvent

    /** The current session was lost. */
    public data class SessionLost(val sessionId: SessionId, val reason: LostReason) : SonoEvent

    /** The audio link failed; the link is stopped. */
    public data class LinkError(val message: String) : SonoEvent
}

/** State of the audio link. */
public enum class LinkState {
    /** Not started, or stopped. */
    STOPPED,

    /** Listening and able to send. */
    RUNNING,

    /** Paused (app in the background): audio released, session state kept. */
    PAUSED,
}
