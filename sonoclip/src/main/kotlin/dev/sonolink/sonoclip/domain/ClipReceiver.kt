package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.SonoLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * A clip received from another member.
 *
 * @property from sender name.
 * @property text clip text.
 * @property sensitive the sender marked it as sensitive.
 * @property atMs reception time, in the link clock.
 */
class ReceivedClip(val from: String, val text: String, val sensitive: Boolean, val atMs: Long) {
    override fun toString(): String = "ReceivedClip(from=$from, ${text.length} chars, sensitive=$sensitive)"
}

/**
 * Collects the clip messages of the current group (design §5, K-R3.1, 3.3): decodes them, adds them to [history]
 * and emits them on [received]. Follows the link's current session, so a new group is collected as soon as the
 * coordinator joins or creates it. Messages that do not decode are ignored.
 */
class ClipReceiver(private val link: SonoLink, private val scope: CoroutineScope, private val history: History) {
    private val receivedFlow = MutableSharedFlow<ReceivedClip>(extraBufferCapacity = History.CAPACITY)
    private var job: Job? = null

    /** Clips as they arrive (for the clipboard write and the snackbar). */
    val received: SharedFlow<ReceivedClip> = receivedFlow.asSharedFlow()

    /** Starts collecting; idempotent. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            link.currentSession.collectLatest { session ->
                session?.incoming?.collect { msg ->
                    val clip = ClipCodec.decode(msg.data) ?: return@collect
                    history.add(HistoryEntry(msg.from.name, clip.text, clip.sensitive, msg.receivedAtMs))
                    receivedFlow.emit(ReceivedClip(msg.from.name, clip.text, clip.sensitive, msg.receivedAtMs))
                }
            }
        }
    }

    /** Stops collecting. */
    fun stop() {
        job?.cancel()
        job = null
    }
}
