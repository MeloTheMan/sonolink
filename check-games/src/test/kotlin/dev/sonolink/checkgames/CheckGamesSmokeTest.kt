package dev.sonolink.checkgames

import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.check.CheckEngine
import kotlin.test.Test
import kotlin.test.assertEquals

class CheckGamesSmokeTest {
    @Test
    fun appSeesEngineAndSdk() {
        assertEquals(0x20, CheckEngine.APP_TAG)
        assertEquals(48_000, SonoLinkAndroid.SAMPLE_RATE_HZ)
    }
}
