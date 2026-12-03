package dev.sonolink.core.phy

import dev.sonolink.core.radio.ChannelState
import dev.sonolink.core.radio.RxFrame

/**
 * Decodes frames from a continuous sample stream delivered in chunks of any size (design §3.4).
 *
 * States: SEARCHING (sync correlation above the threshold, peak = maximum over the next 2,048 lags) → HEADER
 * (6 symbols, CRC-8) → BODY (symbol energies measured as samples arrive) → SEARCHING. After a failed header the
 * search resumes 2,048 samples after the false peak; after a frame it resumes at the frame end. Each frame is
 * emitted exactly once.
 *
 * Channel activity: busy while the [EnergyDetector] sees in-band energy 8 dB above the floor, and from a decoded
 * header until the computed end of that frame. Buffers are allocated once; per-sample work allocates nothing.
 * Not thread-safe: call [process] from one coroutine or thread.
 *
 * @property profile acoustic profile of the frames to receive.
 */
public class StreamingReceiver(
    public val profile: Profile,
    syncThreshold: Float = FrameDemodulator.DEFAULT_SYNC_THRESHOLD,
) {
    private enum class State { SEARCHING, HEADER, BODY }

    private val threshold = syncThreshold
    private val decoder = FrameDemodulator(profile, syncThreshold)
    private val demapper = SymbolDemapper(profile)
    private val energyDetector = EnergyDetector()
    private val detector = SyncDetector(profile, ::onLag, energyDetector)

    private val samples = FloatArray(RING)
    private val ncc = FloatArray(RING)
    private val window = FloatArray(FrameFormat.TONE_SAMPLES)
    private val energies =
        FloatArray((FrameFormat.HEADER_SYMBOLS + FrameFormat.bodySymbols(FrameFormat.MAX_LENGTH)) * FrameFormat.TONES)

    private var total = 0L
    private var lagAvailable = 0L
    private var nextLag = 0L
    private var state = State.SEARCHING
    private var tracking = false
    private var peakLag = 0L
    private var peakValue = 0f
    private var windowEnd = 0L
    private var frameStart = 0L
    private var frameLength = 0
    private var bodyDone = 0
    private var lengthBusyUntil = -1L

    private var chunkEnd = 0L
    private var chunkNowMs = 0L
    private val pending = ArrayList<RxFrame>()

    /** Total number of samples processed so far. */
    public val samplesProcessed: Long get() = total

    /** Number of sync peaks whose header failed (a debug counter). */
    public var headerFailures: Int = 0
        private set

    /** Number of frames emitted. */
    public var framesDecoded: Int = 0
        private set

    /** Channel state after the last [process] call. */
    public var channelState: ChannelState = ChannelState.IDLE
        private set

    /** True while a frame header has been decoded and its body is still arriving. */
    public val receivingFrame: Boolean get() = state == State.BODY

    /**
     * Feeds `samples[offset until offset + length]`, whose last sample was captured at [nowMs], and returns the
     * frames completed by this chunk (usually none).
     */
    public fun process(
        chunk: FloatArray,
        nowMs: Long,
        offset: Int = 0,
        length: Int = chunk.size - offset,
    ): List<RxFrame> {
        chunkEnd = total + length
        chunkNowMs = nowMs
        var i = offset
        val end = offset + length
        while (i < end) {
            val n = minOf(end - i, STEP)
            for (k in 0 until n) samples[((total + k) and MASK).toInt()] = chunk[i + k]
            total += n
            detector.push(chunk, i, n)
            i += n
            advance()
        }
        val busyByLength = total < lengthBusyUntil
        channelState = when {
            busyByLength -> ChannelState(true, msOf(lengthBusyUntil))
            energyDetector.busy -> ChannelState(true, nowMs + ENERGY_BLOCK_MS)
            else -> ChannelState(false, nowMs)
        }
        if (pending.isEmpty()) return emptyList()
        val out = ArrayList(pending)
        pending.clear()
        return out
    }

    private fun msOf(sample: Long): Long = chunkNowMs - FrameFormat.samplesToMs(chunkEnd - sample)

    private fun onLag(lag: Long, value: Float) {
        ncc[(lag and MASK).toInt()] = value
        lagAvailable = lag + 1
    }

    private fun advance() {
        while (true) {
            when (state) {
                State.SEARCHING -> if (!search()) return
                State.HEADER -> if (!header()) return
                State.BODY -> if (!body()) return
            }
        }
    }

    /** Consumes available lags; returns true when a peak was found (state changed). */
    private fun search(): Boolean {
        if (nextLag < lagAvailable - RING / 2) nextLag = lagAvailable - RING / 2 // fell far behind: skip
        while (nextLag < lagAvailable) {
            val v = ncc[(nextLag and MASK).toInt()]
            if (!tracking) {
                if (v >= threshold) {
                    tracking = true
                    peakLag = nextLag
                    peakValue = v
                    windowEnd = nextLag + FrameFormat.CHIRP_SAMPLES
                }
            } else {
                if (nextLag >= windowEnd) {
                    tracking = false
                    frameStart = peakLag
                    state = State.HEADER
                    return true
                }
                if (v > peakValue) {
                    peakValue = v
                    peakLag = nextLag
                }
            }
            nextLag++
        }
        return false
    }

    private fun header(): Boolean {
        if (total < frameStart + FrameFormat.BODY_OFFSET) return false
        if (total - frameStart > RING - STEP) return resumeAfterFailure()
        for (s in 0 until FrameFormat.HEADER_SYMBOLS) {
            analyze(frameStart + FrameFormat.HEADER_OFFSET + s * FrameFormat.SYMBOL_SAMPLES, s)
        }
        val length = decoder.decodeHeader(energies)
        if (length == null) return resumeAfterFailure()
        frameLength = length
        bodyDone = 0
        lengthBusyUntil = frameStart + FrameFormat.airtimeSamples(length)
        state = State.BODY
        return true
    }

    private fun resumeAfterFailure(): Boolean {
        headerFailures++
        nextLag = maxOf(nextLag, frameStart + FrameFormat.CHIRP_SAMPLES)
        state = State.SEARCHING
        return true
    }

    private fun body(): Boolean {
        val symbols = FrameFormat.bodySymbols(frameLength)
        while (bodyDone < symbols) {
            val symbolStart = frameStart + FrameFormat.BODY_OFFSET + bodyDone.toLong() * FrameFormat.SYMBOL_SAMPLES
            if (total < symbolStart + FrameFormat.TONE_SAMPLES) return false
            analyze(symbolStart, FrameFormat.HEADER_SYMBOLS + bodyDone)
            bodyDone++
        }
        val data = decoder.decodeBody(energies, frameLength)
        val end = frameStart + FrameFormat.airtimeSamples(frameLength)
        if (data != null) {
            pending += RxFrame(data, msOf(frameStart), msOf(end))
            framesDecoded++
        }
        nextLag = maxOf(nextLag, end)
        state = State.SEARCHING
        return true
    }

    private fun analyze(start: Long, symbolIndex: Int) {
        for (k in 0 until FrameFormat.TONE_SAMPLES) window[k] = samples[((start + k) and MASK).toInt()]
        demapper.analyze(window, 0, energies, symbolIndex * FrameFormat.TONES)
    }

    private companion object {
        const val RING = 1 shl 17 // 2.7 s of samples and of correlation values
        const val MASK = (RING - 1).toLong()
        const val STEP = 4096 // largest piece written before the state machine runs
        const val ENERGY_BLOCK_MS = 20L
    }
}
