package dev.sonolink.sonoclip.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.core.api.SonoEvent
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.sonoclip.clipboard.AndroidClipboard
import dev.sonolink.sonoclip.domain.AutoShareDecision
import dev.sonolink.sonoclip.domain.AutoSharePolicy
import dev.sonolink.sonoclip.domain.ClipReceiver
import dev.sonolink.sonoclip.domain.GroupCoordinator
import dev.sonolink.sonoclip.domain.GroupStatus
import dev.sonolink.sonoclip.domain.History
import dev.sonolink.sonoclip.domain.HistoryEntry
import dev.sonolink.sonoclip.domain.ReceivedClip
import dev.sonolink.sonoclip.domain.RefuseReason
import dev.sonolink.sonoclip.domain.ShareController
import dev.sonolink.sonoclip.domain.SharePlan
import dev.sonolink.sonoclip.domain.ShareProgress
import dev.sonolink.sonoclip.settings.ClipSettings
import dev.sonolink.sonoclip.settings.ClipSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The screens of SonoClip. */
sealed interface Screen {
    /** Status, Share button and history. */
    data object Main : Screen

    /** Name, clipboard and sound settings. */
    data object Settings : Screen
}

/** A share waiting for the user's confirmation. */
class PendingConfirm(val plan: SharePlan.Ready) {
    /** Dialog title. */
    val title: String get() = plan.confirm?.let { ClipPresenter.confirmTitle(it) } ?: ""

    /** Dialog text. */
    val text: String
        get() = plan.confirm?.let { ClipPresenter.confirmText(it, plan.estimateMs, plan.recipients) } ?: ""
}

/** What the progress area shows. */
data class SendingView(val fraction: Float, val text: String)

