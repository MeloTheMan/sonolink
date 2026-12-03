package dev.sonolink.check

import dev.sonolink.core.util.SessionId
import kotlin.test.Test
import kotlin.test.assertEquals

class CheckEngineSmokeTest {
    @Test
    fun constantsAndCoreVisible() {
        assertEquals(0x20, CheckEngine.APP_TAG)
        assertEquals(54, CheckEngine.DECK_SIZE)
        assertEquals("0x0020", SessionId(CheckEngine.APP_TAG).toString())
    }
}
