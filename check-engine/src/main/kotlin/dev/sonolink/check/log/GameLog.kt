package dev.sonolink.check.log

import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.RuleError
import dev.sonolink.check.rules.Variants

/** Everything besides the log that determines a game: the seed, the variants and the number of seats. */
data class StartInfo(val seed: Long, val variants: Variants, val playerCount: Int) {
    init {
        require(playerCount in CheckRules.MIN_PLAYERS..CheckRules.MAX_PLAYERS) { "playerCount $playerCount" }
    }

    /** The dealt state before any move. */
    fun initialState(): GameState = CheckRules.newGame(seed, playerCount, variants)
}

/**
 * Immutable, validated move log. [state] is always the result of applying every entry to the start state, and
 * [hashes] holds the chained [LogHash] after each prefix (`hashes[0]` is the empty log).
 */
class GameLog private constructor(
    val start: StartInfo,
    val entries: List<LogEntry>,
    private val hashes: List<Int>,
    val state: GameState,
) {
    /** Number of entries. */
    val length: Int get() = entries.size

    /** Hash of the whole log. */
    val hash: Int get() = hashes.last()

    /** Hash of the first [length] entries (0..[GameLog.length]). */
    fun hashAt(length: Int): Int = hashes[length]

    /** Why [entry] cannot be appended, or null when it can. */
    fun validate(entry: LogEntry): RuleError? = CheckRules.validate(state, entry)

    /** A log with [entry] appended; throws [IllegalArgumentException] when it is not legal. */
    fun append(entry: LogEntry): GameLog =
        tryAppend(entry) ?: throw IllegalArgumentException("Illegal entry $entry: ${validate(entry)}")

    /** A log with [entry] appended, or null when it is not legal. */
    fun tryAppend(entry: LogEntry): GameLog? {
        if (validate(entry) != null) return null
        return GameLog(start, entries + entry, hashes + LogHash.next(hash, entry), CheckRules.apply(state, entry))
    }

    /**
     * Rolls back to the first [index] entries and appends [entry] there (used when the host's `Out` replaces a move
     * at the same index). Later entries are dropped. Null if [index] is out of range or the entry is not legal.
     */
    fun replaceAt(index: Int, entry: LogEntry): GameLog? {
        if (index !in 0..length) return null
        return of(start, entries.take(index))?.tryAppend(entry)
    }

    /** Rebuilds the state from scratch by replaying every entry; always equal to [state]. */
    fun replay(): GameState = entries.fold(start.initialState()) { s, e -> CheckRules.apply(s, e) }

    /** Factories. */
    companion object {
        /** An empty log for a new game. */
        fun start(start: StartInfo): GameLog =
            GameLog(start, emptyList(), listOf(LogHash.INITIAL), start.initialState())

        /** The log made of [entries], or null as soon as one of them is not legal. */
        fun of(start: StartInfo, entries: List<LogEntry>): GameLog? {
            var log = start(start)
            for (e in entries) log = log.tryAppend(e) ?: return null
            return log
        }
    }
}
