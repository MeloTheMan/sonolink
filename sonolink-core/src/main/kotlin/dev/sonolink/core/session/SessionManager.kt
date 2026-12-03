package dev.sonolink.core.session

import dev.sonolink.core.api.DeliveryReport
import dev.sonolink.core.api.IncomingMessage
import dev.sonolink.core.api.JoinFailure
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.LeaveReason
import dev.sonolink.core.api.LostReason
import dev.sonolink.core.api.Member
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoEvent
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.core.mac.ChannelAccess
import dev.sonolink.core.packet.BeaconPayload
import dev.sonolink.core.packet.HeartbeatPayload
import dev.sonolink.core.packet.JoinRejectPayload
import dev.sonolink.core.packet.JoinRequestPayload
import dev.sonolink.core.packet.MemberEntry
import dev.sonolink.core.packet.MembersPayload
import dev.sonolink.core.packet.Packet
import dev.sonolink.core.packet.PacketCodec
import dev.sonolink.core.packet.PacketType
import dev.sonolink.core.packet.RejectReason
import dev.sonolink.core.packet.WireName
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.security.PassphraseCipher
import dev.sonolink.core.security.Sealing
import dev.sonolink.core.security.SessionCipher
import dev.sonolink.core.transport.InboundMessage
import dev.sonolink.core.transport.Transport
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Discovery, membership and liveness of at most one session (design §8), on top of [Transport].
 *
 * State is guarded by one monitor; every block under it is short and never suspends. Sends are launched in
 * the link scope so that the inbound coroutine never waits for the channel.
 */
