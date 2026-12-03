package dev.sonolink.checkgames.settings

import android.content.Context
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.phy.Profile
import kotlin.random.Random

/** User settings of Check Games; [variants] are the house rules used for practice and when hosting. */
data class Settings(val name: String, val profile: Profile, val variants: Variants = Variants()) {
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
        val d = Variants()
        val variants = Variants(
            doubling = prefs.getBoolean(KEY_DOUBLING, d.doubling),
            stacking = prefs.getBoolean(KEY_STACKING, d.stacking),
            twoBlocks = prefs.getBoolean(KEY_TWO_BLOCKS, d.twoBlocks),
            jackBlocks = prefs.getBoolean(KEY_JACK_BLOCKS, d.jackBlocks),
            jackOnAnything = prefs.getBoolean(KEY_JACK_ANY, d.jackOnAnything),
            handSize = prefs.getInt(KEY_HAND, d.handSize).coerceIn(Variants.MIN_HAND, Variants.MAX_HAND),
        )
        return Settings(name, profile, variants)
    }

    /** Saves [settings]. */
    fun save(settings: Settings) {
        val v = settings.variants
        prefs.edit()
            .putString(KEY_NAME, settings.name)
            .putString(KEY_PROFILE, settings.profile.name)
            .putBoolean(KEY_DOUBLING, v.doubling)
            .putBoolean(KEY_STACKING, v.stacking)
            .putBoolean(KEY_TWO_BLOCKS, v.twoBlocks)
            .putBoolean(KEY_JACK_BLOCKS, v.jackBlocks)
            .putBoolean(KEY_JACK_ANY, v.jackOnAnything)
            .putInt(KEY_HAND, v.handSize)
            .apply()
    }

    private companion object {
        const val KEY_NAME = "name"
        const val KEY_PROFILE = "profile"
        const val KEY_DOUBLING = "v_doubling"
        const val KEY_STACKING = "v_stacking"
        const val KEY_TWO_BLOCKS = "v_two_blocks"
        const val KEY_JACK_BLOCKS = "v_jack_blocks"
        const val KEY_JACK_ANY = "v_jack_on_anything"
        const val KEY_HAND = "v_hand_size"
    }
}
