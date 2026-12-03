package dev.sonolink.checkgames.practice

import dev.sonolink.check.GameController
import dev.sonolink.check.GameSnapshot
import dev.sonolink.check.bots.Bot
import dev.sonolink.check.cards.SplitMix64
import dev.sonolink.check.log.GameLog
import dev.sonolink.check.log.StartInfo
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError
import dev.sonolink.check.rules.Variants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Practice game: the human at seat 0 against [botCount] bots, no audio. After each move, while a bot is to play,
 * it waits [botDelayMs] (virtual time in tests) and plays the bot's move. All state changes happen on [scope]'s
 * dispatcher (the main thread in the app), so no locking is needed.
 */
class PracticeController(
    humanName: String,
    botCount: Int,
    seed: Long,
    private val scope: CoroutineScope,
    private val variants: Variants = Variants(),
    private val botDelayMs: Long = BOT_DELAY_MS,
) : GameController {
    private val names = listOf(humanName) + BOT_NAMES.take(botCount)
    private val bots = List(botCount) { Bot(seed + 1 + it) }
    private var gameSeed = seed
    private var log = GameLog.start(StartInfo(seed, variants, botCount + 1))
    private val _snapshot = MutableStateFlow(snapshotOf(log))
    private var botJob: Job? = null

    init {
        require(botCount in 1..MAX_BOTS) { "botCount out of range: $botCount" }
    }

    override val snapshot: StateFlow<GameSnapshot> = _snapshot.asStateFlow()

    /** The full move log of the current game. */
    val gameLog: GameLog get() = log

    override fun play(move: Move.Play): RuleError? = humanMove(move)

    override fun draw(): RuleError? = humanMove(Move.Draw)

    private fun humanMove(move: Move): RuleError? {
        val state = log.state
        if (state.isOver) return RuleError.GAME_OVER
        if (state.current != HUMAN_SEAT) return RuleError.NOT_YOUR_TURN
        val entry = LogEntry.ByPlayer(move)
        log.validate(entry)?.let { return it }
        commit(log.append(entry))
        return null
    }

    /** Deals a new game with a fresh seed, same players. */
    fun playAgain() {
        botJob?.cancel()
        gameSeed = SplitMix64(gameSeed).nextLong()
        commit(GameLog.start(StartInfo(gameSeed, variants, names.size)))
    }

    override fun close() {
        botJob?.cancel()
    }

    private fun commit(newLog: GameLog) {
        log = newLog
        _snapshot.value = snapshotOf(newLog)
        if (!newLog.state.isOver && newLog.state.current != HUMAN_SEAT && botJob?.isActive != true) {
            botJob = scope.launch { runBots() }
        }
    }

    private suspend fun runBots() {
        while (!log.state.isOver && log.state.current != HUMAN_SEAT) {
            delay(botDelayMs)
            val state = log.state
            val move = bots[state.current - 1].choose(state)
            log = log.append(LogEntry.ByPlayer(move))
            _snapshot.value = snapshotOf(log)
        }
    }

    private fun snapshotOf(log: GameLog) = GameSnapshot(log.state, HUMAN_SEAT, names)

    /** Defaults. */
    companion object {
        /** Seat of the human player. */
        const val HUMAN_SEAT: Int = 0

        /** Pause before each bot move, so the human can follow. */
        const val BOT_DELAY_MS: Long = 800

        /** Most bots at a practice table. */
        const val MAX_BOTS: Int = 5

        /** Names of the bots, in seat order. */
        val BOT_NAMES: List<String> = listOf("Pumpkin", "Ghost", "Bat", "Skull", "Witch")
    }
}
