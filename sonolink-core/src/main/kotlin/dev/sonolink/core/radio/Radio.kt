package dev.sonolink.core.radio

import dev.sonolink.core.phy.Profile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Raw audio input and output of one device: a microphone stream and a speaker. Implemented by the Android audio
 * layer and by [dev.sonolink.core.sim.SimulatedAudioIo].
 */
public interface AudioIo {
    /** Sample rate of [input] and [play], always 48,000 Hz in this SDK. */
    public val sampleRate: Int

    /** Microphone samples in [-1, 1], in chunks of any size, while started. The last sample is the newest. */
    public val input: Flow<FloatArray>

    /** Plays [samples] and returns when they have been played. */
    public suspend fun play(samples: FloatArray)

    /** Opens the microphone and the speaker. */
    public suspend fun start()

    /** Releases the microphone and the speaker. */
    public suspend fun stop()
}

/**
 * Frame-level radio: transmits whole frames and reports received frames and channel activity. Implemented by
 * [ModemRadio] (real waveforms) and by the frame-level simulator.
 */
public interface Radio {
    /** Acoustic profile in use. */
    public val profile: Profile

    /** Frames received from other devices. Frames of this device's own transmissions are never emitted. */
    public val received: Flow<RxFrame>

    /** Carrier-sense state, updated as audio arrives. */
    public val channel: StateFlow<ChannelState>

    /** Airtime in milliseconds of a frame of [length] bytes. */
    public fun airtimeMs(length: Int): Long

    /** Transmits [frame] (1..160 bytes); suspends for the whole airtime. */
    public suspend fun transmit(frame: ByteArray)

    /** Starts reception (and opens the audio device). */
    public suspend fun start()

    /** Stops reception and releases the audio device. */
    public suspend fun stop()
}
