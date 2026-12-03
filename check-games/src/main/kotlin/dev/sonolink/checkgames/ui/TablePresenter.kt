package dev.sonolink.checkgames.ui

import dev.sonolink.check.GameSnapshot
import dev.sonolink.check.LinkStatus
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.AppliedMove
import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.LogEntry
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError

/** One opponent chip on the table. */
data class OpponentView(
    val seat: Int,
    val name: String,
    val cardCount: Int,
    val checkCalled: Boolean,
    val isTurn: Boolean,
    val out: Boolean,
)

/** One card of the local hand; [selectionIndex] is the 1-based order badge, or null when not selected. */
data class HandCardView(val card: Card, val selectionIndex: Int?)

/** Everything the table composable draws. Pure data, built by [TablePresenter]. */
data class TableView(
    val opponents: List<OpponentView>,
    val topCard: Card,
    val activeSuit: Suit?,
    val commandActive: Boolean,
    val pendingPenalty: Int,
    val drawPileSize: Int,
    val myName: String,
    val myCheckCalled: Boolean,
    val hand: List<HandCardView>,
    val isMyTurn: Boolean,
    val playLabel: String,
    val playEnabled: Boolean,
    val drawLabel: String,
    val drawEnabled: Boolean,
    val showCheckToggle: Boolean,
    val checkOn: Boolean,
    val needsSuitChoice: Boolean,
    val selectionError: String?,
    val lastMoveText: String?,
    val turnText: String,
    val linkText: String?,
    val winnerName: String?,
    val iWon: Boolean,
)

/** Builds [TableView] from the game snapshot and the local selection; holds no state. */
object TablePresenter {
    /** Most cards the player may select (one move). */
    const val MAX_SELECTION: Int = CheckRules.MAX_CARDS_PER_PLAY

    /** The table for [snapshot], with [selection] selected in that order and the CHECK toggle set to [checkOn]. */
    fun present(snapshot: GameSnapshot, selection: List<Card>, checkOn: Boolean): TableView {
        val state = snapshot.state
        val me = snapshot.mySeat
        val myHand = state.players[me].hand
        val selected = selection.filter { it in myHand }
        val isMyTurn = !state.isOver && state.current == me
        val error = if (isMyTurn && selected.isNotEmpty()) CheckRules.validate(state, moveFor(selected, null)) else null
        val legal = isMyTurn && selected.isNotEmpty() && error == null
        val leavesOne = legal && myHand.size - selected.size == 1
        val winner = state.winner
        return TableView(
            opponents = state.players.indices.filter { it != me }.map { seat ->
                val p = state.players[seat]
                OpponentView(
                    seat = seat,
                    name = nameOf(snapshot, seat),
                    cardCount = p.hand.size,
                    checkCalled = p.checkCalled,
                    isTurn = !state.isOver && state.current == seat,
                    out = p.out,
                )
            },
            topCard = state.topCard,
            activeSuit = state.activeSuit,
            commandActive = state.commandActive,
            pendingPenalty = state.pendingPenalty,
            drawPileSize = state.drawPile.size,
            myName = snapshot.names.getOrElse(me) { "You" },
            myCheckCalled = state.players[me].checkCalled,
            hand = sortHand(myHand).map { card ->
                HandCardView(card, selected.indexOf(card).takeIf { it >= 0 }?.plus(1))
            },
            isMyTurn = isMyTurn,
            playLabel = playLabel(selected.size),
            playEnabled = legal,
            drawLabel = if (state.pendingPenalty > 0) "Draw ${state.pendingPenalty}" else "Draw",
            drawEnabled = isMyTurn,
            showCheckToggle = leavesOne,
            checkOn = leavesOne && checkOn,
            needsSuitChoice = legal && selected.first().rank == Card.JACK,
            selectionError = error?.message,
            lastMoveText = state.lastMove?.let { describe(it, snapshot) },
            turnText = turnText(snapshot),
            linkText = linkText(snapshot.link),
            winnerName = winner?.let { nameOf(snapshot, it) },
            iWon = winner == me,
        )
    }

