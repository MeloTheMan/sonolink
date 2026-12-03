package dev.sonolink.check.rules

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit

/** Card from a short name: `7H`, `10S`, `JD`, `AC`, `QH`, `KS`, `X1`/`X2` for the Jokers. */
fun c(name: String): Card {
    if (name == "X1") return Card.JOKER_1
    if (name == "X2") return Card.JOKER_2
    val suit = when (name.last()) {
        'S' -> Suit.SPADES
        'H' -> Suit.HEARTS
        'D' -> Suit.DIAMONDS
        'C' -> Suit.CLUBS
        else -> error("bad suit in $name")
    }
    val rank = when (val r = name.dropLast(1)) {
        "A" -> 1
        "J" -> 11
        "Q" -> 12
        "K" -> 13
        else -> r.toInt()
    }
    return Card.of(rank, suit)
}

/** Cards from space-separated short names. */
fun cards(names: String): List<Card> = names.split(" ").filter { it.isNotBlank() }.map(::c)

/**
 * A hand-built table that still holds all 54 cards: the cards not placed in hands or on the discard pile form the
 * draw pile (in code order) unless [drawPile] is given, in which case the rest goes under the discard pile's top.
 */
fun table(
    hands: List<String>,
    top: String,
    activeSuit: Suit? = c(top).suit,
    penalty: Int = 0,
    current: Int = 0,
    variants: Variants = Variants(),
    drawPile: String? = null,
): GameState {
    val handCards = hands.map(::cards)
    val topCard = c(top)
    val used = handCards.flatten() + topCard
    require(used.toSet().size == used.size) { "card used twice" }
    val rest = Card.fullDeck().filter { it !in used }
    val pile: List<Card>
    val discard: List<Card>
    if (drawPile == null) {
        pile = rest
        discard = listOf(topCard)
    } else {
        pile = cards(drawPile)
        discard = rest.filter { it !in pile } + topCard
    }
    return GameState(
        seed = 1234L,
        variants = variants,
        players = handCards.mapIndexed { i, h -> PlayerState(i, h) },
        drawPile = pile,
        discard = discard,
        activeSuit = activeSuit,
        pendingPenalty = penalty,
        current = current,
        reshuffles = 0,
        winner = null,
        lastMove = null,
    ).assert54("table")
}

/** Fails unless the state holds exactly 54 cards; returns the state for chaining. */
fun GameState.assert54(context: String = ""): GameState {
    check(cardCount() == 54) { "card count ${cardCount()} != 54 $context" }
    return this
}

/** Plays [names] for the current player (and checks the 54-card invariant). */
fun GameState.play(names: String, command: Suit? = null, check: Boolean = false): GameState =
    CheckRules.apply(this, Move.Play(cards(names), command, check)).assert54("after play $names")

/** Draws for the current player (and checks the 54-card invariant). */
fun GameState.draw(): GameState = CheckRules.apply(this, Move.Draw).assert54("after draw")

/** Removes [seat] (and checks the 54-card invariant). */
fun GameState.out(seat: Int): GameState = CheckRules.applyOut(this, seat).assert54("after out $seat")

/** The validation result of playing [names]. */
fun GameState.errorOf(names: String, command: Suit? = null): RuleError? =
    CheckRules.validate(this, Move.Play(cards(names), command))

/** Hand of [seat]. */
fun GameState.hand(seat: Int): List<Card> = players[seat].hand
