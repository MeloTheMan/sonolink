package dev.sonolink.check.log

import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.Variants
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class GameLogTest {
    private val start = StartInfo(seed = 2026L, variants = Variants(), playerCount = 4)

    /**
     * A scripted game that never ends: a player plays the first legal play only while holding more than 5 cards
     * (so no hand ever empties), otherwise draws. Seat 2 is removed by `Out` at entry 150.
     */
    private fun scriptedEntry(state: GameState, index: Int): LogEntry {
        if (index == 150) return LogEntry.Out(2)
        val plays = CheckRules.legalPlays(state)
        val hand = state.players[state.current].hand.size
        val move = if (hand > 5 && plays.isNotEmpty()) plays[index % plays.size] else Move.Draw
        return LogEntry.ByPlayer(move)
    }

    private fun scriptedLog(moves: Int): GameLog {
        var log = GameLog.start(start)
        repeat(moves) { i ->
            log = log.append(scriptedEntry(log.state, i))
            assertEquals(54, log.state.cardCount(), "entry $i")
        }
        return log
    }

    @Test
    fun replayEqualsIncrementalApplicationOver300Moves() {
        val log = scriptedLog(300)
        assertEquals(300, log.length)
        assertNull(log.state.winner)
        assertEquals(log.state, log.replay())
        val rebuilt = GameLog.of(start, log.entries)
        assertEquals(log.state, rebuilt?.state)
        assertEquals(log.hash, rebuilt?.hash)
        // Codec round trip of the whole log gives the same game.
        val decoded = log.entries.map { MoveCodec.decode(MoveCodec.encode(it)) ?: error("decode failed") }
        assertEquals(log.state, GameLog.of(start, decoded)?.state)
    }

    @Test
    fun hashChainFollowsTheEntries() {
        val log = scriptedLog(40)
        assertEquals(LogHash.INITIAL, log.hashAt(0))
        for (n in 1..log.length) {
            assertEquals(LogHash.next(log.hashAt(n - 1), MoveCodec.encode(log.entries[n - 1])), log.hashAt(n))
        }
        assertEquals(log.hashAt(log.length), log.hash)
        val other = GameLog.of(start.copy(seed = 7L), emptyList())
        assertEquals(LogHash.INITIAL, other?.hash)
        // Two different first moves give different hashes.
        val a = GameLog.start(start).append(LogEntry.ByPlayer(Move.Draw))
        val firstPlay = CheckRules.legalPlays(a.state).firstOrNull() ?: error("no play")
        assertNotEquals(a.hash, GameLog.start(start).append(LogEntry.Out(1)).hash)
        assertNotEquals(a.hash, a.append(LogEntry.ByPlayer(firstPlay)).hash)
    }

    @Test
    fun illegalEntriesAreRefused() {
        val log = GameLog.start(start)
        assertNull(log.tryAppend(LogEntry.Out(9)))
        assertFailsWith<IllegalArgumentException> { log.append(LogEntry.Out(9)) }
        assertNull(GameLog.of(start, listOf(LogEntry.Out(1), LogEntry.Out(1))))
        assertEquals(0, log.length)
    }

    @Test
    fun replaceAtRollsBackAndDropsLaterEntries() {
        val log = scriptedLog(30)
        val replaced = log.replaceAt(20, LogEntry.Out(log.entriesStateAt(20).current))
        assertEquals(21, replaced?.length)
        assertEquals(log.entries.take(20), replaced?.entries?.take(20))
        assertEquals(replaced?.state, replaced?.replay())
        assertNull(log.replaceAt(31, LogEntry.ByPlayer(Move.Draw)))
        assertNull(log.replaceAt(-1, LogEntry.ByPlayer(Move.Draw)))
    }

    private fun GameLog.entriesStateAt(n: Int): GameState =
        GameLog.of(start, entries.take(n))?.state ?: error("bad prefix")
}
