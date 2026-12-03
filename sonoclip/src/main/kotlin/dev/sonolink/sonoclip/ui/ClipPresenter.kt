package dev.sonolink.sonoclip.ui

import dev.sonolink.sonoclip.domain.AutoSkip
import dev.sonolink.sonoclip.domain.ClipCodec
import dev.sonolink.sonoclip.domain.ConfirmReason
import dev.sonolink.sonoclip.domain.GroupStatus
import dev.sonolink.sonoclip.domain.RefuseReason
import java.util.Locale

/** Texts of the main screen, as pure functions (unit-tested on the JVM). */
object ClipPresenter {
    /** Explanation shown while the microphone permission is missing. */
    const val PERMISSION_TEXT: String =
        "SonoClip sends and receives texts by sound, so it needs the microphone. " +
            "It listens only while the app is open."

    /** One line about the group. */
    fun statusText(status: GroupStatus): String = when (status) {
        GroupStatus.Looking -> "Looking for phones nearby\u2026"
        is GroupStatus.Alone -> if (status.protected) {
            "No other phone with your group code yet. Open SonoClip with the same code on a phone nearby."
        } else {
            "No other phone yet. Open SonoClip on a phone nearby."
        }
        is GroupStatus.InGroup ->
            (if (status.protected) "In a private group with " else "In a group with ") +
                status.otherNames.joinToString(", ")
    }

    /** True when the status card shows the lock (the group uses a code). */
    fun locked(status: GroupStatus): Boolean = when (status) {
        GroupStatus.Looking -> false
        is GroupStatus.Alone -> status.protected
        is GroupStatus.InGroup -> status.protected
    }

    /** True when the status should show a searching animation. */
    fun searching(status: GroupStatus): Boolean = status !is GroupStatus.InGroup

    /** Snackbar when a new copy is shared on its own. */
    const val AUTO_SHARE_TEXT: String = "Sharing your new copy"

    /** Snackbar for an automatic share that did not happen, or null when it needs no explanation. */
    fun autoSkipText(reason: AutoSkip): String? = when (reason) {
        AutoSkip.SENSITIVE -> "Sensitive copy not shared automatically. Use Share clipboard to send it."
        AutoSkip.TOO_LONG -> "This copy takes a minute or more to send. Use Share clipboard to send it."
        else -> null
    }

    /** Message for a refused share. */
    fun refuseText(reason: RefuseReason): String = when (reason) {
        RefuseReason.Empty -> "Nothing to share"
        RefuseReason.Alone -> "No other phone in the group"
        RefuseReason.Busy -> "Already sharing"
        is RefuseReason.TooLong -> when (reason.limit) {
            ClipCodec.Limit.CHARACTERS -> "Too long to share: at most ${grouped(reason.limit.value)} characters"
            ClipCodec.Limit.ENCODED_BYTES ->
                "Too long to share: at most ${grouped(reason.limit.value)} bytes once compressed"
        }
    }

    /** Title of the confirmation dialog. */
    fun confirmTitle(reason: ConfirmReason): String = when (reason) {
        ConfirmReason.LONG_TRANSFER -> "Long transfer"
        ConfirmReason.SENSITIVE_WITHOUT_CODE -> "Sensitive text"
    }

    /** Body of the confirmation dialog. */
    fun confirmText(reason: ConfirmReason, estimateMs: Long, recipients: Int): String {
        val duration = "Sending to ${phones(recipients)} will take ${estimateText(estimateMs)}."
        return when (reason) {
            ConfirmReason.LONG_TRANSFER -> "$duration Keep the phones close together until it ends."
            ConfirmReason.SENSITIVE_WITHOUT_CODE ->
                "Your clipboard is marked as sensitive, maybe a password. Every phone of the group will receive " +
                    "it, and the sound is not encrypted (set a group code in Settings to encrypt it). $duration"
        }
    }

    /** Line under the progress bar. */
    fun sendingText(estimateMs: Long, recipients: Int): String =
        "Sending to ${phones(recipients)}, ${estimateText(estimateMs)}"

    /** "about 6 s", "about 2 min". */
    fun estimateText(ms: Long): String {
        val seconds = (ms.coerceAtLeast(0) + 999) / 1000
        return if (seconds < 90) "about $seconds s" else "about ${(seconds + 30) / 60} min"
    }

    /** Result of a finished share. */
    fun resultText(failedNames: List<String>): String =
        if (failedNames.isEmpty()) "Sent to all" else "Not received by " + failedNames.joinToString(", ")

    /** Snackbar for a received clip (never the text). */
    fun receivedText(from: String, copied: Boolean): String =
        if (copied) "Text from $from copied to your clipboard" else "Text received from $from"

    /** "just now", "5 min ago", "2 h ago". */
    fun relativeTime(nowMs: Long, atMs: Long): String {
        val minutes = (nowMs - atMs).coerceAtLeast(0) / 60_000
        return when {
            minutes < 1 -> "just now"
            minutes < 60 -> "$minutes min ago"
            else -> "${minutes / 60} h ago"
        }
    }

    /** "Turn the volume up" hint, or null when the media volume is high enough. */
    fun volumeHint(ratio: Float): String? =
        if (ratio < LOW_VOLUME_RATIO) "Media volume is low: turn it up so the other phones hear this one." else null

    private fun phones(n: Int) = if (n == 1) "1 phone" else "$n phones"

    private fun grouped(n: Int) = String.format(Locale.ROOT, "%,d", n)

    private const val LOW_VOLUME_RATIO = 0.5f
}
