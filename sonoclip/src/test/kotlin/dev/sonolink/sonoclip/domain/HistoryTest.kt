package dev.sonolink.sonoclip.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistoryTest {
    @Test
    fun keepsTheLastTwentyNewestFirst() {
        val history = History()
        repeat(25) { history.add(HistoryEntry("Ana", "clip $it", sensitive = false, atMs = it * 1000L)) }
        val entries = history.entries.value
        assertEquals(History.CAPACITY, entries.size)
        assertEquals("clip 24", entries.first().text)
        assertEquals("clip 5", entries.last().text)
        history.clear()
        assertTrue(history.entries.value.isEmpty())
    }

    @Test
    fun sensitiveTextIsMaskedButKept() {
        val entry = HistoryEntry("Bruno", "hunter2", sensitive = true, atMs = 0)
        assertFalse("hunter2" in entry.displayText)
        assertEquals("\u2022".repeat(8) + " (7 characters)", entry.displayText)
        assertEquals("hunter2", entry.text)
        assertFalse("hunter2" in entry.toString())
        assertEquals("plain", HistoryEntry("Bruno", "plain", sensitive = false, atMs = 0).displayText)
    }
}
