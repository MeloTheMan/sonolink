package dev.sonolink.check.rules

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit

/**
 * Rule switches chosen by the host. Encoded on the wire as one bitmask byte plus the hand size byte.
 */
data class Variants(
    val doubling: Boolean = true,
    val stacking: Boolean = true,
    val twoBlocks: Boolean = true,
    val jackBlocks: Boolean = true,
    val jackOnAnything: Boolean = false,
    val handSize: Int = 5,
) {
    init {
        require(handSize in MIN_HAND..MAX_HAND) { "handSize out of range: $handSize" }
    }

    /** Two bytes: `[flags][handSize]`, flags bit 0 doubling .. bit 4 jackOnAnything. */
    fun encode(): ByteArray {
        var flags = 0
        if (doubling) flags = flags or 0x01
        if (stacking) flags = flags or 0x02
        if (twoBlocks) flags = flags or 0x04
        if (jackBlocks) flags = flags or 0x08
        if (jackOnAnything) flags = flags or 0x10
        return byteArrayOf(flags.toByte(), handSize.toByte())
    }

    /** Wire format helpers. */
    companion object {
        const val MIN_HAND: Int = 3
        const val MAX_HAND: Int = 7

        /** Encoded length in bytes. */
        const val ENCODED_SIZE: Int = 2

        /** Decodes [ENCODED_SIZE] bytes at [offset]; null on short input, unknown flags or a bad hand size. */
        fun decode(bytes: ByteArray, offset: Int = 0): Variants? {
            if (offset < 0 || bytes.size - offset < ENCODED_SIZE) return null
            val flags = bytes[offset].toInt() and 0xFF
            val hand = bytes[offset + 1].toInt() and 0xFF
            if (flags and 0xE0 != 0 || hand !in MIN_HAND..MAX_HAND) return null
            return Variants(
                doubling = flags and 0x01 != 0,
                stacking = flags and 0x02 != 0,
                twoBlocks = flags and 0x04 != 0,
                jackBlocks = flags and 0x08 != 0,
                jackOnAnything = flags and 0x10 != 0,
                handSize = hand,
            )
        }
    }
}

/** One seat at the table. [checkCalled] is true while the player holds one card after announcing CHECK. */
data class PlayerState(
    val id: Int,
    val hand: List<Card>,
    val out: Boolean = false,
    val checkCalled: Boolean = false,
)

/** A move chosen by the player whose turn it is. */
sealed interface Move {
    /**
     * Places [cards] in the given order (the last one becomes the top card). [command] is required when the cards
     * are Jacks and forbidden otherwise. [check] is the CHECK announcement.
     */
    data class Play(val cards: List<Card>, val command: Suit? = null, val check: Boolean = false) : Move

    /** Draws one card, or the whole pending penalty. Ends the turn. */
    data object Draw : Move
}

/** One entry of the move log: a move by the current player, or the removal of a seat that left. */
sealed interface LogEntry {
    /** A move by the player whose turn it was. */
    data class ByPlayer(val move: Move) : LogEntry

    /** The seat left the game; its cards go under the draw pile. */
    data class Out(val seat: Int) : LogEntry
}

/** What the last entry did, for status messages on the table. */
data class AppliedMove(
    val seat: Int,
    val entry: LogEntry,
    /** Cards actually drawn by [seat] during the entry (voluntary draw, penalty, or forgotten CHECK). */
    val cardsDrawn: Int = 0,
    val forgotCheck: Boolean = false,
    /** Number of players skipped by Aces. */
    val skipped: Int = 0,
)

/** Complete state of a game. Everything is derived from the seed, the variants and the log. */
data class GameState(
    val seed: Long,
    val variants: Variants,
    val players: List<PlayerState>,
    /** Index 0 is the top of the draw pile. */
    val drawPile: List<Card>,
    /** The last element is the top card. */
    val discard: List<Card>,
    /** Suit to follow; null means anything goes (Joker on top, no penalty). */
    val activeSuit: Suit?,
    val pendingPenalty: Int,
    /** Seat index of the player to move. */
    val current: Int,
    val reshuffles: Int,
    /** Seat index of the winner, or null while the game runs. */
    val winner: Int?,
    val lastMove: AppliedMove?,
) {
    /** The face-up card everybody must follow. */
    val topCard: Card get() = discard.last()

    /** True once somebody won. */
    val isOver: Boolean get() = winner != null

    /** True while a Jack command is in force (a Jack on top). */
    val commandActive: Boolean get() = !topCard.isJoker && topCard.rank == Card.JACK

    /** Total number of cards in hands, draw pile and discard pile; always 54. */
    fun cardCount(): Int = players.sumOf { it.hand.size } + drawPile.size + discard.size
}

/** Why a move is refused. */
enum class RuleError(val message: String) {
    GAME_OVER("The game is over."),
    NOT_YOUR_TURN("It is not your turn."),
    EMPTY_PLAY("Select at least one card."),
    NOT_IN_HAND("That card is not in your hand."),
    DUPLICATE_CARD("The same card was selected twice."),
    DOUBLING_DISABLED("Doubling is switched off."),
    TOO_MANY_CARDS("At most four cards at once."),
    MIXED_RANKS("All cards must have the same rank."),
    DOES_NOT_MATCH("The card does not match the suit or the rank."),
    COMMAND_ONLY("Only the commanded suit, a Jack or a Joker can be played."),
    MUST_ANSWER_PENALTY("Stack, block or draw the penalty."),
    STACKING_DISABLED("Stacking is switched off."),
    TWO_BLOCKS_DISABLED("The 2 does not block in this game."),
    JACK_BLOCKS_DISABLED("The Jack does not block in this game."),
    COMMAND_REQUIRED("Choose the suit to command."),
    COMMAND_NOT_ALLOWED("Only a Jack commands a suit."),
    BAD_SEAT("No such player at the table."),
}
