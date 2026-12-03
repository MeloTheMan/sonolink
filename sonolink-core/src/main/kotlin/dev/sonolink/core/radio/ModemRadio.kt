package dev.sonolink.core.radio

import dev.sonolink.core.phy.FrameDemodulator
import dev.sonolink.core.phy.FrameFormat
import dev.sonolink.core.phy.FrameModulator
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.phy.StreamingReceiver
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * [Radio] on top of any [AudioIo]: modulates and plays frames, and feeds the microphone stream into a
 * [StreamingReceiver].
 *
 * Own transmissions: from the start of a transmission until [SELF_GUARD_MS] after it ends, the channel is
 * reported idle (the busy signal is our own sound) and frames whose start falls in that window are dropped,
 * with [SELF_GUARD_MS] of margin before the start for capture latency.
 *
 * Reception runs in [scope]; on Android that scope uses `Dispatchers.Default`, in tests the test dispatcher.
 */
public class ModemRadio(
    private val audio: AudioIo,
    override val profile: Profile,
    outputLevel: Float = 0.5f,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val logger: SonoLogger = SonoLogger.NONE,
    private val syncThreshold: Float = FrameDemodulator.DEFAULT_SYNC_THRESHOLD,
) : Radio {
    init {
        require(audio.sampleRate == FrameFormat.SAMPLE_RATE) { "AudioIo must run at ${FrameFormat.SAMPLE_RATE} Hz" }
    }

    private val modulator = FrameModulator(profile, outputLevel)
    private val receivedFlow = MutableSharedFlow<RxFrame>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val channelFlow = MutableStateFlow(ChannelState.IDLE)
    private val txMutex = Mutex()
    private val lifecycle = Mutex()
    private var rxJob: Job? = null

    @Volatile private var txStartMs = Long.MIN_VALUE

    @Volatile private var txGuardEndMs = Long.MIN_VALUE

    private val ownWindows = LongArray(2 * OWN_HISTORY) { Long.MIN_VALUE }
    private var ownNext = 0

    override val received: Flow<RxFrame> = receivedFlow.asSharedFlow()
    override val channel: StateFlow<ChannelState> = channelFlow.asStateFlow()

    override fun airtimeMs(length: Int): Long = FrameFormat.airtimeMs(length)

    override suspend fun start() {
        lifecycle.withLock {
            if (rxJob != null) return
            audio.start()
            val receiver = StreamingReceiver(profile, syncThreshold)
            rxJob = scope.launch {
                audio.input.collect { chunk -> onChunk(receiver, chunk) }
            }
        }
    }

    override suspend fun stop() {
        lifecycle.withLock {
            val job = rxJob ?: return
            rxJob = null
            job.cancel()
            audio.stop()
            channelFlow.value = ChannelState(false, clock.nowMs())
        }
    }

    override suspend fun transmit(frame: ByteArray) {
        val wave = modulator.modulate(frame)
        txMutex.withLock {
            val start = clock.nowMs()
            txStartMs = start
            txGuardEndMs = Long.MAX_VALUE
            recordOwnWindow(start, Long.MAX_VALUE, newWindow = true)
            logger.debug("tx start len=${frame.size} airtime=${airtimeMs(frame.size)}ms")
            try {
                audio.play(wave)
            } finally {
                val guardEnd = clock.nowMs() + SELF_GUARD_MS
                txGuardEndMs = guardEnd
                recordOwnWindow(start, guardEnd, newWindow = false)
            }
        }
    }

    private fun onChunk(receiver: StreamingReceiver, chunk: FloatArray) {
        val now = clock.nowMs()
        val failuresBefore = receiver.headerFailures
        val frames = receiver.process(chunk, now)
        if (receiver.headerFailures != failuresBefore) logger.debug("rx sync peak with header CRC failure")
        for (frame in frames) {
            if (isOwn(frame.startMs)) {
                logger.debug("rx own frame dropped len=${frame.bytes.size}")
                continue
            }
            logger.debug("rx frame len=${frame.bytes.size} start=${frame.startMs}")
            receivedFlow.tryEmit(frame)
        }
        channelFlow.value = if (now in txStartMs..txGuardEndMs) ChannelState(false, now) else receiver.channelState
    }

    private fun isOwn(startMs: Long): Boolean = synchronized(ownWindows) {
        for (i in 0 until OWN_HISTORY) {
            val start = ownWindows[2 * i]
            if (start != Long.MIN_VALUE && startMs in (start - SELF_GUARD_MS)..ownWindows[2 * i + 1]) return true
        }
        false
    }

    private fun recordOwnWindow(startMs: Long, guardEndMs: Long, newWindow: Boolean) = synchronized(ownWindows) {
        if (newWindow) ownNext = (ownNext + 1) % OWN_HISTORY
        ownWindows[2 * ownNext] = startMs
        ownWindows[2 * ownNext + 1] = guardEndMs
    }

    /** Constants. */
    public companion object {
        /** Margin around own transmissions during which busy is suppressed and own frames are dropped. */
        public const val SELF_GUARD_MS: Long = 150L

        private const val OWN_HISTORY = 8
    }
}
