package dev.sonolink.sonoclip.domain

/** Why a clipboard change is not shared automatically. */
enum class AutoSkip {
    /** "Share every copy" is off. */
    DISABLED,

    /** First look at the clipboard since start or since the setting was turned on: only remembered. */
    BASELINE,

    /** No text in the clipboard. */
    EMPTY,

    /** Same clip as the last one seen (listeners and focus changes report a clip more than once). */
    ALREADY_SEEN,

    /** SonoClip wrote this clip itself (a received text or a history copy). */
    OWN_WRITE,

    /** Android marked the clip as sensitive: only a manual share, with its confirmation, sends it. */
    SENSITIVE,

    /** The share controller refused it (alone, busy, too long to encode). */
    REFUSED,

    /** The estimate is not under [AutoSharePolicy.MAX_ESTIMATE_MS]. */
    TOO_LONG,
}

/** Outcome of [AutoSharePolicy.decide]. */
sealed interface AutoShareDecision {
    /** Start [plan] without confirmation. */
    data class Share(val plan: SharePlan.Ready) : AutoShareDecision

    /** Do nothing, for [reason]. */
    data class Skip(val reason: AutoSkip) : AutoShareDecision
}

/**
 * "Share every copy" (K-R6.1): decides whether a clipboard change is shared on its own. Only fingerprints of
 * texts are kept (length and hash, in memory), never the texts.
 */
class AutoSharePolicy {
    private var lastSeen: Fingerprint? = null
    private var ownWrite: Fingerprint? = null
    private var primed = false

    private data class Fingerprint(val length: Int, val hash: Int)

    private fun fingerprint(text: String) = Fingerprint(text.length, text.hashCode())

    /** SonoClip itself put [text] in the clipboard: its change event must not share it back. */
    fun onOwnWrite(text: String) {
        ownWrite = fingerprint(text)
    }

    /** The setting was turned off or on: the next look only sets the baseline. */
    fun reset() {
        primed = false
        lastSeen = null
    }

    /**
     * Decision for the clip [text] ([sensitive] as flagged by Android). [plan] is asked only when every other
     * rule lets the clip through.
     */
    fun decide(enabled: Boolean, text: String?, sensitive: Boolean, plan: () -> SharePlan): AutoShareDecision {
        if (!enabled) return AutoShareDecision.Skip(AutoSkip.DISABLED)
        val fp = text?.takeIf { it.isNotEmpty() }?.let { fingerprint(it) }
        if (!primed) {
            primed = true
            lastSeen = fp
            return AutoShareDecision.Skip(AutoSkip.BASELINE)
        }
        if (fp == null) return AutoShareDecision.Skip(AutoSkip.EMPTY)
        if (fp == lastSeen) return AutoShareDecision.Skip(AutoSkip.ALREADY_SEEN)
        lastSeen = fp
        if (fp == ownWrite) return AutoShareDecision.Skip(AutoSkip.OWN_WRITE)
        if (sensitive) return AutoShareDecision.Skip(AutoSkip.SENSITIVE)
        return when (val p = plan()) {
            is SharePlan.Refused -> AutoShareDecision.Skip(AutoSkip.REFUSED)
            is SharePlan.Ready ->
                if (p.estimateMs >= MAX_ESTIMATE_MS) {
                    AutoShareDecision.Skip(AutoSkip.TOO_LONG)
                } else {
                    AutoShareDecision.Share(p)
                }
        }
    }

    /** Limits. */
    companion object {
        /** Automatic shares must be estimated under this duration (K-R6.1). */
        const val MAX_ESTIMATE_MS: Long = 60_000
    }
}
