package dev.sonolink.check.rules

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.SplitMix64
import dev.sonolink.check.cards.shuffled
import dev.sonolink.check.cards.shuffledDeck

/**
 * The rules of Check (design section 3.3). Pure functions over immutable [GameState]: the same inputs give the
 * same state on every device.
 */
object CheckRules {
    /** Smallest table. */
    const val MIN_PLAYERS: Int = 2

    /** Largest table (practice mode: the human and 5 bots). */
    const val MAX_PLAYERS: Int = 6

    /** Most cards in one move (doubling). */
    const val MAX_CARDS_PER_PLAY: Int = 4

    /** Cards drawn by a player who forgets to announce CHECK. */
    const val FORGOTTEN_CHECK_PENALTY: Int = 2

    private const val RESHUFFLE_GAMMA: Long = -0x61c8864680b583ebL // 0x9E3779B97F4A7C15

    /** Deals a new game: [Variants.handSize] cards each, one at a time from seat 0, then a non-special starter. */
    fun newGame(seed: Long, playerCount: Int, variants: Variants = Variants()): GameState {
        require(playerCount in MIN_PLAYERS..MAX_PLAYERS) { "playerCount out of range: $playerCount" }
        val deck = shuffledDeck(seed)
        val hands = List(playerCount) { mutableListOf<Card>() }
        var next = 0
        repeat(variants.handSize) {
            for (seat in 0 until playerCount) hands[seat].add(deck[next++])
        }
        val pile = ArrayDeque(deck.subList(next, deck.size))
        var starter = pile.removeFirst()
        var attempts = pile.size
        // A special starter goes to the bottom; bounded so that a pile of specials only cannot loop forever.
        while (starter.isSpecial && attempts > 0) {
            pile.addLast(starter)
            starter = pile.removeFirst()
            attempts--
        }
        return GameState(
            seed = seed,
            variants = variants,
            players = hands.mapIndexed { seat, hand -> PlayerState(id = seat, hand = hand.toList()) },
            drawPile = pile.toList(),
            discard = listOf(starter),
            activeSuit = starter.suit,
            pendingPenalty = 0,
            current = 0,
            reshuffles = 0,
            winner = null,
            lastMove = null,
        )
    }

    /** Null when [move] is legal for the current player, otherwise the reason it is not. */
    fun validate(state: GameState, move: Move): RuleError? {
        if (state.isOver) return RuleError.GAME_OVER
        return when (move) {
            Move.Draw -> null
            is Move.Play -> validatePlay(state, move)
        }
    }

    /** Null when [entry] can be applied to [state]. */
    fun validate(state: GameState, entry: LogEntry): RuleError? = when (entry) {
        is LogEntry.ByPlayer -> validate(state, entry.move)
        is LogEntry.Out -> validateOut(state, entry.seat)
    }

    private fun validatePlay(state: GameState, play: Move.Play): RuleError? {
        val cards = play.cards
        if (cards.isEmpty()) return RuleError.EMPTY_PLAY
        if (cards.toSet().size != cards.size) return RuleError.DUPLICATE_CARD
        val hand = state.players[state.current].hand
        if (!hand.containsAll(cards)) return RuleError.NOT_IN_HAND
        if (cards.size > 1) {
            if (!state.variants.doubling) return RuleError.DOUBLING_DISABLED
            if (cards.size > MAX_CARDS_PER_PLAY) return RuleError.TOO_MANY_CARDS
            if (cards.any { it.rank != cards[0].rank }) return RuleError.MIXED_RANKS
        }
        firstCardError(state, cards[0])?.let { return it }
        val jacks = cards[0].rank == Card.JACK
        if (jacks && play.command == null) return RuleError.COMMAND_REQUIRED
        if (!jacks && play.command != null) return RuleError.COMMAND_NOT_ALLOWED
        return null
    }

