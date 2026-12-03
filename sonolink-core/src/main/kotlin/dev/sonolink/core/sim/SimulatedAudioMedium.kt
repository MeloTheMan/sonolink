package dev.sonolink.core.sim

import dev.sonolink.core.radio.AudioIo
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Waveform-level acoustic room in virtual time (design §4).
 *
 * Every [node] has a speaker and a microphone. Played samples are scheduled at `now + outputLatencyMs`; each
 * node's microphone emits 960-sample chunks every 20 ms of virtual time containing the sum of every node's
 * output times the path gain, delayed by the path delay, plus Gaussian noise of [noiseRms]. Paths default to
 * gain 0.3 and 2 ms between nodes, gain 1.0 and no delay from a node to itself; [link] and [path] change them.
 *
 * Time comes from [clock] (`Clock { testScheduler.currentTime }` in tests) and waiting uses `delay`, so a
 * `runTest` drives the whole room. Results depend only on [seed] and the order of calls.
 */
public class SimulatedAudioMedium(
    private val clock: Clock,
    public val noiseRms: Double = 0.001,
    private val seed: Long = 1L,
    public val outputLatencyMs: Long = 40L,
) {
    /** Sample rate of every node. */
    public val sampleRate: Int = SAMPLE_RATE

    private class Path(val gain: Float, val delaySamples: Int)

    private val lock = Any()
    private val nodes = mutableListOf<SimulatedAudioIo>()
    private val paths = HashMap<Pair<Int, Int>, Path>()

    /** Creates a node; names are for diagnostics only. */
    public fun node(name: String): SimulatedAudioIo = synchronized(lock) {
        val io = SimulatedAudioIo(this, nodes.size, name, Random(seed * 1_000_003L + nodes.size))
        nodes += io
        io
    }

    /** Sets the path in both directions between [a] and [b]. */
    public fun link(a: SimulatedAudioIo, b: SimulatedAudioIo, gain: Double = DEFAULT_GAIN, delayMs: Double = 2.0) {
        path(a, b, gain, delayMs)
        path(b, a, gain, delayMs)
    }

    /** Sets the one-way path from [from]'s speaker to [to]'s microphone. Gain 0 makes [to] deaf to [from]. */
    public fun path(from: SimulatedAudioIo, to: SimulatedAudioIo, gain: Double, delayMs: Double) {
        require(delayMs >= 0) { "delay must be >= 0" }
        synchronized(lock) {
            paths[from.index to to.index] =
                Path(gain.toFloat(), (delayMs * SAMPLE_RATE / 1000).roundToLong().toInt())
        }
    }

    private fun pathOf(from: Int, to: Int): Path =
        paths[from to to] ?: if (from == to) SELF_PATH else DEFAULT_PATH

    internal fun nowSample(): Long = clock.nowMs() * SAMPLE_RATE / 1000

    internal fun nowMs(): Long = clock.nowMs()

    /** Schedules [samples] from [source]'s speaker; returns the sample index of the first one. */
    internal fun schedule(source: SimulatedAudioIo, samples: FloatArray): Long = synchronized(lock) {
        val start = (clock.nowMs() + outputLatencyMs) * SAMPLE_RATE / 1000
        source.segments += Segment(start, samples.copyOf())
        start
    }

    /** Mixes `[first, first + out.size)` of the room as heard by [listener]'s microphone, noise included. */
    internal fun mix(listener: SimulatedAudioIo, first: Long, out: FloatArray) = synchronized(lock) {
        for (i in out.indices) out[i] = (noiseRms * gaussian(listener.random)).toFloat()
        val end = first + out.size
        for (source in nodes) {
            val path = pathOf(source.index, listener.index)
            if (path.gain == 0f) continue
            for (seg in source.segments) {
                val segStart = seg.start + path.delaySamples
                val segEnd = segStart + seg.data.size
                if (segEnd <= first || segStart >= end) continue
                val from = maxOf(first, segStart)
                val to = minOf(end, segEnd)
                for (n in from until to) out[(n - first).toInt()] += path.gain * seg.data[(n - segStart).toInt()]
            }
        }
        prune(first)
    }

    private fun prune(before: Long) {
        val horizon = before - PRUNE_SAMPLES
        for (node in nodes) node.segments.removeAll { it.start + it.data.size < horizon }
    }

    internal class Segment(val start: Long, val data: FloatArray)

    private companion object {
        const val SAMPLE_RATE = 48_000
        const val DEFAULT_GAIN = 0.3
        const val PRUNE_SAMPLES = 10L * SAMPLE_RATE
        val SELF_PATH = Path(1f, 0)
        val DEFAULT_PATH = Path(DEFAULT_GAIN.toFloat(), 96)

        fun gaussian(rnd: Random): Double {
            val u1 = rnd.nextDouble().coerceAtLeast(1e-300)
            return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * rnd.nextDouble())
        }
    }
}

/**
 * One node of a [SimulatedAudioMedium]. Its [input] emits a 960-sample chunk every 20 ms of virtual time while
 * started; [play] returns once the samples have left the speaker (output latency included).
 */
public class SimulatedAudioIo internal constructor(
    private val medium: SimulatedAudioMedium,
    internal val index: Int,
    /** Diagnostic name. */
    public val name: String,
    internal val random: Random,
) : AudioIo {
    internal val segments = mutableListOf<SimulatedAudioMedium.Segment>()

    @Volatile private var running = false

    override val sampleRate: Int get() = medium.sampleRate

    override val input: Flow<FloatArray> = flow {
        var next = (medium.nowSample() / CHUNK) * CHUNK
        while (running) {
            val dueMs = (next + CHUNK) * 1000 / medium.sampleRate
            val wait = dueMs - medium.nowMs()
            if (wait > 0) delay(wait)
            if (!running) break
            val chunk = FloatArray(CHUNK)
            medium.mix(this@SimulatedAudioIo, next, chunk)
            next += CHUNK
            emit(chunk)
        }
    }

    override suspend fun play(samples: FloatArray) {
        medium.schedule(this, samples)
        val durationMs = (samples.size * 1000L + medium.sampleRate - 1) / medium.sampleRate
        delay(medium.outputLatencyMs + durationMs)
    }

    override suspend fun start() {
        running = true
    }

    override suspend fun stop() {
        running = false
    }

    override fun toString(): String = "SimulatedAudioIo($name)"

    private companion object {
        const val CHUNK = 960
    }
}
