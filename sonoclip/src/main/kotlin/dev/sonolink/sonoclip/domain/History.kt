package dev.sonolink.sonoclip.domain

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * One received clip.
 *
 * @property from sender name.
 * @property text clip text (kept in memory only).
 * @property sensitive Android marked the clip as sensitive on the sender.
 * @property atMs reception time, in the link clock.
 */
class HistoryEntry(val from: String, val text: String, val sensitive: Boolean, val atMs: Long) {
    /** Text to show: the clip, or a row of dots and the length for a sensitive clip. */
    val displayText: String get() = if (sensitive) History.mask(text) else text

    override fun toString(): String = "HistoryEntry(from=$from, ${text.length} chars, sensitive=$sensitive)"
}

/** The last [CAPACITY] received clips, newest first, in memory only (never written to disk). */
class History {
    private val flow = MutableStateFlow<List<HistoryEntry>>(emptyList())

    /** Entries, newest first. */
    val entries: StateFlow<List<HistoryEntry>> = flow.asStateFlow()

    /** Adds [entry] at the top, dropping the oldest beyond [CAPACITY]. */
    fun add(entry: HistoryEntry) {
        flow.update { (listOf(entry) + it).take(CAPACITY) }
    }

    /** Forgets every entry. */
    fun clear() {
        flow.value = emptyList()
    }

    /** Limits and masking. */
    companion object {
        /** Entries kept. */
        const val CAPACITY: Int = 20

        /** Masked form of a sensitive text: dots and the length. */
        fun mask(text: String): String = "\u2022".repeat(8) + " (${text.length} characters)"
    }
}
