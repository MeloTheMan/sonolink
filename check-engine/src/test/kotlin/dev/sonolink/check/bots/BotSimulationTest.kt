package dev.sonolink.check.bots

import dev.sonolink.check.log.GameLog
import dev.sonolink.check.log.StartInfo
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Variants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class BotSimulationTest {
    private data class Result(val state: GameState, val moves: Int, val forgotten: Int)

    /** Plays a whole game with one bot per seat, checking legality and the 54-card invariant at every step. */
    private fun playGame(seed: Long, players: Int, variants: Variants = Variants()): Result {
        val bots = List(players) { Bot(seed * 7 + it) }
        var state = CheckRules.newGame(seed, players, variants)
        var moves = 0
        var forgotten = 0
        while (!state.isOver) {
            val ctx = "seed $seed players $players variants $variants move $moves"
            if (moves >= MAX_MOVES) fail("game did not end within $MAX_MOVES moves: $ctx")
            val move = bots[state.current].choose(state)
            val error = CheckRules.validate(state, move)
            if (error != null) fail("illegal bot move $move ($error): $ctx")
            state = CheckRules.apply(state, move)
            if (state.lastMove?.forgotCheck == true) forgotten++
            assertEquals(54, state.cardCount(), ctx)
            moves++
        }
        return Result(state, moves, forgotten)
    }

    @Test
    fun twoHundredSeedsAtEveryTableSize() {
        for (players in 2..6) {
            var totalMoves = 0
            var longest = 0
            for (seed in 0L until 200L) {
                val r = playGame(seed, players)
                assertNotNull(r.state.winner, "seed $seed players $players")
                assertTrue(r.state.players[r.state.winner ?: 0].hand.isEmpty(), "seed $seed players $players")
                totalMoves += r.moves
                longest = maxOf(longest, r.moves)
            }
            println("players=$players mean moves=${totalMoves / 200} longest=$longest")
        }
    }

    @Test
    fun everyVariantCombinationOfASmallMatrixPlaysToTheEnd() {
        val matrix = buildList {
            for (bits in 0 until 32) {
                add(
                    Variants(
                        doubling = bits and 1 != 0,
                        stacking = bits and 2 != 0,
                        twoBlocks = bits and 4 != 0,
                        jackBlocks = bits and 8 != 0,
                        jackOnAnything = bits and 16 != 0,
                        handSize = 3 + bits % 5,
                    ),
                )
            }
        }
        for ((i, variants) in matrix.withIndex()) {
            for (seed in 0L until 10L) {
                val r = playGame(1_000L + seed, 2 + (i + seed.toInt()) % 5, variants)
                assertNotNull(r.state.winner, "seed $seed variants $variants")
            }
        }
    }

    @Test
    fun botsSometimesForgetCheckButMostlyAnnounceIt() {
        var forgotten = 0
        var announced = 0
        for (seed in 0L until 200L) {
            val bots = List(4) { Bot(seed * 7 + it) }
            var state = CheckRules.newGame(seed, 4)
            while (!state.isOver) {
                state = CheckRules.apply(state, bots[state.current].choose(state))
                val last = state.lastMove ?: continue
                if (last.forgotCheck) forgotten++
                if (state.players[last.seat].checkCalled) announced++
            }
        }
        val rate = forgotten * 100.0 / (forgotten + announced)
        println("CHECK forgotten $forgotten / ${forgotten + announced} = ${"%.1f".format(rate)} %")
        assertTrue(rate in 4.0..18.0, "forget rate $rate")
    }

    @Test
    fun botsAreDeterministicAndReplayThroughTheLog() {
        val start = StartInfo(seed = 99L, variants = Variants(), playerCount = 3)
        fun run(): GameLog {
            val bots = List(3) { Bot(500L + it) }
            var log = GameLog.start(start)
            while (!log.state.isOver) log = log.append(LogEntry.ByPlayer(bots[log.state.current].choose(log.state)))
            return log
        }
        val a = run()
        val b = run()
        assertEquals(a.entries, b.entries)
        assertEquals(a.hash, b.hash)
        assertEquals(a.state, a.replay())
    }

    private companion object {
        const val MAX_MOVES = 2_000
    }
}
