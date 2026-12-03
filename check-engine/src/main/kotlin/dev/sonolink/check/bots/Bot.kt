package dev.sonolink.check.bots

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.SplitMix64
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.Move

/**
 * A simple Check player (design section 5). [choose] is a pure function of the bot seed and the state, so a bot
 * plays the same way on every device and in every replay.
 */
class Bot(private val seed: Long, private val forgetCheckPercent: Int = DEFAULT_FORGET_PERCENT) {
    /** The move of [seat] in [state]; only legal moves are returned. [seat] must be the current player. */
    fun choose(state: GameState, seat: Int = state.current): Move {
        require(seat == state.current && !state.isOver) { "Bot asked to move out of turn" }
        val hand = state.players[seat].hand
        val plays = CheckRules.legalPlays(state)
        if (plays.isEmpty()) return Move.Draw
        val next = state.players[CheckRules.nextSeat(state.players, seat, 1)]
        val winning = plays.firstOrNull { it.cards.size == hand.size }
        val chosen = when {
            winning != null -> winning
            state.pendingPenalty > 0 -> answerPenalty(plays, hand, next.hand.size)
            next.hand.size == 1 -> attack(plays) ?: shed(plays)
            else -> shed(plays)
        } ?: return Move.Draw
        return finish(state, chosen, hand)
    }

    private fun answerPenalty(plays: List<Move.Play>, hand: List<Card>, nextHandSize: Int): Move.Play? {
        val sevens = plays.filter { it.cards[0].rank == Card.SEVEN }
        val jokers = plays.filter { it.cards[0].isJoker }
        val stackers = hand.count { it.isJoker || it.rank == Card.SEVEN }
        val stack = sevens.maxByOrNull { it.cards.size } ?: jokers.maxByOrNull { it.cards.size }
        if (stack != null && (nextHandSize <= 2 || stackers >= 2)) return stack
        val block = plays.filter { it.cards[0].rank == Card.TWO }.maxByOrNull { it.cards.size }
            ?: plays.filter { it.cards[0].rank == Card.JACK }.minByOrNull { it.cards.size }
        return block ?: stack
    }

    private fun attack(plays: List<Move.Play>): Move.Play? =
        plays.filter { it.cards[0].isJoker || it.cards[0].rank == Card.SEVEN || it.cards[0].rank == Card.ACE }
            .maxByOrNull { it.cards.size }

    /** Sheds as many cards as possible, plain cards first, keeping Jokers and Jacks while another option exists. */
    private fun shed(plays: List<Move.Play>): Move.Play? {
        val keepers = plays.filter { it.cards[0].isJoker || it.cards[0].rank == Card.JACK }
        val pool = (plays - keepers.toSet()).ifEmpty { keepers }
        return pool.maxByOrNull { play ->
            val plain = play.cards.count { !it.isSpecial }
            plain * 10 + play.cards.size
        }
    }

    /** Picks the command suit, the CHECK announcement (with a seeded chance of forgetting) and keeps it legal. */
    private fun finish(state: GameState, play: Move.Play, hand: List<Card>): Move.Play {
        val rest = hand - play.cards.toSet()
        val command = if (play.cards[0].rank == Card.JACK) favouriteSuit(rest, play.cards.last().suit) else null
        val check = rest.size == 1 && rng(state).nextInt(100) >= forgetCheckPercent
        return play.copy(command = command, check = check)
    }

    private fun favouriteSuit(cards: List<Card>, fallback: Suit?): Suit {
        val counts = Suit.entries.associateWith { suit -> cards.count { it.suit == suit } }
        val best = counts.maxByOrNull { it.value }
        return if (best == null || best.value == 0) fallback ?: Suit.SPADES else best.key
    }

    private fun rng(state: GameState): SplitMix64 {
        var h = seed xor state.seed
        h = h * 31 + state.discard.size
        h = h * 31 + state.drawPile.size
        h = h * 31 + state.reshuffles
        h = h * 31 + state.current
        for (card in state.players[state.current].hand) h = h * 31 + card.code
        return SplitMix64(h)
    }

    /** Defaults. */
    companion object {
        /** Chance, in percent, that a bot forgets to announce CHECK. */
        const val DEFAULT_FORGET_PERCENT: Int = 10
    }
}
