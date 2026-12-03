package dev.sonolink.core.api

import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A group of nearby devices of the same app. Obtained from [SonoLink.createSession] or [SonoLink.joinSession].
 * After [leave] (or a [SonoEvent.SessionLost]) the object is inert: sends deliver to nobody.
 */
public interface Session {
    /** Session id. */
    public val id: SessionId

    /** Current description of the session (member count, open flag, advertiser). */
    public val info: StateFlow<SessionInfo>

    /** This device as a member. */
    public val self: Member

    /** Members in join order, this device included. */
    public val members: StateFlow<List<Member>>

    /** Messages from other members. Meant for a single collector; buffered, never drops. */
    public val incoming: Flow<IncomingMessage>

    /** Sends [data] (at most 4,096 bytes) reliably to every other member and reports who received it. */
    public suspend fun broadcast(data: ByteArray, onProgress: ((Float) -> Unit)? = null): DeliveryReport

    /** Sends [data] (at most 4,096 bytes) reliably to the member [to] and reports whether it got it. */
    public suspend fun send(to: Address, data: ByteArray, onProgress: ((Float) -> Unit)? = null): DeliveryReport

    /** Sends [data] (at most 56 bytes) to every member in one frame, without acknowledgement or retry. */
    public suspend fun broadcastUnreliable(data: ByteArray)

    /** Opens the session to new members (beacons resume) or closes it (beacons stop, joins are rejected). */
    public suspend fun setOpen(open: Boolean)

    /** Leaves the session: announces it twice, then forgets the session. */
    public suspend fun leave()
}
