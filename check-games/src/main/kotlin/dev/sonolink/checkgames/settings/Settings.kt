package dev.sonolink.checkgames.settings

import android.content.Context
import dev.sonolink.core.phy.Profile
import kotlin.random.Random

/** User settings of Check Games. */
data class Settings(val name: String, val profile: Profile) {
    /** Limits and defaults. */
    companion object {
        /** Longest name; the SDK sends at most 16 UTF-8 bytes. */
        const val MAX_NAME_LENGTH: Int = 16

        /** "Player" followed by three random digits. */
        fun defaultName(random: Random): String = "Player" + random.nextInt(100, 1000)

        /** [raw] trimmed and cut to [MAX_NAME_LENGTH] characters, or null when blank. */
        fun cleanName(raw: String): String? = raw.trim().take(MAX_NAME_LENGTH).trim().ifEmpty { null }
    }
}

/** [Settings] stored in `SharedPreferences`. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("check_settings", Context.MODE_PRIVATE)

    /** Current settings; a default name is generated and saved on first use. */
    fun load(): Settings {
        val name = prefs.getString(KEY_NAME, null)?.let { Settings.cleanName(it) }
            ?: Settings.defaultName(Random.Default).also { prefs.edit().putString(KEY_NAME, it).apply() }
        val profile = Profile.entries.firstOrNull { it.name == prefs.getString(KEY_PROFILE, null) }
            ?: Profile.ULTRASONIC_ROBUST
        return Settings(name, profile)
    }

    /** Saves [settings]. */
    fun save(settings: Settings) {
        prefs.edit().putString(KEY_NAME, settings.name).putString(KEY_PROFILE, settings.profile.name).apply()
    }

    private companion object {
        const val KEY_NAME = "name"
        const val KEY_PROFILE = "profile"
    }
}
