package dev.sonolink.sonoclip.settings

import android.content.Context
import dev.sonolink.core.phy.Profile
import kotlin.random.Random

/**
 * User settings of SonoClip (K-R7.3).
 *
 * @property name device name shown to the group.
 * @property replaceClipboard received texts become the primary clip.
 * @property profile sound profile.
 * @property groupCode group code, empty for none (K-R5).
 * @property shareEveryCopy share each new clipboard text automatically while the app is open (K-R6.1).
 */
data class ClipSettings(
    val name: String,
    val replaceClipboard: Boolean = true,
    val profile: Profile,
    val groupCode: String = "",
    val shareEveryCopy: Boolean = false,
) {
    /** True when a group code is set. */
    val hasCode: Boolean get() = groupCode.isNotEmpty()

    /** True when changing from this to [other] needs a new link and a new group (K-R5.3). */
    fun needsNewLink(other: ClipSettings): Boolean =
        name != other.name || profile != other.profile || groupCode != other.groupCode

    /** Never prints the group code. */
    override fun toString(): String =
        "ClipSettings(name=$name, replaceClipboard=$replaceClipboard, profile=$profile, hasCode=$hasCode, " +
            "shareEveryCopy=$shareEveryCopy)"

    /** Limits and defaults. */
    companion object {
        /** Longest name; the SDK sends at most 16 UTF-8 bytes. */
        const val MAX_NAME_LENGTH: Int = 16

        /** Longest group code. */
        const val MAX_CODE_LENGTH: Int = 32

        /** "Phone" followed by three random digits. */
        fun defaultName(random: Random): String = "Phone" + random.nextInt(100, 1000)

        /** [raw] trimmed and cut to [MAX_NAME_LENGTH] characters, or null when blank. */
        fun cleanName(raw: String): String? = raw.trim().take(MAX_NAME_LENGTH).trim().ifEmpty { null }

        /** [raw] trimmed and cut to [MAX_CODE_LENGTH] characters; empty means no code. */
        fun cleanCode(raw: String): String = raw.trim().take(MAX_CODE_LENGTH).trim()
    }
}

/** [ClipSettings] in `SharedPreferences` (private to the app and excluded from backups). */
class ClipSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("sonoclip_settings", Context.MODE_PRIVATE)

    /** Current settings; a default name is generated and saved on first use. */
    fun load(): ClipSettings {
        val name = prefs.getString(KEY_NAME, null)?.let { ClipSettings.cleanName(it) }
            ?: ClipSettings.defaultName(Random.Default).also { prefs.edit().putString(KEY_NAME, it).apply() }
        val profile = Profile.entries.firstOrNull { it.name == prefs.getString(KEY_PROFILE, null) }
            ?: Profile.ULTRASONIC_ROBUST
        return ClipSettings(
            name, prefs.getBoolean(KEY_REPLACE, true), profile,
            ClipSettings.cleanCode(prefs.getString(KEY_CODE, null) ?: ""), prefs.getBoolean(KEY_AUTO, false),
        )
    }

    /** Saves [settings]. */
    fun save(settings: ClipSettings) {
        prefs.edit()
            .putString(KEY_NAME, settings.name)
            .putBoolean(KEY_REPLACE, settings.replaceClipboard)
            .putString(KEY_PROFILE, settings.profile.name)
            .putString(KEY_CODE, settings.groupCode)
            .putBoolean(KEY_AUTO, settings.shareEveryCopy)
            .apply()
    }

    private companion object {
        const val KEY_NAME = "name"
        const val KEY_REPLACE = "replace_clipboard"
        const val KEY_PROFILE = "profile"
        const val KEY_CODE = "group_code"
        const val KEY_AUTO = "share_every_copy"
    }
}