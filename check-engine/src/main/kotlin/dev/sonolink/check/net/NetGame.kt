package dev.sonolink.check.net

import dev.sonolink.check.GameController
import dev.sonolink.check.GameSnapshot
import dev.sonolink.check.LinkStatus
import dev.sonolink.check.log.GameLog
import dev.sonolink.check.log.StartInfo
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError
import dev.sonolink.check.rules.Variants
import dev.sonolink.core.api.Member
import dev.sonolink.core.api.Session
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Where a multiplayer game stands, seen from this phone. */
sealed interface NetPhase {
    /** Waiting for the host to start; [players] are the session members in join order. */
    data class Lobby(val players: List<Member>) : NetPhase

    /** A game is running; this phone plays [mySeat]. */
    data class Playing(val gameId: Int, val log: GameLog, val mySeat: Int, val link: LinkStatus) : NetPhase

    /** The game ended with [winner] (a seat index). */
    data class Finished(val gameId: Int, val log: GameLog, val mySeat: Int, val winner: Int) : NetPhase
}

/**
 * Timing of the multiplayer game.
 *
 * @property statusIdleMs the host sends `STATUS` after this long without progress, then at this interval.
 * @property syncRetryMs a `SYNC_REQUEST` for the same range is not repeated sooner; also how long the link shows
 *   "resyncing" without progress.
 * @property tickMs period of the housekeeping (host duties, status expiry).
 * @property finishedStatusCount `STATUS` messages sent at most after the game ended.
 */
data class NetTiming(
    val statusIdleMs: Long = 20_000,
    val syncRetryMs: Long = 10_000,
    val tickMs: Long = 1_000,
    val finishedStatusCount: Int = 3,
)

/**
 * One phone's copy of a Check game played over a SonoLink [session] (design section 7.2).
 *
 * The game is a pure function of the `START` message (seed, variants, seat order) and of the move log, so phones
 * only exchange log entries. A single actor coroutine in [scope] processes incoming messages, local moves and
 * timers in order; a second coroutine sends outgoing messages one at a time, so the actor never waits for the
 * radio. [play] and [draw] validate against the current state at once and hand the move to the actor.
 *
 * Host = the first seat whose phone is still in the session (seat 0 is the phone that sent `START`). The host sends
 * `STATUS` when the game stalls and removes the current player with an `Out` entry once they left the session.
 *
 * NetGame is the single collector of [Session.incoming].
 */
