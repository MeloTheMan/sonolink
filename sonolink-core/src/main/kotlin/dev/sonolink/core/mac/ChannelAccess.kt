package dev.sonolink.core.mac

import dev.sonolink.core.api.Timing
import dev.sonolink.core.radio.Radio
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/** Channel-access priority of a frame (design §6). */
public enum class Priority {
    /** Acknowledgement: sent at its slot, no backoff; dropped if the channel stays busy. */
    RESPONSE,

    /** Second and later frame of a burst: sent [Timing.burstGapMs] after the previous frame, no carrier sense. */
    BURST,

    /** Everything else: idle for DIFS, no reservation, then a frozen random backoff. */
    NORMAL,
}

/**
 * Carrier-sense channel access for one device (design §6). Every transmission of the device goes through
 * [send]; frames go to the radio one at a time.
 *
 * NORMAL frames wait until the channel has been idle for [Timing.difsMs] (own transmissions count as activity),
 * no reservation is running, then count down `backoff ∈ [0, cw)` slots of [Timing.slotMs]; a slot during which the
 * channel was busy or reserved is not counted, and the countdown resumes after a new DIFS with `[0, 2·cwMin)` extra
 * slots; a frame that had to defer to another device before its countdown started gets the same extra slots
 * (without them, two nodes deferred by the same frame keep equal counters and collide). The contention window
 * `cw` starts at [Timing.cwMin], doubles on [onRoundFailed] up to [Timing.cwMax] and returns to the minimum on
 * [onRoundSucceeded].
 *
 * The busy history is followed by a collector launched in [scope].
 */
public class ChannelAccess(
    private val radio: Radio,
    private val clock: Clock,
    private val random: Random,
    private val timing: Timing,
    scope: CoroutineScope,
    private val logger: SonoLogger = SonoLogger.NONE,
) {
    private val txMutex = Mutex()

    @Volatile private var lastBusyEndMs = Long.MIN_VALUE / 2

    @Volatile private var wasBusy = false

    @Volatile private var reservedUntilMs = Long.MIN_VALUE / 2

    private val holdUntil = MutableStateFlow(NO_HOLD)

    @Volatile private var ownTxEndMs = Long.MIN_VALUE / 2

    /** Current contention window, in slots. */
    @Volatile public var contentionWindow: Int = timing.cwMin
        private set

    /** End time of this device's last transmission, or a very negative value before the first one. */
    public val lastTransmitEndMs: Long get() = ownTxEndMs

    /** Frames handed to the radio so far. */
    @Volatile public var framesSent: Int = 0
        private set

    init {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            radio.channel.collect { state ->
                if (state.busy) {
                    wasBusy = true
                } else if (wasBusy) {
                    wasBusy = false
                    lastBusyEndMs = maxOf(lastBusyEndMs, clock.nowMs())
                }
            }
        }
    }

    /**
     * Transmits [frame] with [priority]. For [Priority.RESPONSE], [atMs] is the instant of the slot. Returns false
     * when a response was dropped because the channel stayed busy, true once the frame has been transmitted.
     */
    public suspend fun send(frame: ByteArray, priority: Priority, atMs: Long = 0L): Boolean = when (priority) {
        Priority.RESPONSE -> sendResponse(frame, atMs)
        Priority.BURST -> {
            val wait = ownTxEndMs + timing.burstGapMs - clock.nowMs()
            if (wait > 0) delay(wait)
            transmit(frame)
            true
        }
        Priority.NORMAL -> {
            sendNormal(frame)
            true
        }
    }

    /** Blocks NORMAL frames until [untilMs] (ACK slots announced by a heard frame). */
    public fun reserve(untilMs: Long) {
        if (untilMs > reservedUntilMs) reservedUntilMs = untilMs
    }

    /** Blocks this device's own NORMAL frames until [untilMs] (while it waits for its own ACKs). */
    public fun hold(untilMs: Long) {
        holdUntil.value = untilMs
    }

    /** Ends a [hold] early. */
    public fun releaseHold() {
        holdUntil.value = NO_HOLD
    }

    /** A delivery round failed (incomplete ACK set): doubles the contention window. */
    public fun onRoundFailed() {
        contentionWindow = minOf(contentionWindow * 2, timing.cwMax)
    }

    /** A delivery round succeeded: resets the contention window. */
    public fun onRoundSucceeded() {
        contentionWindow = timing.cwMin
    }

    private suspend fun sendResponse(frame: ByteArray, atMs: Long): Boolean {
        val wait = atMs - clock.nowMs()
        if (wait > 0) delay(wait)
        if (radio.channel.value.busy) {
            withTimeoutOrNull(timing.responseMaxWaitMs) { radio.channel.first { !it.busy } } ?: run {
                logger.debug("mac: response dropped, channel busy")
                return false
            }
        }
        transmit(frame)
        return true
    }

    private suspend fun sendNormal(frame: ByteArray) {
        var slots = random.nextInt(contentionWindow)
        // Nodes deferred by the same frame or reservation all start counting at its end: spread them out.
        if (awaitClear()) slots += random.nextInt(2 * timing.cwMin)
        while (slots > 0) {
            val slotStart = clock.nowMs()
            delay(timing.slotMs)
            if (blockedSince(slotStart)) {
                awaitClear()
                // Resume, not restart, plus a few slots so that two deferred nodes rarely keep equal counters.
                slots += random.nextInt(2 * timing.cwMin)
            } else {
                slots--
            }
        }
        if (blockedSince(clock.nowMs())) awaitClear()
        transmit(frame)
    }

    private fun blockedSince(sinceMs: Long): Boolean {
        val now = clock.nowMs()
        return radio.channel.value.busy || lastBusyEndMs > sinceMs || reservedUntilMs > now || holdUntil.value > now
    }

    /**
     * Waits until the channel is idle, has been idle for DIFS since any activity, and nothing is reserved or held.
     * Returns true when it had to wait for another device (busy channel, recent activity or reservation).
     */
    private suspend fun awaitClear(): Boolean {
        var deferred = false
        while (true) {
            if (radio.channel.value.busy) {
                deferred = true
                radio.channel.first { !it.busy }
                lastBusyEndMs = maxOf(lastBusyEndMs, clock.nowMs())
                continue
            }
            val now = clock.nowMs()
            val hold = holdUntil.value
            val remote = maxOf(lastBusyEndMs + timing.difsMs, reservedUntilMs)
            val earliest = maxOf(remote, ownTxEndMs + timing.difsMs)
            val wait = maxOf(earliest, hold) - now
            if (wait <= 0) return deferred
            if (remote > now) deferred = true
            if (hold > earliest) {
                // Wake up early when the hold is released.
                withTimeoutOrNull(wait) { holdUntil.first { it != hold } }
            } else {
                delay(wait)
            }
        }
    }
    private suspend fun transmit(frame: ByteArray) {
        txMutex.withLock {
            try {
                framesSent++
                radio.transmit(frame)
            } finally {
                ownTxEndMs = clock.nowMs()
            }
        }
    }

    private companion object {
        const val NO_HOLD = Long.MIN_VALUE / 2
    }
}
