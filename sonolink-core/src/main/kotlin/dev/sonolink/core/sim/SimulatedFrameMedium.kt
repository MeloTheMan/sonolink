package dev.sonolink.core.sim

import dev.sonolink.core.phy.FrameFormat
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.radio.ChannelState
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.radio.RxFrame
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * Frame-level acoustic room in virtual time (design §4): whole frames instead of samples, so protocol tests run
 * thousands of frames quickly.
 *
 * A transmission that starts at `t0` is on the air during `[t0 + latencyMs, t0 + latencyMs + airtime)`, airtime
 * from [FrameFormat.airtimeMs]. Each other radio receives the frame at its end unless the radio is stopped, the
 * link is inaudible, the radio itself was on the air during that interval (half-duplex), another audible
 * transmission overlapped it at that radio (collision: both are lost), or the link drops it (seeded random,
 * probability from [setLoss], default [defaultLoss]). A radio's channel is busy while any audible transmission of
 * another radio is on the air; its own transmissions never make it busy.
 *
 * Time comes from [clock] and waiting uses `delay`, so a `runTest` drives the room. With the same [seed] and the
 * same sequence of calls the room produces the same [trace].
 */
public class SimulatedFrameMedium(
    private val clock: Clock,
    seed: Long = 1L,
    public val defaultLoss: Double = 0.0,
    public val latencyMs: Long = 120L,
    public val profile: Profile = Profile.ULTRASONIC_ROBUST,
) {
    init {
        require(defaultLoss in 0.0..1.0) { "loss must be in 0..1" }
        require(latencyMs >= 0) { "latency must be >= 0" }
    }

    /** What happened to one frame at one receiver. */
    public enum class Outcome {
        /** The frame was delivered. */
        DELIVERED,

        /** The seeded link loss dropped it. */
        LOST,

        /** Another audible transmission overlapped it. */
        COLLISION,

        /** The receiver was transmitting during the frame. */
        HALF_DUPLEX,

        /** The link is inaudible. */
        INAUDIBLE,

        /** The receiver was stopped. */
        STOPPED,
    }

    /**
     * One entry of the [trace].
     *
     * @property endMs time the frame ended on the air.
     * @property from transmitting radio name.
     * @property to receiving radio name.
     * @property length frame length in bytes.
     * @property outcome what happened at the receiver.
     */
    public data class TraceEvent(
        val endMs: Long,
        val from: String,
        val to: String,
        val length: Int,
        val outcome: Outcome,
    )

    internal class Tx(val source: SimRadio, val bytes: ByteArray, val start: Long, var end: Long)

    private val lock = Any()
    private val random = Random(seed)
    private val radios = mutableListOf<SimRadio>()
    private val txs = mutableListOf<Tx>()
    private val loss = HashMap<Pair<Int, Int>, Double>()
    private val inaudible = HashSet<Pair<Int, Int>>()
    private val traceList = mutableListOf<TraceEvent>()
    private var dropRule: ((from: SimRadio, to: SimRadio, frame: ByteArray) -> Boolean)? = null

    /** Every delivery decision so far, in order. */
    public val trace: List<TraceEvent> get() = synchronized(lock) { traceList.toList() }

    /** Creates a radio in the room; names are for diagnostics and the trace. */
    public fun radio(name: String): SimRadio = synchronized(lock) {
        SimRadio(this, radios.size, name).also { radios += it }
    }

    /** Sets the loss probability from [from] to [to], and back too when [bothWays]. */
    public fun setLoss(from: SimRadio, to: SimRadio, probability: Double, bothWays: Boolean = true) {
        require(probability in 0.0..1.0) { "loss must be in 0..1" }
        synchronized(lock) {
            loss[from.index to to.index] = probability
            if (bothWays) loss[to.index to from.index] = probability
        }
    }

    /** Makes [to] hear [from] or not (and the reverse when [bothWays]). Inaudible links never deliver or collide. */
    public fun setAudible(from: SimRadio, to: SimRadio, audible: Boolean, bothWays: Boolean = true) {
        synchronized(lock) {
            val pairs = mutableListOf(from.index to to.index)
            if (bothWays) pairs += to.index to from.index
            for (p in pairs) if (audible) inaudible -= p else inaudible += p
        }
        refreshChannels()
    }

    /**
     * Installs a rule called for every frame that would be delivered (after loss and collisions): returning true
     * drops it at that receiver (outcome [Outcome.LOST]). Tests use it to lose chosen frames or to observe traffic.
     * Null removes the rule.
     */
    public fun setDropRule(rule: ((from: SimRadio, to: SimRadio, frame: ByteArray) -> Boolean)?) {
        synchronized(lock) { dropRule = rule }
    }

    internal fun airtimeMs(length: Int): Long = FrameFormat.airtimeMs(length)

    private fun audible(from: SimRadio, to: SimRadio) = from !== to && (from.index to to.index) !in inaudible

    internal fun begin(source: SimRadio, bytes: ByteArray): Tx = synchronized(lock) {
        val start = clock.nowMs() + latencyMs
        Tx(source, bytes.copyOf(), start, start + airtimeMs(bytes.size)).also { txs += it }
    }

    internal fun abort(tx: Tx) {
        synchronized(lock) {
            val now = clock.nowMs()
            if (now <= tx.start) txs -= tx else tx.end = minOf(tx.end, now)
        }
        refreshChannels()
    }

    /** Called at the end of [tx]'s airtime: decides every receiver's outcome and delivers. */
    internal fun finish(tx: Tx) {
        val deliveries = mutableListOf<Pair<SimRadio, RxFrame>>()
        synchronized(lock) {
            for (rx in radios) {
                if (rx === tx.source) continue
                val outcome = outcomeAt(tx, rx)
                traceList += TraceEvent(tx.end, tx.source.name, rx.name, tx.bytes.size, outcome)
                if (outcome == Outcome.DELIVERED) deliveries += rx to RxFrame(tx.bytes.copyOf(), tx.start, tx.end)
            }
            val horizon = clock.nowMs() - PRUNE_MS
            txs.removeAll { it.end < horizon }
        }
        refreshChannels()
        for ((rx, frame) in deliveries) rx.deliver(frame)
    }

    private fun outcomeAt(tx: Tx, rx: SimRadio): Outcome {
        if (!audible(tx.source, rx)) return Outcome.INAUDIBLE
        if (!rx.running) return Outcome.STOPPED
        for (other in txs) {
            if (other === tx || other.start >= tx.end || other.end <= tx.start) continue
            if (other.source === rx) return Outcome.HALF_DUPLEX
        }
        for (other in txs) {
            if (other === tx || other.start >= tx.end || other.end <= tx.start) continue
            if (audible(other.source, rx)) return Outcome.COLLISION
        }
        val p = loss[tx.source.index to rx.index] ?: defaultLoss
        if (p > 0.0 && random.nextDouble() < p) return Outcome.LOST
        return if (dropRule?.invoke(tx.source, rx, tx.bytes.copyOf()) == true) Outcome.LOST else Outcome.DELIVERED
    }

    /** Recomputes every radio's channel state from the transmissions on the air now. */
    internal fun refreshChannels() {
        val states = synchronized(lock) {
            val now = clock.nowMs()
            radios.map { rx ->
                var until = Long.MIN_VALUE
                for (t in txs) if (t.start <= now && now < t.end && audible(t.source, rx)) until = maxOf(until, t.end)
                rx to if (until == Long.MIN_VALUE) ChannelState(false, now) else ChannelState(true, until)
            }
        }
        for ((rx, state) in states) {
            val current = rx.channelFlow.value
            if (current.busy != state.busy || (state.busy && current.busyUntilMs != state.busyUntilMs)) {
                rx.channelFlow.value = state
            }
        }
    }

    private companion object {
        const val PRUNE_MS = 30_000L
    }
}

