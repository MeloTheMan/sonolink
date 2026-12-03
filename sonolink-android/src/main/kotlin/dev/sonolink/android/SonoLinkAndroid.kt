package dev.sonolink.android

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.sonolink.android.audio.AndroidAudioIo
import dev.sonolink.core.api.LinkState
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.core.phy.FrameModulator
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.radio.ModemRadio
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Locale
import kotlin.random.Random

/**
 * Android entry point of the SonoLink SDK: builds a [SonoLink] on the phone's speaker and microphone.
 *
 * ```
 * val link = SonoLinkAndroid.create(context, SonoLinkConfig(deviceName = "Ana", appTag = 0x20))
 * link.start()   // throws SecurityException without RECORD_AUDIO
 * ```
 */
object SonoLinkAndroid {
    /** Sample rate used for both capture and playback. */
    const val SAMPLE_RATE_HZ: Int = 48_000

    /** Monotonic clock backed by `SystemClock.elapsedRealtime()`, which keeps counting in deep sleep. */
    val clock: Clock = Clock { SystemClock.elapsedRealtime() }

    /** [SonoLogger] that writes to `android.util.Log` with tag `SonoLink`. The core never logs payload bytes. */
    val logger: SonoLogger = object : SonoLogger {
        override fun debug(message: String) {
            Log.d(TAG, message)
        }

        override fun warn(message: String) {
            Log.w(TAG, message)
        }
    }

    /**
     * Builds the full stack: [AndroidAudioIo] → [ModemRadio] → [SonoLink], with the system monotonic clock and a
     * `SecureRandom`-seeded random source. Demodulation and the protocol each run on one thread at a time of
     * `Dispatchers.Default`. The link pauses when the process goes to the background (microphone released,
     * session kept) and resumes when it comes back. The returned link is stopped: call [SonoLink.start].
     */
    fun create(context: Context, config: SonoLinkConfig, logger: SonoLogger = this.logger): SonoLink {
        val appContext = context.applicationContext
        val protocolScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val modemScope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val radio = ModemRadio(
            audio = AndroidAudioIo(appContext, profileLabel = config.profile.name),
            profile = config.profile,
            outputLevel = config.outputLevel,
            scope = modemScope,
            clock = clock,
            logger = logger,
        )
        val link = SonoLink(radio, config, protocolScope, clock, Random(SecureRandom().nextLong()), logger)
        val observer = bindToProcessLifecycle(link, protocolScope)
        synchronized(created) { created[link] = Created(observer, listOf(protocolScope, modemScope)) }
        return link
    }

    /**
     * Stops a link built by [create] (leaving its session), unbinds it from the process lifecycle and cancels its
     * coroutines. The link is unusable afterwards.
     */
    suspend fun dispose(link: SonoLink) {
        link.stop()
        val entry = synchronized(created) { created.remove(link) } ?: return
        onMain { ProcessLifecycleOwner.get().lifecycle.removeObserver(entry.observer) }
        entry.scopes.forEach { it.cancel() }
    }

    /**
     * Sound check (S-R13.6): for each of [profiles], plays one known frame on the speaker and tries to decode it
     * from the device's own microphone, which shows whether this phone can send and hear that profile at the
     * current media volume. Takes about 2 s per profile and opens the microphone itself, so it throws
     * [IllegalStateException] while a link built by [create] is running. [outputLevel] is the modem peak level, as
     * in [SonoLinkConfig]. Throws [SecurityException] without `RECORD_AUDIO`.
     */
    suspend fun soundCheck(
        context: Context,
        profiles: List<Profile> = SoundCheck.PREFERENCE,
        outputLevel: Float = 0.5f,
    ): SoundCheckReport = coroutineScope {
        check(synchronized(created) { created.keys.none { it.state.value == LinkState.RUNNING } }) {
            "Stop the running SonoLink link before the sound check"
        }
        val results = LinkedHashMap<Profile, ProfileCheck>()
        for (profile in profiles) {
            val audio = AndroidAudioIo(context.applicationContext, profileLabel = "sound check ${profile.name}")
            val chunks = mutableListOf<FloatArray>()
            audio.start()
            try {
                val collector = launch(Dispatchers.Default) {
                    audio.input.collect { synchronized(chunks) { chunks += it } }
                }
                delay(SoundCheck.LEAD_MS)
                audio.play(FrameModulator(profile, outputLevel).modulate(SoundCheck.probe(profile)))
                delay(SoundCheck.TAIL_MS)
                collector.cancel()
            } finally {
                withContext(NonCancellable) { audio.stop() }
            }
            val captured = SoundCheck.concat(synchronized(chunks) { chunks.toList() })
            val check = withContext(Dispatchers.Default) { SoundCheck.evaluate(profile, captured) }
            val peak = String.format(Locale.ROOT, "%.2f", check.peakCorrelation)
            Log.d(TAG, "sound check ${profile.name}: ok=${check.ok}, peak=$peak")
            results[profile] = check
        }
        SoundCheckReport(results)
    }

    /** Current media volume as a fraction of its maximum, in [0, 1], for "turn the volume up" hints. */
    fun mediaVolumeRatio(context: Context): Float {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val stream = AudioManager.STREAM_MUSIC
        return VolumeRatio.of(am.getStreamVolume(stream), am.getStreamMaxVolume(stream))
    }

    private class Created(val observer: DefaultLifecycleObserver, val scopes: List<CoroutineScope>)

    private val created = HashMap<SonoLink, Created>()

    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else Handler(Looper.getMainLooper()).post(action)
    }

    private fun bindToProcessLifecycle(link: SonoLink, scope: CoroutineScope): DefaultLifecycleObserver {
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                scope.launch { link.pause() }
            }

            override fun onStart(owner: LifecycleOwner) {
                scope.launch { runCatching { link.resume() }.onFailure { Log.w(TAG, "resume failed: $it") } }
            }
        }
        onMain { ProcessLifecycleOwner.get().lifecycle.addObserver(observer) }
        return observer
    }

    private const val TAG = "SonoLink"
}

/** Pure volume arithmetic, unit-tested on the JVM. */
internal object VolumeRatio {
    /** [volume] over [max], clamped to [0, 1]; 0 when [max] is not positive. */
    fun of(volume: Int, max: Int): Float = if (max <= 0) 0f else (volume.toFloat() / max).coerceIn(0f, 1f)
}
