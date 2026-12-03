package dev.sonolink.android.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.util.Log
import androidx.core.content.ContextCompat
import dev.sonolink.core.radio.AudioIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [AudioIo] on the phone's microphone and speaker: `AudioRecord` and `AudioTrack` at 48 kHz mono PCM 16-bit.
 *
 * Capture runs on a dedicated thread that reads [AudioBuffers.READ_SAMPLES] samples at a time and emits them as
 * float chunks on [input]. Playback uses a streaming `AudioTrack` kept open while started; [play] returns once the
 * playback head has passed the last written sample. [stop] releases both, so the microphone indicator goes off.
 * [profileLabel] (the modem profile name) is only used in the `audio started` log line.
 */
class AndroidAudioIo(context: Context, private val profileLabel: String? = null) : AudioIo {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val lifecycle = Mutex()
    private val inputFlow = MutableSharedFlow<FloatArray>(
        extraBufferCapacity = INPUT_BUFFER_CHUNKS,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    private var record: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    private var captureThread: Thread? = null

    @Volatile private var capturing = false
    private var framesWritten = 0

    override val sampleRate: Int = SAMPLE_RATE

    override val input: Flow<FloatArray> = inputFlow.asSharedFlow()

    /** The capture source chosen for this device. */
    val captureSource: CaptureSource
        get() = CaptureSource.choose(
            audioManager.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED),
        )

    override suspend fun start() {
        lifecycle.withLock {
            if (record != null) return
            if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                throw SecurityException("RECORD_AUDIO permission required")
            }
            val source = captureSource
            val newRecord = openRecord(source)
            val newTrack = try {
                openTrack()
            } catch (e: Exception) {
                newRecord.release()
                throw e
            }
            record = newRecord
            track = newTrack
            framesWritten = 0
            newTrack.play()
            newRecord.startRecording()
            capturing = true
            captureThread = Thread({ captureLoop(newRecord) }, "SonoLink-capture").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
            Log.d(TAG, "audio started, source=$source" + (profileLabel?.let { ", profile=$it" } ?: ""))
        }
    }

    override suspend fun stop() {
        lifecycle.withLock {
            val oldRecord = record ?: return
            capturing = false
            withContext(Dispatchers.IO) {
                runCatching { oldRecord.stop() }
                captureThread?.join(JOIN_TIMEOUT_MS)
                oldRecord.release()
                track?.let { t ->
                    runCatching { t.pause() }
                    runCatching { t.flush() }
                    t.release()
                }
            }
            captureThread = null
            record = null
            track = null
            Log.d(TAG, "audio stopped")
        }
    }

    override suspend fun play(samples: FloatArray) {
        val t = track ?: return
        val pcm = Pcm.toShort(samples)
        val target = withContext(Dispatchers.IO) {
            var offset = 0
            while (offset < pcm.size) {
                val n = t.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                if (n <= 0) break
                offset += n
            }
            framesWritten += offset
            framesWritten
        }
        // write() returns once the samples are queued; wait for the speaker to have played them.
        val maxWaitMs = samples.size * 1000L / SAMPLE_RATE + PLAY_WAIT_MARGIN_MS
        var waitedMs = 0L
        while (waitedMs < maxWaitMs) {
            if (track !== t) return // stopped meanwhile: the track is released
            val head = runCatching { t.playbackHeadPosition }.getOrNull() ?: return
            if (AudioBuffers.playedPast(head, target)) return
            delay(PLAY_POLL_MS)
            waitedMs += PLAY_POLL_MS
        }
        Log.w(TAG, "playback head did not reach the end of the frame")
    }

    private fun openRecord(source: CaptureSource): AudioRecord {
        val minSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minSize > 0) { "48 kHz mono capture not supported" }
        val r = try {
            AudioRecord(
                source.androidSource, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, AudioBuffers.bufferBytes(minSize),
            )
        } catch (e: SecurityException) {
            throw SecurityException("RECORD_AUDIO permission required", e)
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            error("AudioRecord could not be opened")
        }
        return r
    }

    private fun openTrack(): AudioTrack {
        val minSize = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        check(minSize > 0) { "48 kHz mono playback not supported" }
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build(),
            )
            .setBufferSizeInBytes(AudioBuffers.bufferBytes(minSize))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            t.release()
            error("AudioTrack could not be opened")
        }
        return t
    }

    private fun captureLoop(r: AudioRecord) {
        val shorts = ShortArray(AudioBuffers.READ_SAMPLES)
        while (capturing) {
            val n = r.read(shorts, 0, shorts.size)
            if (n < 0) {
                if (capturing) Log.w(TAG, "capture read failed: $n")
                break
            }
            if (n == 0) continue
            val chunk = FloatArray(n)
            Pcm.toFloat(shorts, n, chunk)
            // A consumer more than INPUT_BUFFER_CHUNKS behind loses the oldest chunks (shows as a sync loss).
            inputFlow.tryEmit(chunk)
        }
    }

    private companion object {
        const val TAG = "SonoLink"
        const val SAMPLE_RATE = 48_000
        const val INPUT_BUFFER_CHUNKS = 250 // 5 s of 20 ms chunks
        const val JOIN_TIMEOUT_MS = 500L
        const val PLAY_POLL_MS = 10L
        const val PLAY_WAIT_MARGIN_MS = 1_000L
    }
}
