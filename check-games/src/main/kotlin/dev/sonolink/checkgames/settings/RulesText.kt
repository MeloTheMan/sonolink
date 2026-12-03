package dev.sonolink.checkgames.settings

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.Variants

/** One house-rule switch of the Settings screen, with its text and how it reads and writes [Variants]. */
enum class VariantSwitch(val title: String, val detail: String) {
    DOUBLING("Doubling", "Play up to 4 cards of the same rank at once."),
    STACKING("Stacking", "Answer a 7 or a Joker with another 7 or Joker to pass the penalty on."),
    TWO_BLOCKS("2 blocks", "A 2 cancels a pending penalty."),
    JACK_BLOCKS("Jack blocks", "A Jack cancels a pending penalty, then commands a suit."),
    JACK_ON_ANYTHING("Jack on anything", "A Jack may be played on any card, not only on its suit or rank."),
    ;

    /** The switch value in [v]. */
    fun get(v: Variants): Boolean = when (this) {
        DOUBLING -> v.doubling
        STACKING -> v.stacking
        TWO_BLOCKS -> v.twoBlocks
        JACK_BLOCKS -> v.jackBlocks
        JACK_ON_ANYTHING -> v.jackOnAnything
    }

    /** [v] with this switch set to [on]. */
    fun set(v: Variants, on: Boolean): Variants = when (this) {
        DOUBLING -> v.copy(doubling = on)
        STACKING -> v.copy(stacking = on)
        TWO_BLOCKS -> v.copy(twoBlocks = on)
        JACK_BLOCKS -> v.copy(jackBlocks = on)
        JACK_ON_ANYTHING -> v.copy(jackOnAnything = on)
    }
}

/** Text of the How to play screen and of the house-rule summaries (design §3.3 and §7.3). Pure Kotlin. */
object RulesText {
    /** One titled paragraph of How to play; [example] are cards drawn next to it. */
    data class Section(val title: String, val body: String, val example: List<Card> = emptyList())

    /** Fairness note of design §7.3. */
    const val FAIRNESS_NOTE: String =
        "Every phone computes the whole deal from a shared seed, and the app only hides the other hands. " +
            "A modified app could read them: play with friends you trust."

    /** How to play, for the default house rules. */
    val sections: List<Section> = listOf(
        Section(
            "Goal",
            "Be the first to get rid of all your cards. Each player gets 5 cards (3 to 7 in Settings), one card " +
                "is turned face up to start the discard pile, and the rest is the draw pile.",
        ),
        Section(
            "Your turn",
            "Play a card of the same suit as the top card, or of the same rank. If you cannot or do not want to " +
                "play, draw one card; the turn passes.",
            listOf(Card.of(9, Suit.HEARTS), Card.of(9, Suit.CLUBS)),
        ),
        Section(
            "Doubling",
            "You may play up to 4 cards of the same rank together. The last card you lay is the new top card.",
        ),
        Section(
            "7: draw 2",
            "The next player draws 2 cards, unless they answer with a 7 or a Joker (the penalty adds up and passes " +
                "on), a 2 (the penalty is cancelled) or a Jack (cancelled, then the Jack commands a suit).",
            listOf(Card.of(Card.SEVEN, Suit.SPADES)),
        ),
        Section(
            "Joker: draw 4",
            "A Joker can be played on anything. The next player draws 4 cards unless they answer it, and after " +
                "the draw any card may be played.",
            listOf(Card.JOKER_1),
        ),
        Section(
            "Ace: skip",
            "The next player misses their turn. Two Aces skip two players.",
            listOf(Card.of(Card.ACE, Suit.DIAMONDS)),
        ),
        Section(
            "Jack: command",
            "Play a Jack on its suit or rank and choose the suit the next player must follow.",
            listOf(Card.of(Card.JACK, Suit.CLUBS)),
        ),
        Section(
            "CHECK!",
            "When a play leaves you with one card, switch CHECK on before you play. If you forget, you draw 2 cards.",
        ),
        Section(
            "Playing by sound",
            "Up to 3 phones share a table. Each move travels by sound and takes a few seconds to reach every phone; " +
                "keep the phones close together with the media volume up. The host sets the house rules in " +
                "Settings before hosting.",
        ),
        Section("Fair play", FAIRNESS_NOTE),
    )

    /** One-line summary of [v], for example `5 cards each. Doubling, Stacking, 2 blocks, Jack blocks.` */
    fun summary(v: Variants): String {
        val on = VariantSwitch.entries.filter { it.get(v) }.map { it.title }
        val rules = if (on.isEmpty()) "No special rule switched on." else on.joinToString(", ") + "."
        return "${v.handSize} cards each. $rules"
    }

    /** Lobby line: the host sees its own rules; a guest learns them with the deal. */
    fun lobbyLine(hostVariants: Variants?): String = if (hostVariants == null) {
        "House rules are set by the host and arrive with the deal."
    } else {
        "House rules: ${summary(hostVariants)}"
    }
}
