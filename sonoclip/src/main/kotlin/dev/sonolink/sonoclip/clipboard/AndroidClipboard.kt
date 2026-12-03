package dev.sonolink.sonoclip.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/** The primary clip as text and whether Android marked it as sensitive. */
class ClipRead(val text: String?, val sensitive: Boolean) {
    override fun toString(): String = "ClipRead(${text?.length} chars, sensitive=$sensitive)" // never the text
}

/**
 * Thin adapter over [ClipboardManager] (design §6). Read only on a user tap while the activity has focus
 * (Android 10+ returns nothing otherwise). Never logs the text.
 */
class AndroidClipboard(context: Context) {
    private val manager = context.applicationContext.getSystemService(ClipboardManager::class.java)

    /** The primary clip as text; text is null when the clipboard is empty or holds no text. */
    fun readText(): ClipRead {
        val clip = manager?.primaryClip ?: return ClipRead(null, false)
        val text = if (clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
        return ClipRead(text, isSensitive(clip.description))
    }

    /** Sets [text] as the primary clip, flagged sensitive on API 33+ when [sensitive]. */
    fun write(text: String, sensitive: Boolean) {
        val clip = ClipData.newPlainText(LABEL, text)
        if (sensitive && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        manager?.setPrimaryClip(clip)
    }

    private fun isSensitive(description: ClipDescription?): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true

    private var listener: ClipboardManager.OnPrimaryClipChangedListener? = null

    /** Calls [onChange] on every primary-clip change until [stopListening] (register only while resumed). */
    fun listen(onChange: () -> Unit) {
        stopListening()
        val l = ClipboardManager.OnPrimaryClipChangedListener { onChange() }
        listener = l
        manager?.addPrimaryClipChangedListener(l)
    }

    /** Removes the listener of [listen]. */
    fun stopListening() {
        listener?.let { manager?.removePrimaryClipChangedListener(it) }
        listener = null
    }

    private companion object {
        const val LABEL = "SonoClip"
    }
}