    /**
     * The move for [selection]. A Jack play without an explicit [command] uses the last Jack's suit, which keeps
     * validation meaningful before the player picks the suit.
     */
    fun moveFor(selection: List<Card>, command: Suit?, check: Boolean = false): Move.Play {
        val jacks = selection.firstOrNull()?.rank == Card.JACK
        val cmd = if (jacks) command ?: selection.last().suit else null
        return Move.Play(selection, cmd, check)
    }

    /**
     * New selection after tapping [card]: a selected card is removed (later badges move up), an unselected one is
     * appended, up to [MAX_SELECTION] cards.
     */
    fun toggle(selection: List<Card>, card: Card): List<Card> = when {
        card in selection -> selection - card
        selection.size >= MAX_SELECTION -> selection
        else -> selection + card
    }

    /** Hand order on screen: by suit (Jokers last), then by rank. */
    fun sortHand(hand: List<Card>): List<Card> =
        hand.sortedWith(compareBy<Card> { it.suit?.ordinal ?: Suit.entries.size }.thenBy { it.rank })

    /** Card name for screen readers: "7 of hearts", "Jack of spades", "Joker". */
    fun spokenName(card: Card): String {
        val suit = card.suit ?: return "Joker"
        val rank = when (card.rank) {
            Card.ACE -> "Ace"
            Card.JACK -> "Jack"
            Card.QUEEN -> "Queen"
            Card.KING -> "King"
            else -> card.rank.toString()
        }
        return "$rank of ${suit.name.lowercase()}"
    }

    /** "Play", "Play 1 card", "Play 3 cards". */
    fun playLabel(count: Int): String = when (count) {
        0 -> "Play"
        1 -> "Play 1 card"
        else -> "Play $count cards"
    }

    /** Human-readable text of the last applied entry. */
    fun describe(move: AppliedMove, snapshot: GameSnapshot): String {
        val who = nameOf(snapshot, move.seat)
        return when (val entry = move.entry) {
            is LogEntry.Out -> "$who left the game"
            is LogEntry.ByPlayer -> when (val m = entry.move) {
                Move.Draw -> "$who drew ${cardsText(move.cardsDrawn)}"
                is Move.Play -> buildString {
                    append(who).append(" played ").append(m.cards.joinToString(" ") { it.label() })
                    m.command?.let { append(", commands ").append(it.symbol) }
                    if (move.skipped == 1) append(", skips a player")
                    if (move.skipped > 1) append(", skips ${move.skipped} players")
                    if (move.forgotCheck) append(", forgot CHECK and draws ${move.cardsDrawn}")
                    else if (snapshot.state.players[move.seat].checkCalled) append(", CHECK!")
                }
            }
        }
    }

    private fun cardsText(n: Int) = if (n == 1) "1 card" else "$n cards"

    private fun turnText(snapshot: GameSnapshot): String {
        val state = snapshot.state
        state.winner?.let { return if (it == snapshot.mySeat) "You win!" else "${nameOf(snapshot, it)} wins" }
        val mine = state.current == snapshot.mySeat
        val who = if (mine) "Your turn" else "${nameOf(snapshot, state.current)}'s turn"
        return when {
            state.pendingPenalty > 0 && mine -> "$who: stack, block or draw ${state.pendingPenalty}"
            state.pendingPenalty > 0 -> "$who (facing +${state.pendingPenalty})"
            else -> who
        }
    }

    private fun linkText(link: LinkStatus): String? = when (link) {
        LinkStatus.Idle -> null
        is LinkStatus.Sending -> "Sending by sound\u2026 ${(link.progress * 100).toInt()} %"
        is LinkStatus.WaitingFor -> "Waiting for ${link.name}\u2026"
        LinkStatus.Resyncing -> "Resynchronising\u2026"
        LinkStatus.Lost -> "Connection lost"
    }

    private fun nameOf(snapshot: GameSnapshot, seat: Int): String =
        if (seat == snapshot.mySeat) "You" else snapshot.names.getOrElse(seat) { "Player ${seat + 1}" }

    /** Message of a refused move, for a snackbar. */
    fun errorText(error: RuleError): String = error.message
}