class NetGame(
    private val session: Session,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val random: Random,
    private val timing: NetTiming = NetTiming(),
) : GameController {
    private class Game(
        val gameId: Int,
        val players: List<Address>,
        val names: List<String>,
        val log: GameLog,
    ) {
        fun seatOf(a: Address): Int = players.indexOf(a)
    }

    private class Pending(val from: Address, val entry: NetMessage.Entry)

    private class Outgoing(
        val msg: NetMessage,
        val to: Address? = null,
        val unreliable: Boolean = false,
        val retryFailed: Boolean = false,
        val tracked: Boolean = false,
    )

    private sealed interface Event {
        class Incoming(val from: Address, val msg: NetMessage) : Event
        class Members(val list: List<Member>) : Event
        class LocalMove(val gameId: Int, val index: Int, val entry: LogEntry) : Event
        class StartGame(val variants: Variants, val done: CompletableDeferred<RuleError?>) : Event
        class PlayAgain(val done: CompletableDeferred<Boolean>) : Event
        class Progress(val value: Float?) : Event
        data object Tick : Event
        data object Lost : Event
    }

    private val self: Address = session.self.address

    /** This phone's address in the session. */
    val selfAddress: Address get() = self
    private val events = Channel<Event>(Channel.UNLIMITED)
    private val outbox = Channel<Outgoing>(Channel.UNLIMITED)
    private val jobs = ArrayList<Job>()

    // Actor-confined state. [game] is also read by play()/draw() for immediate validation.
    @Volatile private var game: Game? = null
    private var members: List<Member> = session.members.value
    private val everPresent = members.map { it.address }.toHashSet()
    private var lost = false
    private val seenGames = HashSet<Int>()
    private val pending = HashMap<Int, Pending>()
    private val syncSent = HashMap<Pair<Address, Int>, Long>()
    private var fullResyncPending = false
    private var resyncUntilMs = Long.MIN_VALUE
    private var sendingProgress: Float? = null
    private var lastProgressMs = clock.nowMs()
    private var lastStatusMs = Long.MIN_VALUE / 2
    private var statusAfterFinish = 0
    private val logReplies = HashMap<Int, Long>()
    private var lastStartRequestMs = Long.MIN_VALUE / 2

    private val phaseFlow = MutableStateFlow<NetPhase>(NetPhase.Lobby(members))
    private val snapshotFlow = MutableStateFlow(PLACEHOLDER)

    /** Lobby, running game or finished game. */
    val phase: StateFlow<NetPhase> = phaseFlow.asStateFlow()

    /** Table of the running (or last) game; a placeholder until the first `START`. */
    override val snapshot: StateFlow<GameSnapshot> = snapshotFlow.asStateFlow()

    /** True while this phone holds the host duties. In the lobby, the session creator starts the game. */
    val isHost: Boolean get() = game?.let { hostOf(it) == self } ?: false

    /** Id of the current (or last) game, or null before the first `START`. */
    val gameId: Int? get() = game?.gameId

    init {
        jobs += scope.launch { for (ev in events) handle(ev) }
        jobs += scope.launch { for (o in outbox) deliver(o) }
        jobs += scope.launch {
            session.incoming.collect { m ->
                val msg = NetCodec.decode(m.data) ?: return@collect
                events.send(Event.Incoming(m.from.address, msg))
            }
        }
        jobs += scope.launch { session.members.collect { events.send(Event.Members(it)) } }
        jobs += scope.launch {
            while (true) {
                delay(timing.tickMs)
                events.send(Event.Tick)
            }
        }
    }

    /**
     * Starts a game with every session member (2..[MAX_PLAYERS]), this phone at seat 0: closes the session to new
     * members and broadcasts `START`. Returns null when started, or why not.
     */
    suspend fun start(variants: Variants = Variants()): RuleError? {
        val count = session.members.value.size
        if (count !in CheckRules.MIN_PLAYERS..MAX_PLAYERS) return RuleError.BAD_SEAT
        session.setOpen(false)
        val done = CompletableDeferred<RuleError?>()
        events.send(Event.StartGame(variants, done))
        return done.await()
    }

    /** Host only, after a game ended: deals a new game (new id and seed) to the phones still present. */
    suspend fun playAgain(): Boolean {
        val done = CompletableDeferred<Boolean>()
        events.send(Event.PlayAgain(done))
        return done.await()
    }

    /** Tells the game that the session was lost (from `SonoEvent.SessionLost`); the link shows [LinkStatus.Lost]. */
    fun sessionLost() {
        events.trySend(Event.Lost)
    }

    override fun play(move: Move.Play): RuleError? = local(LogEntry.ByPlayer(move))

    override fun draw(): RuleError? = local(LogEntry.ByPlayer(Move.Draw))

    override fun close() {
        jobs.forEach { it.cancel() }
        events.close()
        outbox.close()
    }

    private fun local(entry: LogEntry): RuleError? {
        val g = game ?: return RuleError.GAME_OVER
        val state = g.log.state
        if (state.isOver) return RuleError.GAME_OVER
        if (g.players[state.current] != self) return RuleError.NOT_YOUR_TURN
        g.log.validate(entry)?.let { return it }
        events.trySend(Event.LocalMove(g.gameId, g.log.length, entry))
        return null
    }

    // ---- actor ----

    private fun handle(ev: Event) {
        when (ev) {
            is Event.Incoming -> onMessage(ev.from, ev.msg)
            is Event.Members -> onMembers(ev.list)
            is Event.LocalMove -> onLocalMove(ev)
            is Event.StartGame -> ev.done.complete(startGame(ev.variants))
            is Event.PlayAgain -> ev.done.complete(playAgainNow())
            is Event.Progress -> {
                sendingProgress = ev.value
                // A move that waited in the outbox is not a stall: the host's STATUS timer restarts when it is out.
                if (ev.value == null) lastProgressMs = clock.nowMs()
            }
            Event.Tick -> onTick()
            Event.Lost -> lost = true
        }
        publish()
    }

    private fun onMembers(list: List<Member>) {
        members = list
        list.forEach { everPresent += it.address }
        if (isGone(self)) lost = true
        game?.let { g ->
            val names = g.players.mapIndexed { i, a -> nameOf(a) ?: g.names[i] }
            if (names != g.names) game = Game(g.gameId, g.players, names, g.log)
        }
        hostDuties()
    }

    private fun onLocalMove(ev: Event.LocalMove) {
        val g = game ?: return
        if (g.gameId != ev.gameId || g.log.length != ev.index) return
        if (g.players[g.log.state.current] != self) return
        val next = g.log.tryAppend(ev.entry) ?: return
        commit(g, next)
        sendEntry(next, next.length - 1, tracked = true)
    }

    private fun startGame(variants: Variants): RuleError? {
        if (game?.log?.state?.isOver == false) return RuleError.GAME_OVER
        val others = members.map { it.address }.filter { it != self }
        val players = listOf(self) + others
        if (players.size !in CheckRules.MIN_PLAYERS..MAX_PLAYERS) return RuleError.BAD_SEAT
        dealAndAnnounce(players, variants)
        return null
    }

    private fun playAgainNow(): Boolean {
        val g = game ?: return false
        if (!g.log.state.isOver || hostOf(g) != self) return false
        val present = members.map { it.address }.toSet()
        val players = listOf(self) + g.players.filter { it != self && it in present } +
            members.map { it.address }.filter { it != self && it !in g.players }
        if (players.size !in CheckRules.MIN_PLAYERS..MAX_PLAYERS) return false
        dealAndAnnounce(players.take(MAX_PLAYERS), g.log.start.variants)
        return true
    }

    private fun dealAndAnnounce(players: List<Address>, variants: Variants) {
        var id: Int
        do {
            id = random.nextInt(0, 0x10000)
        } while (id in seenGames)
        val start = NetMessage.Start(id, random.nextLong(), variants, players)
        adoptStart(start)
        outbox.trySend(Outgoing(start, retryFailed = true))
    }

    private fun adoptStart(start: NetMessage.Start) {
        seenGames += start.gameId
        val names = start.players.mapIndexed { i, a -> nameOf(a) ?: "Player ${i + 1}" }
        val info = StartInfo(start.seed, start.variants, start.players.size)
        game = Game(start.gameId, start.players, names, GameLog.start(info))
        pending.entries.removeAll { it.value.entry.gameId != start.gameId }
        syncSent.clear()
        logReplies.clear()
        fullResyncPending = false
        statusAfterFinish = 0
        progress()
        drainPending()
    }

    private fun onMessage(from: Address, msg: NetMessage) {
        if (msg is NetMessage.Start) {
            onStart(from, msg)
            return
        }
        val g = game
        if (g == null || msg.gameId != g.gameId) {
            if (msg.gameId !in seenGames) {
                if (msg is NetMessage.Entry) pending[msg.index] = Pending(from, msg)
                if (msg is NetMessage.Entry || msg is NetMessage.Status) requestStart(from, msg.gameId)
            }
            return
        }
        when (msg) {
            is NetMessage.Entry -> onEntry(g, from, msg)
            is NetMessage.SyncRequest -> onSyncRequest(g, from, msg)
            is NetMessage.Log -> onLog(g, msg)
            is NetMessage.Status -> onStatus(g, from, msg)
            is NetMessage.Start -> Unit
        }
    }

    private fun onStart(from: Address, start: NetMessage.Start) {
        if (start.gameId in seenGames || self !in start.players) return
        val g = game
        if (g != null && !g.log.state.isOver && from != hostOf(g)) return
        adoptStart(start)
    }

    private fun onEntry(g: Game, from: Address, m: NetMessage.Entry) {
        val length = g.log.length
        when {
            m.index == length -> if (accept(g, from, m)) drainPending()
            m.index > length -> {
                pending[m.index] = Pending(from, m)
                requestSync(from, length, full = false)
            }
            m.entry is LogEntry.Out && m.entry != g.log.entries[m.index] && from == hostOf(g) -> {
                val replaced = g.log.replaceAt(m.index, m.entry) ?: return
                commit(g, replaced)
                if (replaced.hash != m.hashAfter) requestSync(from, 0, full = true)
            }
        }
    }

    /** Appends [m] if it is the next entry, comes from its author and is legal. */
    private fun accept(g: Game, from: Address, m: NetMessage.Entry): Boolean {
        if (m.index != g.log.length) return false
        val state = g.log.state
        val authorOk = when (m.entry) {
            is LogEntry.ByPlayer -> g.players[state.current] == from
            is LogEntry.Out -> from == hostOf(g)
        }
        if (!authorOk) return false
        val next = g.log.tryAppend(m.entry) ?: return false
        commit(g, next)
        if (next.hash != m.hashAfter) requestSync(from, 0, full = true)
        return true
    }

    private fun drainPending() {
        while (true) {
            val g = game ?: return
            pending.keys.removeAll { it < g.log.length }
            val p = pending.remove(g.log.length) ?: return
            if (p.entry.gameId != g.gameId || !accept(g, p.from, p.entry)) return
        }
    }

    private fun onSyncRequest(g: Game, from: Address, m: NetMessage.SyncRequest) {
        if (from !in g.players) return
        if (m.needStart) {
            val start = NetMessage.Start(g.gameId, g.log.start.seed, g.log.start.variants, g.players)
            outbox.trySend(Outgoing(start, to = from))
        }
        if (m.fromIndex < g.log.length) outbox.trySend(Outgoing(logFrom(g, m.fromIndex), to = from))
    }

    private fun logFrom(g: Game, from: Int): NetMessage.Log {
        val end = minOf(g.log.length, from + NetMessage.MAX_LOG_ENTRIES)
        return NetMessage.Log(g.gameId, from, g.log.entries.subList(from, end).toList())
    }

    private fun onLog(g: Game, m: NetMessage.Log) {
        if (m.fromIndex > g.log.length) return
        val candidate = GameLog.of(g.log.start, g.log.entries.take(m.fromIndex) + m.entries) ?: return
        val longer = candidate.length > g.log.length
        val repair = fullResyncPending && m.fromIndex == 0 && candidate.length >= g.log.length &&
            candidate.hash != g.log.hash
        if (!longer && !repair) return
        fullResyncPending = false
        commit(g, candidate)
        drainPending()
    }

    private fun onStatus(g: Game, from: Address, m: NetMessage.Status) {
        val log = g.log
        when {
            m.length > log.length -> requestSync(from, log.length, full = false)
            m.length == log.length -> if (m.hash != log.hash) requestSync(from, 0, full = true)
            log.hashAt(m.length) == m.hash && authorOf(g, m.length, from) == self -> {
                // The host lacks entries this phone wrote: broadcast them once, so every phone behind catches up.
                val now = clock.nowMs()
                val last = logReplies[m.length]
                if (last == null || now - last >= timing.syncRetryMs) {
                    logReplies[m.length] = now
                    outbox.trySend(Outgoing(logFrom(g, m.length)))
                }
            }
        }
    }

    /** The phone that answers for entry [index]: its author if still present, else the first other present seat. */
    private fun authorOf(g: Game, index: Int, asker: Address): Address? {
        val present = members.map { it.address }.toSet()
        val entry = g.log.entries[index]
        if (entry is LogEntry.ByPlayer) {
            val before = GameLog.of(g.log.start, g.log.entries.take(index))?.state
            val author = before?.let { g.players[it.current] }
            if (author != null && author in present && author != asker) return author
        }
        return g.players.firstOrNull { it in present && it != asker }
    }

    private fun requestSync(to: Address, fromIndex: Int, full: Boolean) {
        val now = clock.nowMs()
        val key = to to fromIndex
        val last = syncSent[key]
        if (last != null && now - last < timing.syncRetryMs) return
        syncSent[key] = now
        if (full) fullResyncPending = true
        resyncUntilMs = now + timing.syncRetryMs
        val g = game ?: return
        outbox.trySend(Outgoing(NetMessage.SyncRequest(g.gameId, fromIndex, needStart = false), to = to))
    }

    private fun requestStart(to: Address, gameId: Int) {
        val now = clock.nowMs()
        if (now - lastStartRequestMs < timing.syncRetryMs) return
        lastStartRequestMs = now
        resyncUntilMs = now + timing.syncRetryMs
        outbox.trySend(Outgoing(NetMessage.SyncRequest(gameId, 0, needStart = true), to = to))
    }

    private fun onTick() {
        hostDuties()
        val g = game ?: return
        if (hostOf(g) != self) return
        val now = clock.nowMs()
        val over = g.log.state.isOver
        if (now - lastProgressMs < timing.statusIdleMs || now - lastStatusMs < timing.statusIdleMs) return
        if (over && statusAfterFinish >= timing.finishedStatusCount) return
        if (over) statusAfterFinish++
        lastStatusMs = now
        outbox.trySend(Outgoing(NetMessage.Status(g.gameId, g.log.length, g.log.hash), unreliable = true))
    }

    /** Host only: removes the current player once their phone left the session. */
    private fun hostDuties() {
        val g = game ?: return
        if (lost || hostOf(g) != self) return
        val state = g.log.state
        if (state.isOver) return
        if (!isGone(g.players[state.current])) return
        val next = g.log.tryAppend(LogEntry.Out(state.current)) ?: return
        commit(g, next)
        sendEntry(next, next.length - 1, tracked = false)
    }

    /**
     * The first seat whose phone has not left. A player this phone has never seen in its member list (a list that
     * lags behind after joining) counts as present, so an incomplete list never makes a phone think it is host.
     */
    private fun hostOf(g: Game): Address? = g.players.firstOrNull { !isGone(it) }

    /** True once [a] was in the member list and is no longer. */
    private fun isGone(a: Address): Boolean = a in everPresent && members.none { it.address == a }

    private fun sendEntry(log: GameLog, index: Int, tracked: Boolean) {
        val g = game ?: return
        val msg = NetMessage.Entry(g.gameId, index, log.hashAt(index + 1), log.entries[index])
        if (tracked) sendingProgress = 0f
        outbox.trySend(Outgoing(msg, retryFailed = true, tracked = tracked))
    }

    private fun commit(g: Game, log: GameLog) {
        game = Game(g.gameId, g.players, g.names, log)
        progress()
    }

    private fun progress() {
        lastProgressMs = clock.nowMs()
        lastStatusMs = Long.MIN_VALUE / 2
        resyncUntilMs = Long.MIN_VALUE
    }

    private fun nameOf(a: Address): String? = members.firstOrNull { it.address == a }?.name

    private fun publish() {
        val g = game
        if (g == null) {
            phaseFlow.value = NetPhase.Lobby(members)
            return
        }
        val state = g.log.state
        val mySeat = g.seatOf(self)
        val link = when {
            lost -> LinkStatus.Lost
            sendingProgress != null -> LinkStatus.Sending(sendingProgress ?: 0f)
            clock.nowMs() < resyncUntilMs -> LinkStatus.Resyncing
            !state.isOver && state.current != mySeat -> LinkStatus.WaitingFor(g.names[state.current])
            else -> LinkStatus.Idle
        }
        val winner = state.winner
        phaseFlow.value = if (winner != null) {
            NetPhase.Finished(g.gameId, g.log, mySeat, winner)
        } else {
            NetPhase.Playing(g.gameId, g.log, mySeat, link)
        }
        snapshotFlow.value = GameSnapshot(state, mySeat, g.names, link)
    }

    // ---- sender ----

    private suspend fun deliver(o: Outgoing) {
        if (o.msg !is NetMessage.Start && game?.gameId != o.msg.gameId) {
            if (o.tracked) events.send(Event.Progress(null))
            return
        }
        val bytes = NetCodec.encode(o.msg)
        when {
            o.unreliable -> session.broadcastUnreliable(bytes)
            o.to != null -> session.send(o.to, bytes)
            else -> {
                val onProgress: ((Float) -> Unit)? =
                    if (o.tracked) { p -> events.trySend(Event.Progress(p)) } else null
                val report = session.broadcast(bytes, onProgress)
                if (o.retryFailed) {
                    val present = session.members.value.map { it.address }.toSet()
                    for (a in report.failed) if (a in present) session.send(a, bytes)
                }
            }
        }
        if (o.tracked) events.send(Event.Progress(null))
    }

    /** Limits. */
    companion object {
        /** Most phones in one game over sound (design section 7.3). */
        const val MAX_PLAYERS: Int = 4

        private val PLACEHOLDER = GameSnapshot(CheckRules.newGame(0L, 2, Variants()), 0, listOf("", ""))
    }
}
