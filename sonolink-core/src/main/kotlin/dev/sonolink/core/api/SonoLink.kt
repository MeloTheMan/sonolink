package dev.sonolink.core.api

import dev.sonolink.core.radio.Radio
import dev.sonolink.core.session.SessionManager
import dev.sonolink.core.transport.Transport
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.random.Random

/**
 * Entry point of the SDK: one device on the acoustic channel, holding at most one [Session] at a time.
 *
 * The same API runs on the phone's speaker and microphone (`SonoLinkAndroid.create`) and on simulated media in
 * JVM tests ([dev.sonolink.core.sim.SimulatedRoom]). Everything runs in [scope]; time comes from [clock] and every
 * random choice from [random], so a simulated room in virtual time is deterministic.
 *
 * ```
 * val link = SonoLink(radio, SonoLinkConfig(deviceName = "Ana", appTag = 0x20), scope, clock, Random(seed))
 * link.start()
 * val session = link.createSession(SessionOptions(name = "Kitchen table"))
 * session.broadcast("hello".encodeToByteArray())
 * ```
 *
 * @property config configuration of this device.
 */
public class SonoLink(
    private val radio: Radio,
    public val config: SonoLinkConfig,
    scope: CoroutineScope,
    clock: Clock,
    random: Random,
    logger: SonoLogger = SonoLogger.NONE,
) {
    private val manager = SessionManager(radio, config, scope, clock, random, logger)
    private val lifecycle = Mutex()
    private val stateFlow = MutableStateFlow(LinkState.STOPPED)

    /** This device's 16-bit address (random, re-drawn outside sessions if another device uses it). */
    public val address: Address get() = manager.address

    /** Whether the link is stopped, running or paused. */
    public val state: StateFlow<LinkState> = stateFlow.asStateFlow()

    /** Sessions of [SonoLinkConfig.appTag] heard recently (the current session excluded). */
    public val discoveredSessions: StateFlow<List<SessionInfo>> get() = manager.discovered

    /** The session this device is in, or null. */
    public val currentSession: StateFlow<Session?> get() = manager.current

    /** Membership and link events. */
    public val events: SharedFlow<SonoEvent> get() = manager.events

    /**
     * Opens the audio device and starts listening. Throws [SecurityException] if the microphone permission is
     * missing; another audio failure emits [SonoEvent.LinkError] and leaves the link stopped. When paused, resumes.
     */
    public suspend fun start() {
        lifecycle.withLock {
            when (stateFlow.value) {
                LinkState.RUNNING -> return
                LinkState.PAUSED -> {
                    if (startRadio()) {
                        manager.setPaused(false)
                        stateFlow.value = LinkState.RUNNING
                    }
                }
                LinkState.STOPPED -> {
                    if (startRadio()) {
                        manager.start()
                        stateFlow.value = LinkState.RUNNING
                    }
                }
            }
        }
    }

    /** Leaves the current session (announcing it when running) and releases the audio device. */
    public suspend fun stop() {
        lifecycle.withLock {
            if (stateFlow.value == LinkState.STOPPED) return
            manager.stop()
            radio.stop()
            manager.setPaused(false)
            stateFlow.value = LinkState.STOPPED
        }
    }

    /** Releases the audio device but keeps the session (for the app going to the background). */
    public suspend fun pause() {
        lifecycle.withLock {
            if (stateFlow.value != LinkState.RUNNING) return
            manager.setPaused(true)
            radio.stop()
            stateFlow.value = LinkState.PAUSED
        }
    }

    /** Reopens the audio device after [pause]; members count as just heard. */
    public suspend fun resume() {
        if (state.value == LinkState.PAUSED) start()
    }

    /** Creates a session with this device as its only member. Throws if already in or joining a session. */
    public suspend fun createSession(options: SessionOptions): Session {
        check(state.value != LinkState.STOPPED) { "start() the link first" }
        return manager.createSession(options)
    }

    /**
     * Joins the discovered session [info], with its [passphrase] when it is protected (an empty passphrase counts
     * as none). Throws if already in or joining a session.
     */
    public suspend fun joinSession(info: SessionInfo, passphrase: String? = null): JoinResult {
        check(state.value != LinkState.STOPPED) { "start() the link first" }
        return manager.joinSession(info, passphrase)
    }

    /**
     * Estimated duration in milliseconds of a reliable send of [bytes] to [recipients] members, in the current
     * session (sealed frames are 10 bytes longer in a protected one).
     */
    public fun estimateSendMs(bytes: Int, recipients: Int): Long {
        val sealed = currentSession.value?.info?.value?.protected == true
        return Transport.estimateMs(bytes, recipients, config.timing, sealed) { radio.airtimeMs(it) }
    }

    private suspend fun startRadio(): Boolean = try {
        radio.start()
        true
    } catch (e: SecurityException) {
        throw e
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        manager.emit(SonoEvent.LinkError(e.message ?: e.javaClass.simpleName))
        false
    }
}
