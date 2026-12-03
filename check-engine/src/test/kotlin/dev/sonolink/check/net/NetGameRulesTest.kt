package dev.sonolink.check.net

import dev.sonolink.check.bots.Bot
import dev.sonolink.check.log.GameLog
import dev.sonolink.check.log.StartInfo
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.api.DeliveryReport
import dev.sonolink.core.api.IncomingMessage
import dev.sonolink.core.api.Member
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [NetGame] message handling against a scripted session: no radio, every message chosen by the test. */
class NetGameRulesTest {
    private class FakeSession(selfAddress: Address, members: List<Member>) : Session {
        override val id = SessionId(1)
        override val info: StateFlow<SessionInfo> = MutableStateFlow(
            SessionInfo(id, "T", 0x20, members.size, 3, 0, true, false, null, members.first().address),
        )
        override val self: Member = members.first { it.address == selfAddress }
        val membersFlow = MutableStateFlow(members)
        override val members: StateFlow<List<Member>> = membersFlow
        private val inbox = Channel<IncomingMessage>(Channel.UNLIMITED)
        override val incoming: Flow<IncomingMessage> = inbox.receiveAsFlow()
        val sent = mutableListOf<Pair<Address?, NetMessage>>()
        val unreliable = mutableListOf<NetMessage>()
        var open = true

        private fun others() = membersFlow.value.map { it.address }.filter { it != self.address }.toSet()

        override suspend fun broadcast(data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            sent += null to (NetCodec.decode(data) ?: error("undecodable"))
            onProgress?.invoke(1f)
            return DeliveryReport(others(), emptySet())
        }

        override suspend fun send(to: Address, data: ByteArray, onProgress: ((Float) -> Unit)?): DeliveryReport {
            sent += to to (NetCodec.decode(data) ?: error("undecodable"))
            return DeliveryReport(setOf(to), emptySet())
        }

        override suspend fun broadcastUnreliable(data: ByteArray) {
            unreliable += NetCodec.decode(data) ?: error("undecodable")
        }

        override suspend fun setOpen(open: Boolean) {
            this.open = open
        }

        override suspend fun leave() = Unit

        fun deliver(from: Member, msg: NetMessage) {
            inbox.trySend(IncomingMessage(from, NetCodec.encode(msg), broadcast = true, receivedAtMs = 0))
        }
    }

    private val ana = Member(Address(0x10), "Ana")
    private val bruno = Member(Address(0x20), "Bruno")
    private val chloe = Member(Address(0x30), "Chloe")
    private val table = listOf(ana, bruno, chloe)
    private val start = NetMessage.Start(7, SEED, Variants(), table.map { it.address })
    private val info = StartInfo(SEED, Variants(), 3)

    private fun TestScope.game(session: FakeSession) =
        NetGame(session, backgroundScope, Clock { testScheduler.currentTime }, Random(1))

    private fun NetGame.length(): Int = (phase.value as? NetPhase.Playing)?.log?.length ?: -1

    /** The first [n] entries of a bot game on [start]. */
    private fun reference(n: Int): GameLog {
        var log = GameLog.start(info)
        repeat(n) { log = log.append(LogEntry.ByPlayer(Bot(SEED).choose(log.state))) }
        return log
    }

    private fun entry(log: GameLog, index: Int) =
        NetMessage.Entry(start.gameId, index, log.hashAt(index + 1), log.entries[index])

    private fun authorOf(index: Int): Member = table[reference(index).state.current]

    @Test
    fun startClosesTheSessionAndBroadcastsStart() = runTest {
        val alone = FakeSession(ana.address, listOf(ana))
        assertEquals(RuleError.BAD_SEAT, game(alone).start())
        assertTrue(alone.open, "a refused start leaves the session open")

        val host = FakeSession(ana.address, listOf(ana, bruno))
        val g = game(host)
        assertEquals(null, g.start())
        runCurrent()
        assertFalse(host.open, "start closes the session")
        val (to, msg) = host.sent.single()
        assertEquals(null, to)
        assertTrue(msg is NetMessage.Start && msg.players == listOf(ana.address, bruno.address), "$msg")
        assertTrue(g.isHost)
        assertEquals(RuleError.GAME_OVER, g.start(), "no second start while a game runs")
    }

    @Test
    fun entriesFromTheWrongSenderOrIllegalOnesAreIgnored() = runTest {
        val s = FakeSession(bruno.address, table)
        val g = game(s)
        s.deliver(ana, start)
        runCurrent()
        assertEquals(0, g.length())
        val log = reference(1)
        val author = authorOf(0)
        val stranger = table.first { it != author && it != bruno }

        s.deliver(stranger, entry(log, 0))
        runCurrent()
        assertEquals(0, g.length(), "entry from a player whose turn it is not")

        val authorSeat = table.indexOf(author)
        val notInHand = GameLog.start(info).state.players.first { it.id != authorSeat }.hand.first()
        val illegal = LogEntry.ByPlayer(Move.Play(listOf(notInHand)))
        s.deliver(author, NetMessage.Entry(start.gameId, 0, 0, illegal))
        runCurrent()
        assertEquals(0, g.length(), "card not in the author's hand")

        s.deliver(chloe, NetMessage.Entry(start.gameId, 0, 0, LogEntry.Out(0)))
        runCurrent()
        assertEquals(0, g.length(), "Out from a player who is not host")

        s.deliver(author, NetMessage.Entry(start.gameId + 1, 0, log.hash, log.entries[0]))
        runCurrent()
        assertEquals(0, g.length(), "entry of another game")

        s.deliver(author, entry(log, 0))
        runCurrent()
        assertEquals(1, g.length())
        assertEquals(log.hash, (g.phase.value as NetPhase.Playing).log.hash)
    }

    @Test
    fun anEntryAheadIsKeptAndRequestsTheMissingOnes() = runTest {
        val s = FakeSession(bruno.address, table)
        val g = game(s)
        s.deliver(ana, start)
        runCurrent()
        val log = reference(2)
        val second = authorOf(1)
        s.deliver(second, entry(log, 1))
        runCurrent()
        assertEquals(0, g.length())
        assertEquals(second.address to NetMessage.SyncRequest(start.gameId, 0, needStart = false), s.sent.single())

        s.deliver(authorOf(0), entry(log, 0))
        runCurrent()
        assertEquals(2, g.length(), "the kept entry is applied once the gap is filled")
    }

    @Test
    fun hostSendsStatusAfterTwentySecondsWithoutProgress() = runTest {
        val host = FakeSession(ana.address, listOf(ana, bruno))
        val g = game(host)
        g.start()
        runCurrent()
        advanceTimeBy(19_000)
        assertTrue(host.unreliable.isEmpty(), "no STATUS before 20 s")
        advanceTimeBy(2_000)
        assertEquals(1, host.unreliable.size)
        val status = host.unreliable.single()
        assertTrue(status is NetMessage.Status && status.length == 0, "$status")
        advanceTimeBy(20_000)
        assertEquals(2, host.unreliable.size, "then every 20 s")
    }

    private companion object {
        const val SEED = 99L
    }
}
