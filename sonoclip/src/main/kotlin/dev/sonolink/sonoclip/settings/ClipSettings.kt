package dev.sonolink.sonoclip.settings

import android.content.Context
import dev.sonolink.core.phy.Profile
import kotlin.random.Random

/**
 * User settings of SonoClip (K-R7.3). The group code and "Share every copy" belong to the optional tasks K6/K7.
 *
 * @property name device name shown to the group.
 * @property replaceClipboard received texts become the primary clip.
 * @property profile sound profile.
 */
data class ClipSettings(val name: String, val replaceClipboard: Boolean = true, val profile: Profile) {
    /** True when changing from this to [other] needs a new link and a new group (K-R5.3). */
    fun needsNewLink(other: ClipSettings): Boolean = name != other.name || profile != other.profile

    /** Limits and defaults. */
    companion object {
        /** Longest name; the SDK sends at most 16 UTF-8 bytes. */
        const val MAX_NAME_LENGTH: Int = 16

        /** "Phone" followed by three random digits. */
        fun defaultName(random: Random): String = "Phone" + random.nextInt(100, 1000)

        /** [raw] trimmed and cut to [MAX_NAME_LENGTH] characters, or null when blank. */
        fun cleanName(raw: String): String? = raw.trim().take(MAX_NAME_LENGTH).trim().ifEmpty { null }
    }
}

/** [ClipSettings] in `SharedPreferences`. */
class ClipSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("sonoclip_settings", Context.MODE_PRIVATE)

    /** Current settings; a default name is generated and saved on first use. */
    fun load(): ClipSettings {
        val name = prefs.getString(KEY_NAME, null)?.let { ClipSettings.cleanName(it) }
            ?: ClipSettings.defaultName(Random.Default).also { prefs.edit().putString(KEY_NAME, it).apply() }
        val profile = Profile.entries.firstOrNull { it.name == prefs.getString(KEY_PROFILE, null) }
            ?: Profile.ULTRASONIC_ROBUST
        return ClipSettings(name, prefs.getBoolean(KEY_REPLACE, true), profile)
    }

    /** Saves [settings]. */
    fun save(settings: ClipSettings) {
        prefs.edit()
            .putString(KEY_NAME, settings.name)
            .putBoolean(KEY_REPLACE, settings.replaceClipboard)
            .putString(KEY_PROFILE, settings.profile.name)
            .apply()
    }

    private companion object {
        const val KEY_NAME = "name"
        const val KEY_REPLACE = "replace_clipboard"
        const val KEY_PROFILE = "profile"
    }
}
