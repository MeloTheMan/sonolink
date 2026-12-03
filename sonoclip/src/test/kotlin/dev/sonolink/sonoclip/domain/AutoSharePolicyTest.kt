package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class AutoSharePolicyTest {
    private fun ready(session: Session, estimateMs: Long) =
        SharePlan.Ready(byteArrayOf(1, 0, 65), recipients = 1, estimateMs = estimateMs, confirm = null, session)

    private fun skip(reason: AutoSkip) = AutoShareDecision.Skip(reason)

    @Test
    fun skipRules() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 1)
        val link = room.device("Ana", 0x10)
        link.start()
        val session = link.createSession(SessionOptions("Ana"))
        val short = { ready(session, 5_000) }
        val p = AutoSharePolicy()
        var asked = 0
        val counting = { asked++; short() }

        assertEquals(skip(AutoSkip.DISABLED), p.decide(false, "old clip", false, counting))
        assertEquals(skip(AutoSkip.BASELINE), p.decide(true, "old clip", false, counting), "first look")
        assertEquals(skip(AutoSkip.ALREADY_SEEN), p.decide(true, "old clip", false, counting))
        assertIs<AutoShareDecision.Share>(p.decide(true, "new link", false, counting))
        assertEquals(skip(AutoSkip.ALREADY_SEEN), p.decide(true, "new link", false, counting), "same clip twice")
        assertEquals(skip(AutoSkip.EMPTY), p.decide(true, null, false, counting))
        assertEquals(skip(AutoSkip.EMPTY), p.decide(true, "", false, counting))

        p.onOwnWrite("received from Bruno")
        assertEquals(skip(AutoSkip.OWN_WRITE), p.decide(true, "received from Bruno", false, counting))
        assertEquals(skip(AutoSkip.SENSITIVE), p.decide(true, "hunter2", true, counting))
        assertEquals(1, asked, "the plan is only computed for a clip that passes the other rules")

        assertEquals(skip(AutoSkip.TOO_LONG), p.decide(true, "long text", false) { ready(session, 60_000) })
        assertIs<AutoShareDecision.Share>(p.decide(true, "almost long", false) { ready(session, 59_999) })
        assertEquals(
            skip(AutoSkip.REFUSED),
            p.decide(true, "nobody here", false) { SharePlan.Refused(RefuseReason.Alone) },
        )
        assertEquals(skip(AutoSkip.DISABLED), p.decide(false, "while off", false, counting))
    }

    @Test
    fun resetSetsANewBaseline() = runTest {
        val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 2)
        val link = room.device("Ana", 0x10)
        link.start()
        val session = link.createSession(SessionOptions("Ana"))
        val p = AutoSharePolicy()
        p.decide(true, "a", false) { ready(session, 1_000) }
        assertIs<AutoShareDecision.Share>(p.decide(true, "b", false) { ready(session, 1_000) })
        p.reset()
        assertEquals(skip(AutoSkip.BASELINE), p.decide(true, "c", false) { ready(session, 1_000) })
        assertIs<AutoShareDecision.Share>(p.decide(true, "a", false) { ready(session, 1_000) })
    }
}