/**
 * A [Radio] of a [SimulatedFrameMedium]. [transmit] suspends for latency plus airtime; cancelling it cuts the
 * frame (it is delivered to nobody but still collides with what it overlapped).
 *
 * @property name diagnostic name.
 */
public class SimRadio internal constructor(
    private val medium: SimulatedFrameMedium,
    internal val index: Int,
    public val name: String,
) : Radio {
    internal val channelFlow = MutableStateFlow(ChannelState.IDLE)
    private val receivedFlow = MutableSharedFlow<RxFrame>(
        extraBufferCapacity = 1024,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    @Volatile internal var running: Boolean = false
        private set

    override val profile: Profile get() = medium.profile
    override val received: Flow<RxFrame> = receivedFlow.asSharedFlow()
    override val channel: StateFlow<ChannelState> = channelFlow.asStateFlow()

    override fun airtimeMs(length: Int): Long = medium.airtimeMs(length)

    override suspend fun transmit(frame: ByteArray) {
        require(frame.size in FrameFormat.MIN_LENGTH..FrameFormat.MAX_LENGTH) { "bad frame length ${frame.size}" }
        val tx = medium.begin(this, frame)
        var finished = false
        try {
            delay(medium.latencyMs)
            medium.refreshChannels()
            delay(tx.end - tx.start)
            medium.finish(tx)
            finished = true
        } finally {
            if (!finished) medium.abort(tx)
        }
    }

    internal fun deliver(frame: RxFrame) {
        if (running) receivedFlow.tryEmit(frame)
    }

    override suspend fun start() {
        running = true
    }

    override suspend fun stop() {
        running = false
    }

    override fun toString(): String = "SimRadio($name)"
}