internal class SessionManager(
    private val radio: Radio,
    private val config: SonoLinkConfig,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val random: Random,
    private val logger: SonoLogger,
) {
    private val timing = config.timing
    private val lock = Any()
    private val selfName = WireName.encode(config.deviceName).decodeToString()

    /** This device's address; re-drawn while outside a session if another device is heard using it. */
    @Volatile var address: Address = randomAddress(null)
        private set

    // The MAC and the transport draw from their own generators: they run in other coroutines than this class.
    val mac = ChannelAccess(radio, clock, Random(random.nextLong()), timing, scope, logger)
    val transport = Transport(
        radio, mac, clock, Random(random.nextLong()), timing, scope, logger, { address }, ::accepts, ::onMessage,
        ::cipherFor,
    )

    private class Discovered(val info: SessionInfo, val lastHeardMs: Long)

    private class PendingJoin(val info: SessionInfo, val cipher: SessionCipher?) {
        val result = CompletableDeferred<JoinResult>()
        var lastActivityMs = Long.MIN_VALUE / 2
    }

    private val discoveredMap = LinkedHashMap<SessionId, Discovered>()
    private val discoveredFlow = MutableStateFlow<List<SessionInfo>>(emptyList())
    private val currentFlow = MutableStateFlow<Session?>(null)
    private val eventFlow = MutableSharedFlow<SonoEvent>(extraBufferCapacity = 256)
    private var active: ActiveSession? = null
    private var pending: PendingJoin? = null
    private var jobs: Job? = null
    private var linkScope: CoroutineScope = scope

    @Volatile private var paused = false

    /** Last derived key, so that repeated joins and creations with one code derive it once. Never logged. */
    private var cachedCipher: Pair<String, PassphraseCipher>? = null

    val discovered: StateFlow<List<SessionInfo>> = discoveredFlow.asStateFlow()
    val current: StateFlow<Session?> = currentFlow.asStateFlow()
    val events: SharedFlow<SonoEvent> = eventFlow.asSharedFlow()

    /** Starts the inbound and housekeeping coroutines (the radio is started by the caller). */
    fun start() {
        synchronized(lock) {
            if (jobs != null) return
            val job = SupervisorJob(scope.coroutineContext[Job])
            jobs = job
            linkScope = CoroutineScope(scope.coroutineContext + job)
        }
        linkScope.launch(start = CoroutineStart.UNDISPATCHED) { radio.received.collect { onFrame(it) } }
        linkScope.launch {
            while (true) {
                delay(timing.tickMs)
                tick()
            }
        }
    }

    /** Leaves the current session (if any) and stops the coroutines. */
    suspend fun stop() {
        synchronized(lock) { active }?.leave()
        synchronized(lock) {
            jobs?.cancel()
            jobs = null
            linkScope = scope
        }
    }

    /** Emits [event] to the [events] collectors (used for link errors). */
    fun emit(event: SonoEvent) {
        eventFlow.tryEmit(event)
    }

    /** Pauses or resumes the protocol timers; on resume every member counts as just heard. */
    fun setPaused(value: Boolean) {
        synchronized(lock) {
            paused = value
            if (!value) {
                val now = clock.nowMs()
                active?.let { s -> s.list.forEach { s.lastHeard[it.address] = now } }
            }
        }
    }

    fun createSession(options: SessionOptions): Session {
        val cipher = options.passphrase?.takeIf { it.isNotEmpty() }?.let { cipherOf(it) }
        val s = synchronized(lock) {
            check(active == null && pending == null) { "Already in a session or joining one" }
            var id: SessionId
            do {
                id = SessionId(random.nextInt(1, 0x10000))
            } while (discoveredMap.containsKey(id))
            val now = clock.nowMs()
            val name = WireName.encode(options.name).decodeToString()
            ActiveSession(id, name, options.capacity, now, listOf(Member(address, selfName)), 0, cipher).also {
                it.nextBeaconAtMs = now + firstBeaconDelay()
                it.wasAdvertiser = true
                active = it
                currentFlow.value = it
                discoveredMap.remove(id)
                publishDiscovered()
            }
        }
        s.startPublisher()
        logger.debug("session ${s.id} created")
        return s
    }

    suspend fun joinSession(info: SessionInfo, passphrase: String?): JoinResult {
        val code = passphrase?.takeIf { it.isNotEmpty() }
        // A key-tag mismatch is detected without any transmission; an unprotected session never takes a code.
        val cipher = when {
            info.protected && code != null -> cipherOf(code).takeIf { it.keyTag == info.keyTag }
                ?: return JoinResult.Failed(JoinFailure.WRONG_PASSPHRASE)
            info.protected || code != null -> return JoinResult.Failed(JoinFailure.WRONG_PASSPHRASE)
            else -> null
        }
        val pj = synchronized(lock) {
            check(active == null && pending == null) { "Already in a session or joining one" }
            PendingJoin(info, cipher).also { pending = it }
        }
        try {
            val request = JoinRequestPayload(selfName).encode()
            repeat(1 + timing.joinRetries) {
                // The advertiser may have changed since [info] was read (lowest address rule): use the latest beacon.
                val target = synchronized(lock) { discoveredMap[info.id]?.info?.advertiser } ?: info.advertiser
                logger.debug("join request to $target for ${info.id}")
                transport.sendPacket(PacketType.JOIN_REQUEST, info.id, target, request)
                val sentAt = clock.nowMs()
                while (true) {
                    // A MEMBERS transfer in progress for this session extends the wait.
                    val deadline = maxOf(sentAt, pj.lastActivityMs) + timing.joinRetryMs
                    val left = deadline - clock.nowMs()
                    if (left <= 0) break
                    withTimeoutOrNull(left) { pj.result.await() }?.let { return it }
                }
            }
            return JoinResult.Failed(JoinFailure.TIMEOUT)
        } finally {
            synchronized(lock) { if (pending === pj) pending = null }
        }
    }

    private fun accepts(id: SessionId): Boolean = synchronized(lock) { active?.id == id || pending?.info?.id == id }

    /** Key of session [id] when this device is in it or joining it and it is protected. */
    private fun cipherFor(id: SessionId): SessionCipher? = synchronized(lock) {
        active?.takeIf { it.id == id }?.cipher ?: pending?.takeIf { it.info.id == id }?.cipher
    }

    private fun cipherOf(passphrase: String): PassphraseCipher = synchronized(lock) {
        cachedCipher?.takeIf { it.first == passphrase }?.second
            ?: PassphraseCipher(passphrase, config.appTag).also { cachedCipher = passphrase to it }
    }

    /**
     * [raw] ready for processing: opened when sealed with the key of its session, as-is when it travels in clear.
     * Null (dropped silently) when it cannot be opened, or when a protected session receives a clear packet of a
     * type that must be sealed.
     */
    private fun unseal(raw: Packet): Packet? {
        val cipher = cipherFor(raw.sessionId)
        return when {
            raw.flags.sealed -> cipher?.let { Sealing.open(raw, it) }
            cipher != null && raw.type in Sealing.SEALED_TYPES -> null
            else -> raw
        }
    }

    private fun onFrame(frame: RxFrame) {
        val raw = PacketCodec.decode(frame.bytes) ?: return
        if (raw.source == address) {
            onOwnAddressHeard()
            return
        }
        if (!raw.source.isUnicast) return
        val packet = unseal(raw) ?: run {
            transport.reserveSlots(raw, frame) // ACKs of a session this device cannot read still need the channel
            return
        }
        val now = clock.nowMs()
        synchronized(lock) {
            pending?.let { pj ->
                if (packet.sessionId == pj.info.id && packet.type == PacketType.MEMBERS) pj.lastActivityMs = now
            }
            active?.let { s ->
                if (packet.sessionId == s.id && s.isMember(packet.source)) s.lastHeard[packet.source] = now
            }
        }
        transport.onPacket(packet, frame)
        when (packet.type) {
            PacketType.BEACON -> onBeacon(packet, now)
            PacketType.JOIN_REQUEST -> onJoinRequest(packet, now)
            PacketType.JOIN_REJECT -> onJoinReject(packet)
            PacketType.HEARTBEAT -> onHeartbeat(packet, now)
            PacketType.LEAVE -> onLeave(packet)
            else -> Unit
        }
    }

    private fun onOwnAddressHeard() {
        synchronized(lock) {
            if (active != null || pending != null) return
            address = randomAddress(address)
            logger.debug("address in use by another device, new address $address")
        }
    }

    private fun onBeacon(packet: Packet, now: Long) {
        val b = BeaconPayload.decode(packet.payload) ?: return
        if (b.appTag != config.appTag) return
        synchronized(lock) {
            val s = active
            if (s != null && packet.sessionId == s.id) {
                s.createdAtMs = minOf(s.createdAtMs, now - b.ageSec * 1000L)
                return
            }
            val info = SessionInfo(
                id = packet.sessionId, name = b.name, appTag = b.appTag, members = b.members, capacity = b.capacity,
                ageSec = b.ageSec, open = b.open, protected = b.protected, keyTag = if (b.protected) b.keyTag else null,
                advertiser = packet.source,
            )
            discoveredMap[packet.sessionId] = Discovered(info, now)
            publishDiscovered()
        }
    }

    private fun onJoinRequest(packet: Packet, now: Long) {
        val req = JoinRequestPayload.decode(packet.payload) ?: return
        synchronized(lock) {
            val s = active ?: return
            // Normally the advertiser; any member answers a request addressed to it (the joiner's beacon may be
            // older than the last advertiser change).
            if (packet.sessionId != s.id || packet.dest != address) return
            logger.debug("join request from ${packet.source}")
            if (s.isMember(packet.source)) {
                s.publish() // a retry: the member list was lost or is still on its way
                return
            }
            val reason = when {
                !s.open -> RejectReason.CLOSED
                s.list.size >= s.capacity -> RejectReason.FULL
                else -> null
            }
            if (reason != null) {
                val payload = JoinRejectPayload(reason).encode()
                linkScope.launch { transport.sendPacket(PacketType.JOIN_REJECT, s.id, packet.source, payload) }
                return
            }
            val member = Member(packet.source, req.name)
            s.setMembers(s.list + member)
            s.lastHeard[member.address] = now
            s.bump()
            eventFlow.tryEmit(SonoEvent.MemberJoined(member))
            s.publish()
        }
    }

    private fun onJoinReject(packet: Packet) {
        val reject = JoinRejectPayload.decode(packet.payload) ?: return
        val pj = synchronized(lock) { pending } ?: return
        if (packet.sessionId != pj.info.id || packet.dest != address) return
        val reason = when (reject.reason) {
            RejectReason.FULL -> JoinFailure.FULL
            RejectReason.CLOSED -> JoinFailure.CLOSED
        }
        pj.result.complete(JoinResult.Failed(reason))
    }

    private fun onHeartbeat(packet: Packet, now: Long) {
        val hb = HeartbeatPayload.decode(packet.payload) ?: return
        synchronized(lock) {
            val s = active ?: return
            if (packet.sessionId != s.id || s.advertiser() != address) return
            // A heartbeat from a non-member comes from a device that believes it is in (for example admitted by
            // another member in a race): the member list it receives tells it that it is not.
            val stale = !s.isMember(packet.source) || hb.membersHash != s.hash() ||
                isNewer(s.version, hb.membersVersion)
            if (stale && now - s.lastMembersResendMs >= timing.membersResendMinMs) {
                s.lastMembersResendMs = now
                s.publish()
            }
        }
    }

    private fun onLeave(packet: Packet) {
        synchronized(lock) {
            val s = active ?: return
            if (packet.sessionId != s.id) return
            val member = s.list.find { it.address == packet.source } ?: return
            s.removeMembers(listOf(member), LeaveReason.LEFT)
        }
    }

    private fun onMessage(msg: InboundMessage) {
        when (msg.type) {
            PacketType.MEMBERS -> onMembers(msg)
            PacketType.DATA -> synchronized(lock) {
                val s = active ?: return
                if (msg.sessionId != s.id) return
                val from = s.list.find { it.address == msg.source } ?: Member(msg.source, "?")
                s.inbox.trySend(IncomingMessage(from, msg.data, msg.broadcast, msg.receivedAtMs))
            }
            else -> Unit
        }
    }

    private fun onMembers(msg: InboundMessage) {
        val p = MembersPayload.decode(msg.data) ?: return
        var joined: ActiveSession? = null
        synchronized(lock) {
            val pj = pending
            if (pj != null && active == null && msg.sessionId == pj.info.id) {
                if (p.members.none { it.address == address }) return
                val now = clock.nowMs()
                val s = ActiveSession(
                    pj.info.id, pj.info.name, p.capacity, now - pj.info.ageSec * 1000L,
                    p.members.map { toMember(it) }, p.version, pj.cipher,
                )
                s.open = p.open
                s.list.forEach { s.lastHeard[it.address] = now }
                s.updateInfo()
                active = s
                currentFlow.value = s
                discoveredMap.remove(s.id)
                publishDiscovered()
                joined = s
                pj.result.complete(JoinResult.Joined(s))
                return@synchronized
            }
            val s = active ?: return
            if (msg.sessionId != s.id) return
            val replace = isNewer(p.version, s.version) ||
                (p.version == s.version && p.hash() != s.hash() && msg.source == s.advertiser())
            if (!replace) return
            if (p.members.none { it.address == address }) {
                endSession(s)
                eventFlow.tryEmit(SonoEvent.SessionLost(s.id, LostReason.REMOVED))
                return
            }
            val now = clock.nowMs()
            val next = p.members.map { toMember(it) }
            val old = s.list
            for (m in next) {
                if (old.none { it.address == m.address }) {
                    s.lastHeard[m.address] = now
                    eventFlow.tryEmit(SonoEvent.MemberJoined(m))
                }
            }
            for (m in old) {
                if (next.none { it.address == m.address }) {
                    s.lastHeard.remove(m.address)
                    eventFlow.tryEmit(SonoEvent.MemberLeft(m, LeaveReason.REMOVED))
                }
            }
            s.version = p.version
            s.open = p.open
            s.capacity = p.capacity
            s.setMembers(next)
        }
        joined?.let {
            it.startPublisher()
            logger.debug("joined session ${it.id}")
        }
    }

    private fun toMember(e: MemberEntry): Member =
        if (e.address == address) Member(address, selfName) else Member(e.address, e.name)

    private fun tick() {
        val now = clock.nowMs()
        synchronized(lock) {
            if (discoveredMap.values.removeAll { now - it.lastHeardMs > timing.discoveryExpiryMs }) publishDiscovered()
            val s = active ?: return
            if (paused) return
            val gone = s.list.filter {
                it.address != address && now - (s.lastHeard[it.address] ?: now) > timing.memberTimeoutMs
            }
            if (gone.isNotEmpty()) s.removeMembers(gone, LeaveReason.TIMEOUT)
            val advertiser = s.advertiser() == address
            if (advertiser && !s.wasAdvertiser) s.nextBeaconAtMs = now + firstBeaconDelay()
            s.wasAdvertiser = advertiser
            if (advertiser && s.open && now >= s.nextBeaconAtMs && !s.beaconInFlight) {
                s.beaconInFlight = true
                s.nextBeaconAtMs = now + timing.beaconIntervalMs +
                    random.nextLong(-timing.beaconJitterMs, timing.beaconJitterMs + 1)
                logger.debug("beacon for ${s.id}")
                linkScope.launch { s.sendBeacon() }
            }
            val lastSent = maxOf(mac.lastTransmitEndMs, s.joinedAtMs, s.lastHeartbeatMs)
            if (s.list.size > 1 && now - lastSent >= s.heartbeatIdleMs) {
                s.lastHeartbeatMs = now
                s.heartbeatIdleMs = drawHeartbeatIdle()
                val payload = HeartbeatPayload(s.version, s.hash()).encode()
                linkScope.launch { transport.sendPacket(PacketType.HEARTBEAT, s.id, Address.BROADCAST, payload) }
            }
        }
    }

    private fun endSession(s: ActiveSession) {
        s.ended = true
        if (active === s) {
            active = null
            currentFlow.value = null
        }
        s.publisher?.cancel()
        s.inbox.close()
    }

    private fun publishDiscovered() {
        val own = active?.id
        discoveredFlow.value = discoveredMap.values.map { it.info }.filter { it.id != own }
    }

    private fun firstBeaconDelay(): Long = random.nextLong(timing.firstBeaconMinMs, timing.firstBeaconMaxMs + 1)

    private fun drawHeartbeatIdle(): Long =
        timing.heartbeatIdleMs + random.nextLong(-timing.heartbeatJitterMs, timing.heartbeatJitterMs + 1)

    private fun randomAddress(avoid: Address?): Address {
        var a: Address
        do {
            a = Address(random.nextInt(Address.MIN_UNICAST, Address.MAX_UNICAST + 1))
        } while (a == avoid)
        return a
    }

    /** The current session of this device. Mutable fields are guarded by [lock]. */
    private inner class ActiveSession(
        override val id: SessionId,
        val name: String,
        var capacity: Int,
        var createdAtMs: Long,
        members: List<Member>,
        var version: Int,
        val cipher: SessionCipher?,
    ) : Session {
        override val self: Member = Member(address, selfName)
        private val membersFlow = MutableStateFlow(members)
        val lastHeard = HashMap<Address, Long>()
        val inbox = Channel<IncomingMessage>(Channel.UNLIMITED)
        var open = true
        var ended = false
        var nextBeaconAtMs = Long.MAX_VALUE
        var wasAdvertiser = false
        var beaconInFlight = false
        val joinedAtMs = clock.nowMs()
        var lastHeartbeatMs = Long.MIN_VALUE / 2
        var heartbeatIdleMs = drawHeartbeatIdle()
        var lastMembersResendMs = Long.MIN_VALUE / 2
        var publisher: Job? = null
        private val publishTrigger = Channel<Unit>(Channel.CONFLATED)
        private val infoFlow = MutableStateFlow(makeInfo())

        val list: List<Member> get() = membersFlow.value

        override val info: StateFlow<SessionInfo> = infoFlow.asStateFlow()
        override val members: StateFlow<List<Member>> = membersFlow.asStateFlow()
        override val incoming: Flow<IncomingMessage> = inbox.receiveAsFlow()

        fun isMember(a: Address): Boolean = list.any { it.address == a }

        fun advertiser(): Address = Address(list.minOf { it.address.value })

        fun hash(): Int = MembersPayload.hashOf(entries())

        private fun entries(): List<MemberEntry> = list.map { MemberEntry(it.address, it.name) }

        fun setMembers(next: List<Member>) {
            membersFlow.value = next
            updateInfo()
        }

        fun bump() {
            version = (version + 1) and 0xFFFF
        }

        /** Removes [gone]; the advertiser (after the removal) publishes the new list. */
        fun removeMembers(gone: List<Member>, reason: LeaveReason) {
            setMembers(list.filter { m -> gone.none { it.address == m.address } })
            for (m in gone) {
                lastHeard.remove(m.address)
                eventFlow.tryEmit(SonoEvent.MemberLeft(m, reason))
            }
            if (advertiser() == address) {
                bump()
                publish()
            }
        }

        private fun makeInfo(): SessionInfo = SessionInfo(
            id = id, name = name, appTag = config.appTag, members = list.size, capacity = capacity,
            ageSec = ((clock.nowMs() - createdAtMs) / 1000).toInt().coerceIn(0, 0xFFFF), open = open,
            protected = cipher != null, keyTag = cipher?.keyTag, advertiser = advertiser(),
        )

        fun updateInfo() {
            infoFlow.value = makeInfo()
        }

        fun publish() {
            publishTrigger.trySend(Unit)
        }

        fun startPublisher() {
            publisher = linkScope.launch {
                while (true) {
                    publishTrigger.receive()
                    val (bytes, recipients) = synchronized(lock) {
                        if (ended) return@launch
                        MembersPayload(version, open, capacity, entries()).encode() to
                            list.map { it.address }.filter { it != address }
                    }
                    if (recipients.isEmpty()) continue
                    val report = transport.send(PacketType.MEMBERS, id, Address.BROADCAST, recipients, bytes)
                    if (!report.success) logger.debug("members v$version not delivered to ${report.failed.size}")
                }
            }
        }

        suspend fun sendBeacon() {
            try {
                val payload = synchronized(lock) {
                    if (ended || !open) return
                    BeaconPayload(
                        appTag = config.appTag, open = open, protected = cipher != null, members = list.size,
                        capacity = capacity, ageSec = ((clock.nowMs() - createdAtMs) / 1000).toInt(),
                        keyTag = cipher?.keyTag ?: 0,
                        name = name,
                    ).encode()
                }
                transport.sendPacket(PacketType.BEACON, id, Address.BROADCAST, payload)
            } finally {
                synchronized(lock) { beaconInFlight = false }
            }
        }

        private fun others(): List<Address>? = synchronized(lock) {
            if (ended) null else list.map { it.address }.filter { it != address }
        }

        override suspend fun broadcast(data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            val recipients = others() ?: return DeliveryReport(emptySet(), emptySet())
            return transport.send(PacketType.DATA, id, Address.BROADCAST, recipients, data, onProgress)
        }

        override suspend fun send(to: Address, data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            if (others() == null) return DeliveryReport(emptySet(), setOf(to))
            return transport.send(PacketType.DATA, id, to, listOf(to), data, onProgress)
        }

        override suspend fun broadcastUnreliable(data: ByteArray) {
            if (others().isNullOrEmpty()) return
            transport.sendUnreliable(id, Address.BROADCAST, data)
        }

        override suspend fun setOpen(open: Boolean) {
            synchronized(lock) {
                if (ended || this.open == open) return
                this.open = open
                bump()
                if (open) wasAdvertiser = false // the advertiser beacons again within about 1 s
                updateInfo()
                publish()
            }
        }

        override suspend fun leave() {
            val alone = synchronized(lock) {
                if (ended || active !== this) return
                list.size <= 1
            }
            if (!alone && !paused) {
                transport.sendPacket(PacketType.LEAVE, id, Address.BROADCAST, ByteArray(0))
                delay(timing.leaveGapMs)
                transport.sendPacket(PacketType.LEAVE, id, Address.BROADCAST, ByteArray(0))
            }
            synchronized(lock) { endSession(this) }
            logger.debug("left session $id")
        }

        override fun toString(): String = "Session($id, ${list.size} members)"
    }

    private companion object {
        /** True when 16-bit version [a] is newer than [b] (serial-number arithmetic). */
        fun isNewer(a: Int, b: Int): Boolean = ((a - b) and 0xFFFF) in 1..0x7FFF
    }
}
