package dev.sonolink.android

import android.os.SystemClock
import dev.sonolink.core.util.Clock

/**
 * Android entry point of the SonoLink SDK.
 *
 * For now it only holds the audio constants and the Android [Clock]; the factory that wires the audio layer to the
 * core comes with the audio layer itself.
 */
object SonoLinkAndroid {
    /** Sample rate used for both capture and playback. */
    const val SAMPLE_RATE_HZ: Int = 48_000

    /** Monotonic clock backed by `SystemClock.elapsedRealtime()`, which keeps counting in deep sleep. */
    val clock: Clock = Clock { SystemClock.elapsedRealtime() }
}