/**
 * App state holder: owns the SonoLink link and, on top of it, the group coordinator, the clip receiver and the
 * share controller. The whole stack is rebuilt when the name, the group code or the sound profile changes; the
 * history survives.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ClipViewModel(application: Application) : AndroidViewModel(application) {
    /** One link with the domain objects built on it, all running in [scope]. */
    private class Stack(
        val link: SonoLink,
        val scope: CoroutineScope,
        val coordinator: GroupCoordinator,
        val share: ShareController,
    )

    private val store = ClipSettingsStore(application)
    private val clipboard = AndroidClipboard(application)
    private val history = History()
    private val autoShare = AutoSharePolicy()
    private val stackLock = Mutex()
    private val stack = MutableStateFlow<Stack?>(null)
    private var foreground = false
    private var recipients = 0

    private val _settings = MutableStateFlow(store.load())

    /** Current settings. */
    val settings: StateFlow<ClipSettings> = _settings.asStateFlow()

    private val _screen = MutableStateFlow<Screen>(Screen.Main)

    /** The screen to show. */
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _micGranted = MutableStateFlow(false)

    /** False while the microphone permission is missing; Main then shows an explanation. */
    val micGranted: StateFlow<Boolean> = _micGranted.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)

    /** A one-line message for a snackbar, or null. */
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _confirm = MutableStateFlow<PendingConfirm?>(null)

    /** A share waiting for confirmation, or null. */
    val confirm: StateFlow<PendingConfirm?> = _confirm.asStateFlow()

    private val _volumeHint = MutableStateFlow<String?>(null)

    /** "Turn the volume up" hint, or null. */
    val volumeHint: StateFlow<String?> = _volumeHint.asStateFlow()

    /** Received clips, newest first. */
    val entries: StateFlow<List<HistoryEntry>> = history.entries

    /** Group status. */
    val status: StateFlow<GroupStatus> = stack
        .flatMapLatest { it?.coordinator?.status ?: flowOf(GroupStatus.Looking) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, GroupStatus.Looking)

    private val _sending = MutableStateFlow<SendingView?>(null)

    /** Progress of the share in progress, or null. */
    val sending: StateFlow<SendingView?> = _sending.asStateFlow()

    init {
        viewModelScope.launch {
            stack.flatMapLatest { it?.share?.progress ?: flowOf(ShareProgress.Idle) }.collect { onProgress(it) }
        }
    }

    /** The activity is visible: start the link (with permission) and the group check (K-R7.2). */
    fun onForeground() {
        foreground = true
        if (!_micGranted.value) return
        viewModelScope.launch {
            stackLock.withLock {
                if (!foreground) return@launch
                val st = stack.value ?: build().also { stack.value = it }
                try {
                    st.link.start()
                } catch (e: SecurityException) {
                    _micGranted.value = false
                    return@launch
                }
                st.coordinator.start()
            }
        }
    }

    /** The activity is hidden: stop the group check. The SDK pauses its audio on its own. */
    fun onBackground() {
        foreground = false
        stack.value?.coordinator?.stop()
    }

    /** Records the microphone permission state and starts when it was just granted. */
    fun onPermission(granted: Boolean) {
        val was = _micGranted.value
        _micGranted.value = granted
        if (granted && !was && foreground) onForeground()
    }

    /** The activity is resumed: listen to clipboard changes for "Share every copy" (K-R6.1). */
    fun onResumed() {
        clipboard.listen { checkAutoShare() }
    }

    /** The activity is paused: stop listening to the clipboard. */
    fun onPaused() {
        clipboard.stopListening()
    }

    /** The window got the focus: Android 10+ lets the app read the clipboard now, so look for a new copy. */
    fun onFocusGained() {
        checkAutoShare()
    }

    /** Shares a new clipboard text on its own when "Share every copy" is on and the rules allow it. */
    private fun checkAutoShare() {
        val s = _settings.value
        if (!s.shareEveryCopy) return
        val share = stack.value?.share
        val read = clipboard.readText()
        val decision = autoShare.decide(true, read.text, read.sensitive) {
            share?.plan(read.text, read.sensitive, s.hasCode) ?: SharePlan.Refused(RefuseReason.Alone)
        }
        when (decision) {
            is AutoShareDecision.Share -> {
                start(decision.plan)
                _message.value = ClipPresenter.AUTO_SHARE_TEXT
            }
            is AutoShareDecision.Skip -> ClipPresenter.autoSkipText(decision.reason)?.let { _message.value = it }
        }
    }

    /** Updates the volume hint from the media volume ratio. */
    fun onVolumeRatio(ratio: Float) {
        _volumeHint.value = ClipPresenter.volumeHint(ratio)
    }

    /** Reads the clipboard and shares it, or asks for confirmation, or explains why not (K-R2.1-2.5). */
    fun shareClipboard() {
        val share = stack.value?.share
        if (share == null) {
            _message.value = if (_micGranted.value) "Starting the sound link\u2026" else "The microphone is needed"
            return
        }
        val read = clipboard.readText()
        when (val plan = share.plan(read.text, read.sensitive, hasCode = _settings.value.hasCode)) {
            is SharePlan.Refused -> _message.value = ClipPresenter.refuseText(plan.reason)
            is SharePlan.Ready -> if (plan.confirm != null) _confirm.value = PendingConfirm(plan) else start(plan)
        }
    }

    /** The user confirmed the pending share. */
    fun confirmShare() {
        val pending = _confirm.value ?: return
        _confirm.value = null
        start(pending.plan)
    }

    /** The user declined the pending share. */
    fun dismissConfirm() {
        _confirm.value = null
    }

    /** Stops the share in progress (K-R2.6). */
    fun cancelShare() {
        stack.value?.share?.cancel()
    }

    /** Copies a history entry back into the clipboard. */
    fun copy(entry: HistoryEntry) {
        autoShare.onOwnWrite(entry.text)
        clipboard.write(entry.text, entry.sensitive)
        _message.value = "Copied"
    }

    /** Opens the settings. */
    fun openSettings() {
        _screen.value = Screen.Settings
    }

    /** Back to the main screen. */
    fun openMain() {
        _screen.value = Screen.Main
    }

    /** Saves settings; a new name, code or profile rebuilds the link and forms a group again (K-R5.3). */
    fun updateSettings(draft: ClipSettings) {
        val old = _settings.value
        val next = draft.copy(
            name = ClipSettings.cleanName(draft.name) ?: old.name,
            groupCode = ClipSettings.cleanCode(draft.groupCode),
        )
        _screen.value = Screen.Main
        if (next == old) return
        _settings.value = next
        store.save(next)
        if (next.shareEveryCopy != old.shareEveryCopy) {
            autoShare.reset()
            checkAutoShare() // turned on: the clip already there is the baseline, not shared
        }
        if (!old.needsNewLink(next)) return
        viewModelScope.launch {
            stackLock.withLock {
                val st = stack.value ?: return@launch
                stack.value = null
                st.scope.cancel()
                SonoLinkAndroid.dispose(st.link)
            }
            if (foreground) onForeground()
        }
    }

    /** Clears the snackbar message. */
    fun messageShown() {
        _message.value = null
    }

    private fun start(plan: SharePlan.Ready) {
        val share = stack.value?.share ?: return
        recipients = plan.recipients
        if (!share.start(plan)) _message.value = ClipPresenter.refuseText(RefuseReason.Busy)
    }

    private fun onProgress(p: ShareProgress) {
        when (p) {
            ShareProgress.Idle -> _sending.value = null
            is ShareProgress.Sending ->
                _sending.value = SendingView(p.fraction, ClipPresenter.sendingText(p.estimateMs, recipients))
            is ShareProgress.Done -> {
                _sending.value = null
                _message.value = ClipPresenter.resultText(p.failedNames)
                stack.value?.share?.dismiss()
            }
            ShareProgress.Cancelled -> {
                _sending.value = null
                _message.value = "Sharing cancelled"
                stack.value?.share?.dismiss()
            }
        }
    }

    private fun onReceived(clip: ReceivedClip) {
        val copy = _settings.value.replaceClipboard
        if (copy) {
            autoShare.onOwnWrite(clip.text)
            clipboard.write(clip.text, clip.sensitive)
        }
        _message.value = ClipPresenter.receivedText(clip.from, copy)
    }

    private fun build(): Stack {
        val s = _settings.value
        val config = SonoLinkConfig(deviceName = s.name, appTag = APP_TAG, profile = s.profile)
        val link = SonoLinkAndroid.create(getApplication(), config)
        val parent = viewModelScope.coroutineContext
        val scope = CoroutineScope(parent + SupervisorJob(parent[Job]))
        val coordinator = GroupCoordinator(link, scope, SonoLinkAndroid.clock, passphrase = s.groupCode)
        val receiver = ClipReceiver(link, scope, history)
        receiver.start()
        scope.launch { receiver.received.collect { onReceived(it) } }
        scope.launch {
            link.events.collect { ev ->
                if (ev is SonoEvent.LinkError) _message.value = "Audio problem: ${ev.message}"
            }
        }
        return Stack(link, scope, coordinator, ShareController({ link.currentSession.value }, link, scope))
    }

    override fun onCleared() {
        val st = stack.value ?: return
        stack.value = null
        st.scope.cancel()
        // viewModelScope is cancelled here; leave the group and release the microphone on another scope.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { SonoLinkAndroid.dispose(st.link) }
    }

    private companion object {
        /** SonoLink app tag of SonoClip. */
        const val APP_TAG = 0x10
    }
}
