package dev.sonolink.sonoclip.ui

import dev.sonolink.core.phy.Profile
import dev.sonolink.sonoclip.domain.AutoSkip
import dev.sonolink.sonoclip.domain.ClipCodec
import dev.sonolink.sonoclip.domain.ConfirmReason
import dev.sonolink.sonoclip.domain.GroupStatus
import dev.sonolink.sonoclip.domain.RefuseReason
import dev.sonolink.sonoclip.settings.ClipSettings
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipPresenterTest {
    @Test
    fun statusTexts() {
        assertTrue(ClipPresenter.statusText(GroupStatus.Looking).startsWith("Looking for phones"))
        assertTrue(ClipPresenter.statusText(GroupStatus.Alone("Ana")).startsWith("No other phone"))
        val inGroup = GroupStatus.InGroup(listOf("Bruno", "Chloe"), protected = false)
        assertEquals("In a group with Bruno, Chloe", ClipPresenter.statusText(inGroup))
        assertTrue(ClipPresenter.searching(GroupStatus.Looking))
        assertFalse(ClipPresenter.searching(GroupStatus.InGroup(listOf("Bruno"), false)))
    }

    @Test
    fun refuseTextsGiveTheLimit() {
        assertEquals("Nothing to share", ClipPresenter.refuseText(RefuseReason.Empty))
        assertEquals("No other phone in the group", ClipPresenter.refuseText(RefuseReason.Alone))
        assertTrue("10,000 characters" in ClipPresenter.refuseText(RefuseReason.TooLong(ClipCodec.Limit.CHARACTERS)))
        assertTrue("2,048 bytes" in ClipPresenter.refuseText(RefuseReason.TooLong(ClipCodec.Limit.ENCODED_BYTES)))
    }

    @Test
    fun estimatesAndConfirmations() {
        assertEquals("about 6 s", ClipPresenter.estimateText(5_200))
        assertEquals("about 89 s", ClipPresenter.estimateText(89_000))
        assertEquals("about 2 min", ClipPresenter.estimateText(114_190))
        val long = ClipPresenter.confirmText(ConfirmReason.LONG_TRANSFER, 114_190, 2)
        assertTrue("2 phones" in long && "about 2 min" in long, long)
        val sensitive = ClipPresenter.confirmText(ConfirmReason.SENSITIVE_WITHOUT_CODE, 4_000, 1)
        assertTrue("sensitive" in sensitive && "1 phone " in sensitive, sensitive)
        assertEquals("Sensitive text", ClipPresenter.confirmTitle(ConfirmReason.SENSITIVE_WITHOUT_CODE))
    }

    @Test
    fun resultsAndReceivedTexts() {
        assertEquals("Sent to all", ClipPresenter.resultText(emptyList()))
        assertEquals("Not received by Bruno, Chloe", ClipPresenter.resultText(listOf("Bruno", "Chloe")))
        assertEquals("Text from Ana copied to your clipboard", ClipPresenter.receivedText("Ana", copied = true))
        assertEquals("Text received from Ana", ClipPresenter.receivedText("Ana", copied = false))
    }

    @Test
    fun relativeTimesAndVolumeHint() {
        assertEquals("just now", ClipPresenter.relativeTime(59_000, 0))
        assertEquals("5 min ago", ClipPresenter.relativeTime(300_000, 0))
        assertEquals("2 h ago", ClipPresenter.relativeTime(7_300_000, 0))
        assertEquals("just now", ClipPresenter.relativeTime(0, 1_000), "clock skew")
        assertNull(ClipPresenter.volumeHint(0.8f))
        assertTrue(ClipPresenter.volumeHint(0.1f) != null)
    }

    @Test
    fun settingsNamesAndRebuildRule() {
        assertEquals("Ana", ClipSettings.cleanName("  Ana  "))
        assertNull(ClipSettings.cleanName("   "))
        assertEquals(16, ClipSettings.cleanName("x".repeat(30))?.length)
        assertTrue(ClipSettings.defaultName(Random(1)).matches(Regex("Phone\\d{3}")))
        val s = ClipSettings("Ana", replaceClipboard = true, profile = Profile.ULTRASONIC_ROBUST)
        assertFalse(s.needsNewLink(s.copy(replaceClipboard = false)))
        assertTrue(s.needsNewLink(s.copy(name = "Bruno")))
        assertTrue(s.needsNewLink(s.copy(profile = Profile.AUDIBLE_ROBUST)))
        assertTrue(s.needsNewLink(s.copy(groupCode = "kitchen")))
        assertFalse(s.hasCode)
        assertTrue(s.copy(groupCode = "kitchen").hasCode)
        assertFalse("kitchen" in s.copy(groupCode = "kitchen").toString(), "code printed")
        assertEquals("abc", ClipSettings.cleanCode("  abc "))
        assertEquals("", ClipSettings.cleanCode("   "))
        assertEquals(ClipSettings.MAX_CODE_LENGTH, ClipSettings.cleanCode("y".repeat(50)).length)
    }

    @Test
    fun protectedGroupTexts() {
        val alone = GroupStatus.Alone("Ana", protected = true)
        assertTrue(ClipPresenter.statusText(alone).contains("group code"))
        assertTrue(ClipPresenter.locked(alone))
        assertFalse(ClipPresenter.locked(GroupStatus.Alone("Ana")))
        assertFalse(ClipPresenter.locked(GroupStatus.Looking))
        val group = GroupStatus.InGroup(listOf("Bruno"), protected = true)
        assertEquals("In a private group with Bruno", ClipPresenter.statusText(group))
        assertTrue(ClipPresenter.locked(group))
    }

    @Test
    fun autoShareTexts() {
        assertTrue(ClipPresenter.autoSkipText(AutoSkip.SENSITIVE)!!.contains("Share clipboard"))
        assertTrue(ClipPresenter.autoSkipText(AutoSkip.TOO_LONG)!!.contains("minute"))
        for (silent in listOf(AutoSkip.DISABLED, AutoSkip.BASELINE, AutoSkip.EMPTY, AutoSkip.ALREADY_SEEN,
            AutoSkip.OWN_WRITE, AutoSkip.REFUSED)) {
            assertNull(ClipPresenter.autoSkipText(silent), "$silent")
        }
        val s = ClipSettings("Ana", profile = Profile.ULTRASONIC_ROBUST)
        assertFalse(s.shareEveryCopy, "off by default")
        assertFalse(s.needsNewLink(s.copy(shareEveryCopy = true)), "auto-share keeps the group")
    }
}
