package dev.sonolink.core.phy

/** Outcome of one detected sync peak. */
public sealed interface DemodResult {
    /** Sample index of the frame start (chirp start) in the analysed buffer or stream. */
    public val startSample: Long

    /** Normalized sync correlation at the peak, in [0, 1]. */
    public val peak: Float

    /** A frame whose header CRC-8 matched; [data] is the decoded body (its integrity is checked above the modem). */
    public class Frame(
        public val data: ByteArray,
        override val startSample: Long,
        override val peak: Float,
    ) : DemodResult {
        /** Sample index just after the frame (start + airtime). */
        public val endSample: Long get() = startSample + FrameFormat.airtimeSamples(data.size)

        override fun toString(): String = "Frame(len=${data.size}, start=$startSample, peak=$peak)"
    }

    /** A sync peak whose header failed the CRC-8 or range check: a failed detection, not a packet. */
    public data class HeaderFailed(override val startSample: Long, override val peak: Float) : DemodResult

    /** A valid header whose body could not be decoded, normally because it runs past the end of the buffer. */
    public data class Truncated(override val startSample: Long, override val peak: Float, val length: Int) :
        DemodResult
}

/**
 * Frame demodulator on a complete buffer (design §3.3): sync search, tone energies, noise estimate, soft bits,
 * header CRC-8, body decoding. Never throws on received samples. Not thread-safe; use one instance per thread.
 *
 * @property profile acoustic profile of the frames to decode.
 * @property syncThreshold normalized correlation above which a sync peak is searched.
 */
public class FrameDemodulator(
    public val profile: Profile,
    public val syncThreshold: Float = DEFAULT_SYNC_THRESHOLD,
) {
    private val demapper = SymbolDemapper(profile)

    /** Normalized sync correlation for every lag of [buffer] (the candidate frame start at each sample). */
    public fun correlate(buffer: FloatArray): FloatArray {
        val ncc = FloatArray(buffer.size)
        val detector = SyncDetector(profile, { lag, value -> if (lag < ncc.size) ncc[lag.toInt()] = value })
        detector.push(buffer, 0, buffer.size)
        detector.pushZeros(SyncDetector.FLUSH_SAMPLES)
        return ncc
    }

    /**
     * Finds and decodes every frame of [buffer], in order. After a frame the search resumes at its end; after a
     * failed header it resumes 2,048 samples after the false peak.
     */
    public fun decodeAll(buffer: FloatArray): List<DemodResult> {
        val ncc = correlate(buffer)
        val results = mutableListOf<DemodResult>()
        var i = 0
        while (i < ncc.size) {
            if (ncc[i] < syncThreshold) {
                i++
                continue
            }
            var peakIndex = i
            val windowEnd = minOf(ncc.size, i + FrameFormat.CHIRP_SAMPLES)
            for (j in i until windowEnd) if (ncc[j] > ncc[peakIndex]) peakIndex = j
            val result = decodeAt(buffer, peakIndex, ncc[peakIndex])
            results += result
            i = when (result) {
                is DemodResult.Frame -> result.endSample.toInt()
                is DemodResult.Truncated -> ncc.size
                is DemodResult.HeaderFailed -> peakIndex + FrameFormat.CHIRP_SAMPLES
            }
        }
        return results
    }

    /** Decodes the frame that starts at [start] of [buffer]; [peak] is only reported back. */
    public fun decodeAt(buffer: FloatArray, start: Int, peak: Float = 1f): DemodResult {
        if (start < 0 || start + FrameFormat.BODY_OFFSET > buffer.size) {
            return DemodResult.HeaderFailed(start.toLong(), peak)
        }
        val headerEnergies = FloatArray(FrameFormat.HEADER_SYMBOLS * FrameFormat.TONES)
        for (s in 0 until FrameFormat.HEADER_SYMBOLS) {
            demapper.analyze(buffer, start + FrameFormat.HEADER_OFFSET + s * FrameFormat.SYMBOL_SAMPLES,
                headerEnergies, s * FrameFormat.TONES)
        }
        val length = decodeHeader(headerEnergies) ?: return DemodResult.HeaderFailed(start.toLong(), peak)
        val symbols = FrameFormat.bodySymbols(length)
        if (start + FrameFormat.BODY_OFFSET + symbols * FrameFormat.SYMBOL_SAMPLES > buffer.size) {
            return DemodResult.Truncated(start.toLong(), peak, length)
        }
        val energies = FloatArray((FrameFormat.HEADER_SYMBOLS + symbols) * FrameFormat.TONES)
        headerEnergies.copyInto(energies)
        for (s in 0 until symbols) {
            demapper.analyze(buffer, start + FrameFormat.BODY_OFFSET + s * FrameFormat.SYMBOL_SAMPLES,
                energies, (FrameFormat.HEADER_SYMBOLS + s) * FrameFormat.TONES)
        }
        val data = decodeBody(energies, length) ?: return DemodResult.Truncated(start.toLong(), peak, length)
        return DemodResult.Frame(data, start.toLong(), peak)
    }

    internal fun decodeHeader(energies: FloatArray): Int? {
        val noise = demapper.noise(energies, 0, FrameFormat.HEADER_SYMBOLS)
        return FrameCoding.decodeHeader(demapper.softBits(energies, 0, FrameFormat.HEADER_SYMBOLS, noise))
    }

    /** [energies] holds the header symbols followed by every body symbol. */
    internal fun decodeBody(energies: FloatArray, length: Int): ByteArray? {
        val symbols = FrameFormat.bodySymbols(length)
        val noise = demapper.noise(energies, 0, FrameFormat.HEADER_SYMBOLS + symbols)
        return FrameCoding.decodeBody(demapper.softBits(energies, FrameFormat.HEADER_SYMBOLS, symbols, noise), length)
    }

    /** Defaults. */
    public companion object {
        /** Default normalized correlation threshold of the sync search. */
        public const val DEFAULT_SYNC_THRESHOLD: Float = 0.40f
    }
}
