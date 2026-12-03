package dev.sonolink.checkgames.practice

import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PracticeControllerTest {
    private fun TestScope.controller(bots: Int = 2, seed: Long = 11L) =
        PracticeController("Ann", bots, seed, backgroundScope)

    @Test
    fun botsMoveAfter800MsOfVirtualTime() = runTest {
        val pc = controller()
        assertEquals(0, pc.snapshot.value.state.current)
        assertNull(pc.draw())
        runCurrent()
        assertEquals(1, pc.snapshot.value.state.current)
        assertEquals(1, pc.gameLog.length)
        advanceTimeBy(799)
        runCurrent()
        assertEquals(1, pc.gameLog.length, "bot moved too early")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, pc.gameLog.length)
        advanceTimeBy(800)
        runCurrent()
        // One more bot move every 800 ms until the human is to play again.
        assertTrue(pc.gameLog.length == 3 || pc.snapshot.value.state.current == 0)
        pc.close()
    }

    @Test
    fun humanIllegalPlayIsRefusedAndChangesNothing() = runTest {
        val pc = controller()
        val state = pc.snapshot.value.state
        val hand = state.players[0].hand
        val illegal = hand.firstOrNull { CheckRules.validate(state, Move.Play(listOf(it))) != null }
        assertNotNull(illegal, "seed 11 should deal at least one unplayable card")
        val error = pc.play(Move.Play(listOf(illegal)))
        assertNotNull(error)
        assertEquals(state, pc.snapshot.value.state)
        assertEquals(0, pc.gameLog.length)
        assertEquals(RuleError.NOT_IN_HAND, pc.play(Move.Play(listOf(state.players[1].hand[0]))))
    }

    @Test
    fun humanCannotMoveDuringTheBotsTurn() = runTest {
        val pc = controller()
        assertNull(pc.draw())
        assertEquals(RuleError.NOT_YOUR_TURN, pc.draw())
    }

    @Test
    fun aWholeGameEndsWhenTheHumanAlwaysDraws() = runTest {
        val pc = controller(bots = 3, seed = 5L)
        var guard = 0
        while (!pc.snapshot.value.state.isOver && guard++ < 2_000) {
            if (pc.snapshot.value.state.current == 0) assertNull(pc.draw())
            advanceTimeBy(PracticeController.BOT_DELAY_MS)
            runCurrent()
        }
        val state = pc.snapshot.value.state
        assertNotNull(state.winner)
        assertNotEquals(0, state.winner)
        assertEquals(54, state.cardCount())
        assertEquals(state, pc.gameLog.replay())
    }

    @Test
    fun playAgainDealsAFreshGame() = runTest {
        val pc = controller()
        assertNull(pc.draw())
        val before = pc.snapshot.value.state
        pc.playAgain()
        runCurrent()
        assertEquals(0, pc.gameLog.length)
        assertNotEquals(before.seed, pc.snapshot.value.state.seed)
        assertEquals(0, pc.snapshot.value.state.current)
    }
}
