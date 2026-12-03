package dev.sonolink.check.cards

/** The four suits, in code order (`code / 13`). */
enum class Suit(val symbol: String, val isRed: Boolean) {
    SPADES("\u2660", false),
    HEARTS("\u2665", true),
    DIAMONDS("\u2666", true),
    CLUBS("\u2663", false),
}

/**
 * One of the 54 cards. Codes `0..51` are `suit * 13 + (rank - 1)`; `52` and `53` are the two Jokers.
 * Ranks: 1 = Ace, 2..10, 11 = Jack, 12 = Queen, 13 = King; a Joker has rank [JOKER_RANK].
 */
@JvmInline
value class Card(val code: Int) {
    init {
        require(code in 0 until DECK_SIZE) { "Card code out of range: $code" }
    }

    /** True for the two Jokers. */
    val isJoker: Boolean get() = code >= JOKER_1_CODE

    /** The suit, or null for a Joker. */
    val suit: Suit? get() = if (isJoker) null else Suit.entries[code / 13]

    /** 1 (Ace) to 13 (King), or [JOKER_RANK] for a Joker. */
    val rank: Int get() = if (isJoker) JOKER_RANK else code % 13 + 1

    /** Ace, 2, 7, Jack and Joker have an effect when played. */
    val isSpecial: Boolean get() = isJoker || rank == ACE || rank == TWO || rank == SEVEN || rank == JACK

    /** Rank plus suit symbol, for example `10♥`, `J♠`, or `Joker`. */
    fun label(): String = if (isJoker) "Joker" else rankLabel(rank) + (suit?.symbol ?: "")

    override fun toString(): String = label()

    /** Rank constants, builders and the deck size. */
    companion object {
        /** Number of cards in a deck. */
        const val DECK_SIZE: Int = 54
        const val ACE: Int = 1
        const val TWO: Int = 2
        const val SEVEN: Int = 7
        const val JACK: Int = 11
        const val QUEEN: Int = 12
        const val KING: Int = 13

        /** Rank value reported by Jokers. */
        const val JOKER_RANK: Int = 0
        private const val JOKER_1_CODE = 52

        /** First Joker. */
        val JOKER_1: Card = Card(52)

        /** Second Joker. */
        val JOKER_2: Card = Card(53)

        /** The card of [rank] (1..13) in [suit]. */
        fun of(rank: Int, suit: Suit): Card {
            require(rank in ACE..KING) { "Rank out of range: $rank" }
            return Card(suit.ordinal * 13 + rank - 1)
        }

        /** The card with [code], or null when the code is out of range (for untrusted input). */
        fun fromCodeOrNull(code: Int): Card? = if (code in 0 until DECK_SIZE) Card(code) else null

        /** Short text of a rank: `A`, `2`..`10`, `J`, `Q`, `K`. */
        fun rankLabel(rank: Int): String = when (rank) {
            ACE -> "A"
            JACK -> "J"
            QUEEN -> "Q"
            KING -> "K"
            JOKER_RANK -> "Joker"
            else -> rank.toString()
        }

        /** All 54 cards in code order. */
        fun fullDeck(): List<Card> = List(DECK_SIZE) { Card(it) }
    }
}

/**
 * SplitMix64 pseudo-random generator. Used for every shuffle so that all devices compute the same deck from a seed,
 * independent of the platform's `Random` implementation.
 */
class SplitMix64(seed: Long) {
    private var state: Long = seed

    /** Next 64-bit value. */
    fun nextLong(): Long {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr 30)) * MIX_1
        z = (z xor (z ushr 27)) * MIX_2
        return z xor (z ushr 31)
    }

    /** Uniform value in `0 until bound`, using rejection sampling on 31-bit draws to avoid modulo bias. */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive: $bound" }
        val range = 1L shl 31
        val limit = range - range % bound
        while (true) {
            val bits = nextLong() ushr 33
            if (bits < limit) return (bits % bound).toInt()
        }
    }

    private companion object {
        const val GOLDEN_GAMMA: Long = -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
        const val MIX_1: Long = -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
        const val MIX_2: Long = -0x6b2fb644ecceee15L // 0x94D049BB133111EB
    }
}

/** Fisher-Yates shuffle of [cards] driven by [rng], from the last index down. Returns a new list. */
fun shuffled(cards: List<Card>, rng: SplitMix64): List<Card> {
    val out = cards.toMutableList()
    for (i in out.lastIndex downTo 1) {
        val j = rng.nextInt(i + 1)
        val tmp = out[i]
        out[i] = out[j]
        out[j] = tmp
    }
    return out
}

/** The 54 cards shuffled from [seed]; index 0 is the top of the deck. Same seed, same order on every device. */
fun shuffledDeck(seed: Long): List<Card> = shuffled(Card.fullDeck(), SplitMix64(seed))
