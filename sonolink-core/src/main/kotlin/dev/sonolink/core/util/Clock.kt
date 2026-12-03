package dev.sonolink.core.util

/**
 * Monotonic time source in milliseconds.
 *
 * Core code never reads the system clock directly: it receives a [Clock] so that tests can drive time
 * with the coroutine test scheduler (`Clock { testScheduler.currentTime }`). On Android the
 * implementation is `SystemClock.elapsedRealtime()`.
 */
public fun interface Clock {
    /** Current monotonic time in milliseconds. Only differences between two readings are meaningful. */
    public fun nowMs(): Long
}
