package dev.sonolink.core.util

/**
 * Logging hook of the SDK. The core never logs payload bytes, passphrases or keys; messages carry frame-level
 * facts only (lengths, sync peaks, CRC results, timings). The Android layer bridges it to `android.util.Log`.
 */
public interface SonoLogger {
    /** Frequent diagnostic message. */
    public fun debug(message: String)

    /** Unexpected but recoverable situation. */
    public fun warn(message: String)

    /** Default implementations. */
    public companion object {
        /** Discards every message. */
        public val NONE: SonoLogger = object : SonoLogger {
            override fun debug(message: String) = Unit
            override fun warn(message: String) = Unit
        }
    }
}