    /** Null when [card] may open a move in [state] (matching rule or penalty answer). */
    fun firstCardError(state: GameState, card: Card): RuleError? {
        val v = state.variants
        if (state.pendingPenalty > 0) {
            return when {
                card.isJoker || card.rank == Card.SEVEN -> if (v.stacking) null else RuleError.STACKING_DISABLED
                card.rank == Card.TWO -> if (v.twoBlocks) null else RuleError.TWO_BLOCKS_DISABLED
                card.rank == Card.JACK -> if (v.jackBlocks) null else RuleError.JACK_BLOCKS_DISABLED
                else -> RuleError.MUST_ANSWER_PENALTY
            }
        }
        if (card.isJoker || state.activeSuit == null) return null
        if (card.rank == Card.JACK && v.jackOnAnything) return null
        if (card.suit == state.activeSuit) return null
        val top = state.topCard
        if (state.commandActive) {
            // While a Jack command is in force, rank matching only allows Jack on Jack.
            return if (card.rank == Card.JACK) null else RuleError.COMMAND_ONLY
        }
        return if (!top.isJoker && card.rank == top.rank) null else RuleError.DOES_NOT_MATCH
    }

    private fun validateOut(state: GameState, seat: Int): RuleError? = when {
        state.isOver -> RuleError.GAME_OVER
        seat !in state.players.indices || state.players[seat].out -> RuleError.BAD_SEAT
        else -> null
    }

    /**
     * Every legal play of the current player: each legal first card alone, and with doubling every set of 2 to 4
     * cards of its rank, with each possible last card (other orders give the same state). Jacks command the suit of
     * the last Jack; [Move.Play.check] is set when the play leaves one card.
     */
    fun legalPlays(state: GameState): List<Move.Play> {
        if (state.isOver) return emptyList()
        val hand = state.players[state.current].hand
        val plays = mutableListOf<Move.Play>()
        for (first in hand) {
            if (firstCardError(state, first) != null) continue
            val others = if (state.variants.doubling) {
                hand.filter { it != first && it.rank == first.rank }
            } else {
                emptyList()
            }
            for (subset in subsets(others, MAX_CARDS_PER_PLAY - 1)) {
                if (subset.isEmpty()) {
                    plays += makePlay(hand, listOf(first))
                } else {
                    for (last in subset) plays += makePlay(hand, listOf(first) + (subset - last) + last)
                }
            }
        }
        return plays
    }

    private fun makePlay(hand: List<Card>, cards: List<Card>): Move.Play {
        val command = if (cards[0].rank == Card.JACK) cards.last().suit else null
        return Move.Play(cards, command, check = hand.size - cards.size == 1)
    }

    private fun subsets(items: List<Card>, maxSize: Int): List<List<Card>> {
        var result = listOf(emptyList<Card>())
        for (item in items) {
            result = result + result.filter { it.size < maxSize }.map { it + item }
        }
        return result
    }

    /** Applies a legal [move]; throws [IllegalArgumentException] if it is not legal (check [validate] first). */
    fun apply(state: GameState, move: Move): GameState {
        val error = validate(state, move)
        require(error == null) { "Illegal move $move: $error" }
        return when (move) {
            Move.Draw -> applyDraw(state)
            is Move.Play -> applyPlay(state, move)
        }
    }

    /** Applies a legal log entry. */
    fun apply(state: GameState, entry: LogEntry): GameState = when (entry) {
        is LogEntry.ByPlayer -> apply(state, entry.move)
        is LogEntry.Out -> applyOut(state, entry.seat)
    }

    private fun applyDraw(state: GameState): GameState {
        val seat = state.current
        val wanted = if (state.pendingPenalty > 0) state.pendingPenalty else 1
        val drawn = Table(state).also { it.draw(seat, wanted) }
        val next = nextSeat(state.players, seat, 1)
        return drawn.toState(state).copy(
            pendingPenalty = 0,
            current = next,
            lastMove = AppliedMove(seat, LogEntry.ByPlayer(Move.Draw), cardsDrawn = drawn.lastDrawn),
        )
    }

