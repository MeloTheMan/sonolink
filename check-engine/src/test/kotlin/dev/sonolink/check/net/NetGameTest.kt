package dev.sonolink.check.net

import dev.sonolink.check.bots.Bot
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.api.DeliveryReport
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class NetGameTest {
    /** Session wrapper that records `STATUS` messages and can swallow one chosen `ENTRY` (and its retries). */
    private class TestSession(private val delegate: Session) : Session by delegate {
        var statusSent = 0
        var dropWhen: ((NetMessage.Entry) -> Boolean)? = null
        var dropped: ByteArray? = null

        override suspend fun broadcast(data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            val msg = NetCodec.decode(data)
            val rule = dropWhen
            if (msg is NetMessage.Entry && rule != null && rule(msg)) {
                dropWhen = null
                dropped = data
                val others = delegate.members.value.map { it.address }.filter { it != delegate.self.address }
                onProgress?.invoke(1f)
                return DeliveryReport(emptySet(), others.toSet())
            }
            return delegate.broadcast(data, onProgress)
        }

        override suspend fun send(to: Address, data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            if (dropped?.contentEquals(data) == true) return DeliveryReport(emptySet(), setOf(to))
            return delegate.send(to, data, onProgress)
        }

        override suspend fun broadcastUnreliable(data: ByteArray) {
            if (NetCodec.decode(data) is NetMessage.Status) statusSent++
            delegate.broadcastUnreliable(data)
        }
    }

    private class Phone(val name: String, val link: SonoLink, val session: TestSession, val game: NetGame) {
        /** When set, the phone leaves instead of playing at its first turn with at least this many entries. */
        var leaveAtLength: Int? = null
        var left = false
    }


    private fun TestScope.clock() = Clock { testScheduler.currentTime }

    private suspend fun TestScope.table(players: Int, seed: Long, loss: Double): List<Phone> {
        val room = SimulatedRoom(backgroundScope, clock(), seed = seed, loss = loss)

        val links = NAMES.take(players).map { room.device(it, appTag = 0x20) }
        links.forEach { it.start() }
        val hostSession = links[0].createSession(SessionOptions("Table", capacity = NetGame.MAX_PLAYERS))
        val sessions = listOf(hostSession) + links.drop(1).map { join(it, seed) }
        withTimeout(120_000) { sessions.forEach { s -> s.members.first { it.size == players } } }
        return sessions.mapIndexed { i, s ->
            val wrapped = TestSession(s)
            val game = NetGame(wrapped, backgroundScope, clock(), Random(seed * 10 + i))
            Phone(NAMES[i], links[i], wrapped, game).also { drive(it, seed) }
        }
    }

    private suspend fun join(link: SonoLink, seed: Long): Session {
        repeat(4) {
            val info = withTimeout(60_000) { link.discoveredSessions.first { it.isNotEmpty() }.first() }
            val result = link.joinSession(info)
            if (result is JoinResult.Joined) return result.session
        }
        error("seed $seed: ${link.config.deviceName} could not join")
    }

    /** A bot plays the phone's seat whenever it is its turn. */
    private fun TestScope.drive(phone: Phone, seed: Long) {
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            phone.game.snapshot.map { it.state to it.mySeat }.distinctUntilChanged().collectLatest { (state, seat) ->
                if (phone.left || phone.game.phase.value !is NetPhase.Playing) return@collectLatest
                if (state.isOver || state.current != seat) return@collectLatest
                delay(BOT_THINK_MS)
                val leaveAt = phone.leaveAtLength
                val length = (phone.game.phase.value as? NetPhase.Playing)?.log?.length ?: return@collectLatest
                if (leaveAt != null && length >= leaveAt) {
                    phone.left = true
                    phone.game.close()
                    phone.session.leave()
                    return@collectLatest
                }
                when (val move = Bot(seed * 100 + seat).choose(state, seat)) {
                    Move.Draw -> phone.game.draw()
                    is Move.Play -> phone.game.play(move)
                }
            }
        }
    }

    private suspend fun awaitFinished(phones: List<Phone>, seed: Long): List<NetPhase.Finished> =
        withTimeout(3.hours) {
            phones.map { p ->
                p.game.phase.first { it is NetPhase.Finished } as NetPhase.Finished
            }.also { delay(1) }
        }.also { finished ->
            val ref = finished.first()
            for ((i, f) in finished.withIndex()) {
                assertEquals(ref.log.entries, f.log.entries, "seed $seed: log of ${phones[i].name} differs")
                assertEquals(ref.log.hash, f.log.hash, "seed $seed: hash of ${phones[i].name}")
                assertEquals(ref.log.state, f.log.state, "seed $seed: state of ${phones[i].name}")
                assertEquals(ref.log.state.cardCount(), 54, "seed $seed: 54-card invariant")
            }
        }

    private suspend fun TestScope.fullGame(players: Int, seed: Long) {
        val phones = table(players, seed, loss = 0.05)
        val t0 = testScheduler.currentTime
        assertEquals(null, phones[0].game.start())
        val finished = awaitFinished(phones, seed)
        val moves = finished.first().log.length
        val perMove = (testScheduler.currentTime - t0) / moves.toDouble() / 1000.0
        println("NetGameTest: $players players, seed $seed, 5 %% loss: $moves moves, mean %.2f s per move".format(java.util.Locale.ROOT, perMove))
        assertEquals((0 until players).toList(), finished.map { it.mySeat }, "seed $seed: seats")
    }

    @Test
    fun twoPlayersAtFivePercentLossEndIdentical() = runTest(timeout = TEST_TIMEOUT) { fullGame(2, 201) }

    @Test
    fun threePlayersAtFivePercentLossEndIdentical() = runTest(timeout = TEST_TIMEOUT) { fullGame(3, 301) }

    @Test
    fun fourPlayersAtFivePercentLossEndIdentical() = runTest(timeout = TEST_TIMEOUT) { fullGame(4, 401) }

    @Test
    fun hostHouseRulesReachEveryPhone() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 701L
        val rules = Variants(doubling = false, stacking = false, jackOnAnything = true, handSize = 3)
        val phones = table(3, seed, loss = 0.05)
        assertEquals(null, phones[0].game.start(rules))
        val finished = awaitFinished(phones, seed)
        for ((i, f) in finished.withIndex()) {
            assertEquals(rules, f.log.start.variants, "seed $seed: rules of ${phones[i].name}")
            assertEquals(rules, f.log.state.variants, "seed $seed: state rules of ${phones[i].name}")
        }
        val plays = finished.first().log.entries.mapNotNull { (it as? LogEntry.ByPlayer)?.move as? Move.Play }
        assertTrue(plays.all { it.cards.size == 1 }, "seed $seed: a multi-card play without doubling: $plays")
    }

    @Test
    fun lostEntryIsRecoveredThroughStatus() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 501L
        val phones = table(3, seed, loss = 0.0)
        // Bruno's first draw never reaches anybody, retries included.
        phones[1].session.dropWhen = { it.entry == LogEntry.ByPlayer(Move.Draw) }
        phones[0].game.start()
        val finished = awaitFinished(phones, seed)
        assertTrue(phones[1].session.dropped != null, "seed $seed: no entry was dropped in ${finished.first().log.entries}")
        assertTrue(phones[0].session.statusSent >= 1, "seed $seed: the host never sent STATUS")
        assertTrue(finished.first().log.entries.contains(LogEntry.ByPlayer(Move.Draw)))
    }

    @Test
    fun currentPlayerWhoLeavesIsRemovedByOut() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 601L
        val phones = table(3, seed, loss = 0.05)
        phones[2].leaveAtLength = 5
        phones[0].game.start()
        val finished = awaitFinished(phones.take(2), seed)
        val log = finished.first().log
        assertTrue(phones[2].left, "seed $seed: Chloe never left")
        assertTrue(LogEntry.Out(2) in log.entries, "seed $seed: no Out entry for seat 2")
        assertTrue(log.state.players[2].out)
        assertNotEquals(2, log.state.winner)
    }

    @Test
    fun hostLeavesAndNextHostTakesOver() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 701L
        val phones = table(3, seed, loss = 0.0)
        phones[0].leaveAtLength = 4
        phones[0].game.start()
        // Once the host is gone, Chloe's next voluntary draw is lost: only the new host's STATUS can recover it.
        backgroundScope.launch {
            phones[1].game.phase.first { p -> p is NetPhase.Playing && LogEntry.Out(0) in p.log.entries }
            phones[2].session.dropWhen = { it.entry == LogEntry.ByPlayer(Move.Draw) }
        }
        val finished = awaitFinished(phones.drop(1), seed)
        assertTrue(phones[0].left, "seed $seed: the host never left")
        assertTrue(LogEntry.Out(0) in finished.first().log.entries, "seed $seed: no Out for the old host")
        assertTrue(phones[1].game.isHost, "seed $seed: Bruno is not host")
        assertTrue(phones[2].session.dropped != null, "seed $seed: no entry of Chloe was dropped")
        assertTrue(phones[1].session.statusSent >= 1, "seed $seed: the new host never sent STATUS")
    }

    @Test
    fun playAgainStartsAFreshGame() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 801L
        val phones = table(2, seed, loss = 0.05)
        phones[0].game.start()
        val first = awaitFinished(phones, seed)
        assertTrue(phones[0].game.playAgain(), "seed $seed: playAgain refused")
        withTimeout(3.hours) {
            phones.forEach { p ->
                p.game.phase.first { it is NetPhase.Finished && it.gameId != first[0].gameId }
            }
        }
        val second = awaitFinished(phones, seed)
        assertNotEquals(first[0].gameId, second[0].gameId)
        assertNotEquals(first[0].log.start.seed, second[0].log.start.seed)
        assertIs<NetPhase.Finished>(phones[1].game.phase.value)
    }

    private companion object {
        val NAMES = listOf("Ana", "Bruno", "Chloe", "Dele")
        const val BOT_THINK_MS = 500L
        val TEST_TIMEOUT = kotlin.time.Duration.parse("60s")
    }
}
