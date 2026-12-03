package dev.sonolink.android

import dev.sonolink.core.util.Address
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SonoLinkAndroidSmokeTest {
    @Test
    fun coreIsVisibleThroughApi() {
        assertEquals(48_000, SonoLinkAndroid.SAMPLE_RATE_HZ)
        assertTrue(Address.BROADCAST.isBroadcast)
    }
}