    private fun applyPlay(state: GameState, play: Move.Play): GameState {
        val seat = state.current
        val cards = play.cards
        val hand = state.players[seat].hand - cards.toSet()
        val discard = state.discard + cards
        val entry = LogEntry.ByPlayer(play)
        val players = state.players.replace(seat) { it.copy(hand = hand, checkCalled = false) }
        if (hand.isEmpty()) {
            return state.copy(players = players, discard = discard, winner = seat, lastMove = AppliedMove(seat, entry))
        }
        val k = cards.size
        val first = cards[0]
        val top = cards.last()
        val facing = state.pendingPenalty > 0
        var penalty = state.pendingPenalty
        var activeSuit = top.suit
        var skipped = 0
        when {
            first.isJoker -> {
                penalty += 4 * k
                activeSuit = null
            }
            first.rank == Card.SEVEN -> penalty += 2 * k
            first.rank == Card.TWO -> if (facing) penalty = 0
            first.rank == Card.JACK -> {
                if (facing) penalty = 0
                activeSuit = play.command
            }
            first.rank == Card.ACE -> skipped = k
        }
        val afterPlay =
            state.copy(players = players, discard = discard, activeSuit = activeSuit, pendingPenalty = penalty)
        var result = afterPlay
        var drawn = 0
        val forgot = hand.size == 1 && !play.check
        if (forgot) {
            val table = Table(afterPlay).also { it.draw(seat, FORGOTTEN_CHECK_PENALTY) }
            drawn = table.lastDrawn
            result = table.toState(afterPlay)
        } else if (hand.size == 1) {
            result = result.copy(players = result.players.replace(seat) { it.copy(checkCalled = true) })
        }
        return result.copy(
            current = nextSeat(result.players, seat, 1 + skipped),
            lastMove = AppliedMove(seat, entry, cardsDrawn = drawn, forgotCheck = forgot, skipped = skipped),
        )
    }

    /** Removes [seat]: its hand goes under the draw pile, the penalty is cleared, the turn passes if it was theirs. */
    fun applyOut(state: GameState, seat: Int): GameState {
        val error = validateOut(state, seat)
        require(error == null) { "Illegal Out($seat): $error" }
        val leaving = state.players[seat]
        val players = state.players.replace(seat) { it.copy(hand = emptyList(), out = true, checkCalled = false) }
        val remaining = players.indices.filter { !players[it].out }
        val current = if (state.current == seat) nextSeat(players, seat, 1) else state.current
        return state.copy(
            players = players,
            drawPile = state.drawPile + leaving.hand,
            pendingPenalty = 0,
            current = current,
            winner = remaining.singleOrNull(),
            lastMove = AppliedMove(seat, LogEntry.Out(seat)),
        )
    }

    /** The seat [steps] active seats after [from], wrapping around and skipping seats that are out. */
    fun nextSeat(players: List<PlayerState>, from: Int, steps: Int): Int {
        var seat = from
        var left = steps
        var guard = players.size * (steps + 1)
        while (left > 0 && guard-- > 0) {
            seat = (seat + 1) % players.size
            if (!players[seat].out) left--
        }
        return seat
    }

    /** Mutable working copy of the piles, used while cards are drawn (with reshuffles). */
    private class Table(state: GameState) {
        private val seed = state.seed
        val hands = state.players.map { it.hand.toMutableList() }
        val pile = ArrayDeque(state.drawPile)
        val discard = state.discard.toMutableList()
        var reshuffles = state.reshuffles
        var lastDrawn = 0
        private val drawers = mutableSetOf<Int>()

        fun draw(seat: Int, count: Int) {
            lastDrawn = 0
            repeat(count) {
                if (pile.isEmpty()) reshuffle()
                if (pile.isEmpty()) return
                hands[seat].add(pile.removeFirst())
                lastDrawn++
                drawers += seat
            }
        }

        private fun reshuffle() {
            if (discard.size <= 1) return
            val top = discard.removeAt(discard.lastIndex)
            val rng = SplitMix64(seed xor ((reshuffles + 1).toLong() * RESHUFFLE_GAMMA))
            pile.addAll(shuffled(discard, rng))
            discard.clear()
            discard.add(top)
            reshuffles++
        }

        fun toState(base: GameState): GameState = base.copy(
            players = base.players.mapIndexed { seat, p ->
                if (seat in drawers) p.copy(hand = hands[seat].toList(), checkCalled = false) else p
            },
            drawPile = pile.toList(),
            discard = discard.toList(),
            reshuffles = reshuffles,
        )
    }

    private inline fun <T> List<T>.replace(index: Int, transform: (T) -> T): List<T> =
        mapIndexed { i, item -> if (i == index) transform(item) else item }
}
