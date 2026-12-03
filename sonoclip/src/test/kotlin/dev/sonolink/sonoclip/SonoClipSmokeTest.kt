package dev.sonolink.sonoclip

import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.core.util.Address
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SonoClipSmokeTest {
    @Test
    fun appSeesSdk() {
        assertEquals(48_000, SonoLinkAndroid.SAMPLE_RATE_HZ)
        assertTrue(Address(0x0010).isUnicast)
    }
}
