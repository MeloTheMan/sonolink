package dev.sonolink.core.phy

/**
 * In-band energy detector (design §3.4): energy per 20 ms block of the band-passed stream, noise floor = median
 * of the last 100 blocks, busy while a block exceeds the floor by [thresholdRatio] (8 dB = 6.3).
 * Allocation-free after construction.
 */
internal class EnergyDetector(
    private val blockSamples: Int = FrameFormat.SYMBOL_SAMPLES,
    private val historySize: Int = 100,
    private val thresholdRatio: Double = 6.3,
    private val minHistory: Int = 10,
) : BandSink {
    private val history = DoubleArray(historySize)
    private val sorted = DoubleArray(historySize)
    private var historyCount = 0
    private var historyNext = 0
    private var acc = 0.0
    private var accCount = 0

    /** True while the last complete block was above the floor. */
    var busy: Boolean = false
        private set

    /** Index (in band-passed stream samples) just after the last complete block. */
    var lastBlockEnd: Long = 0L
        private set

    override fun onBand(samples: DoubleArray, offset: Int, length: Int, firstIndex: Long) {
        for (i in offset until offset + length) {
            acc += samples[i] * samples[i]
            accCount++
            if (accCount == blockSamples) {
                closeBlock(acc)
                lastBlockEnd = firstIndex + (i - offset) + 1
                acc = 0.0
                accCount = 0
            }
        }
    }

    private fun closeBlock(energy: Double) {
        busy = if (historyCount >= minHistory) {
            history.copyInto(sorted, 0, 0, historyCount)
            java.util.Arrays.sort(sorted, 0, historyCount)
            val floor = sorted[historyCount / 2]
            energy > floor * thresholdRatio
        } else {
            false
        }
        history[historyNext] = energy
        historyNext = (historyNext + 1) % historySize
        if (historyCount < historySize) historyCount++
    }
}
