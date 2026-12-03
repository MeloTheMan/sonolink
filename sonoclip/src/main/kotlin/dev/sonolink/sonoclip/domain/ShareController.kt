package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SonoLink
import dev.sonolink.sonoclip.domain.ClipCodec.EncodeResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Why a share is refused. */
sealed interface RefuseReason {
    /** The clipboard is empty or holds no text. */
    data object Empty : RefuseReason

    /** No other phone in the group. */
    data object Alone : RefuseReason

    /** The text exceeds [limit]. */
    data class TooLong(val limit: ClipCodec.Limit) : RefuseReason

    /** A share is already in progress. */
    data object Busy : RefuseReason
}

/** Why a share asks for confirmation first. */
enum class ConfirmReason {
    /** The estimate exceeds [ShareController.CONFIRM_ABOVE_MS]. */
    LONG_TRANSFER,

    /** The clip is sensitive and the group has no code. */
    SENSITIVE_WITHOUT_CODE,
}

/** Result of [ShareController.plan]. */
sealed interface SharePlan {
    /**
     * A share that can start, possibly after a confirmation.
     *
     * @property bytes the clip message.
     * @property recipients number of other members.
     * @property estimateMs SDK estimate of the send duration.
     * @property confirm reason to ask first, or null.
     * @property session the group to send to.
     */
    class Ready(
        val bytes: ByteArray,
        val recipients: Int,
        val estimateMs: Long,
        val confirm: ConfirmReason?,
        val session: Session,
    ) : SharePlan {
        override fun toString(): String = "Ready(${bytes.size} B, $recipients recipients, ${estimateMs} ms, $confirm)"
    }

    /** The share is refused for [reason]. */
    data class Refused(val reason: RefuseReason) : SharePlan
}

/** State of the current share. */
sealed interface ShareProgress {
    /** Nothing in progress. */
    data object Idle : ShareProgress

    /** Sending: [fraction] of the fragments acknowledged by everyone, out of an [estimateMs] send. */
    data class Sending(val fraction: Float, val estimateMs: Long) : ShareProgress

    /** Finished; [failedNames] did not receive the clip (empty: sent to all). */
    data class Done(val failedNames: List<String>) : ShareProgress

    /** Stopped by the user. */
    data object Cancelled : ShareProgress
}

/**
 * Plans and runs the sharing of one clip with the group (design §5, K-R2). One share at a time.
 *
 * @param session the current group, or null.
 * @param link the SDK instance, for the duration estimate.
 * @param scope where the sends run.
 */
class ShareController(
    private val session: () -> Session?,
    private val link: SonoLink,
    private val scope: CoroutineScope,
) {
    private val progressFlow = MutableStateFlow<ShareProgress>(ShareProgress.Idle)
    private var job: Job? = null

    /** Progress of the current or last share. */
    val progress: StateFlow<ShareProgress> = progressFlow.asStateFlow()

    /** Checks [text] and the group, encodes the clip and estimates the send. */
    fun plan(text: String?, sensitive: Boolean, hasCode: Boolean): SharePlan {
        if (text.isNullOrEmpty()) return SharePlan.Refused(RefuseReason.Empty)
        if (progressFlow.value is ShareProgress.Sending) return SharePlan.Refused(RefuseReason.Busy)
        val s = session() ?: return SharePlan.Refused(RefuseReason.Alone)
        val recipients = s.members.value.count { it.address != s.self.address }
        if (recipients == 0) return SharePlan.Refused(RefuseReason.Alone)
        val bytes = when (val e = ClipCodec.encode(text, sensitive)) {
            is EncodeResult.TooLarge -> return SharePlan.Refused(RefuseReason.TooLong(e.limit))
            is EncodeResult.Encoded -> e.bytes
        }
        val estimate = link.estimateSendMs(bytes.size, recipients)
        val confirm = when {
            sensitive && !hasCode -> ConfirmReason.SENSITIVE_WITHOUT_CODE
            estimate > CONFIRM_ABOVE_MS -> ConfirmReason.LONG_TRANSFER
            else -> null
        }
        return SharePlan.Ready(bytes, recipients, estimate, confirm, s)
    }

    /** Starts sending [plan] (confirmed by the user when needed). Returns false when a share is in progress. */
    fun start(plan: SharePlan.Ready): Boolean {
        if (progressFlow.value is ShareProgress.Sending) return false
        val s = plan.session
        progressFlow.value = ShareProgress.Sending(0f, plan.estimateMs)
        job = scope.launch {
            val before = s.members.value
            val report = s.broadcast(plan.bytes) { f -> progressFlow.value = ShareProgress.Sending(f, plan.estimateMs) }
            val names = (before + s.members.value).associate { it.address to it.name }
            val failed = report.failed.map { names[it] ?: it.toString() }.sorted()
            val noneReached = report.delivered.isEmpty() && report.failed.isEmpty()
            // An inert session (left meanwhile) delivers to nobody and reports nobody: everyone failed.
            val missed = if (noneReached) before.filter { it.address != s.self.address }.map { it.name } else failed
            progressFlow.value = ShareProgress.Done(missed)
        }
        return true
    }

    /** Stops the current share. */
    fun cancel() {
        val j = job ?: return
        if (!j.isActive) return
        j.cancel()
        job = null
        progressFlow.value = ShareProgress.Cancelled
    }

    /** Clears a finished or cancelled share's result. */
    fun dismiss() {
        if (progressFlow.value !is ShareProgress.Sending) progressFlow.value = ShareProgress.Idle
    }

    /** Thresholds. */
    companion object {
        /** Shares with a longer estimate ask for confirmation (K-R2.5). */
        const val CONFIRM_ABOVE_MS: Long = 60_000
    }
}
