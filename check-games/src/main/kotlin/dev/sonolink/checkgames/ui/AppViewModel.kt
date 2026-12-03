package dev.sonolink.checkgames.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.sonolink.check.GameController
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.RuleError
import dev.sonolink.checkgames.practice.PracticeController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlin.random.Random

/** The screens of Check Games. */
sealed interface Screen {
    /** Entry menu. */
    data object Home : Screen

    /** Choice of the number of bots. */
    data class PracticeSetup(val botCount: Int = 2) : Screen

    /** A game in progress (practice for now). */
    data object Table : Screen
}

/** Local, not-yet-played choices on the table. */
data class TableSelection(val cards: List<Card> = emptyList(), val checkOn: Boolean = false)

/** App-wide state holder: current screen, the running game and the table selection. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel : ViewModel() {
    private val _screen = MutableStateFlow<Screen>(Screen.Home)

    /** The screen to show. */
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val controller = MutableStateFlow<GameController?>(null)
    private val selection = MutableStateFlow(TableSelection())

    private val _message = MutableStateFlow<String?>(null)

    /** A one-line message for a snackbar (refused move), or null. */
    val message: StateFlow<String?> = _message.asStateFlow()

    /** The table to draw, or null when no game runs. */
    val table: StateFlow<TableView?> = controller
        .flatMapLatest { c ->
            if (c == null) {
                flowOf(null)
            } else {
                combine(c.snapshot, selection) { snap, sel -> TablePresenter.present(snap, sel.cards, sel.checkOn) }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Player name used in practice games (settings come with a later task). */
    var playerName: String = "You"

    /** Goes back to the home screen, closing any game. */
    fun goHome() {
        closeGame()
        _screen.value = Screen.Home
    }

    /** Opens the practice setup. */
    fun openPracticeSetup() {
        _screen.value = Screen.PracticeSetup()
    }

    /** Changes the bot count on the practice setup screen. */
    fun setBotCount(count: Int) {
        _screen.value = Screen.PracticeSetup(count.coerceIn(1, PracticeController.MAX_BOTS))
    }

    /** Starts a practice game against [botCount] bots with a random seed. */
    fun startPractice(botCount: Int) {
        closeGame()
        controller.value = PracticeController(playerName, botCount, Random.nextLong(), viewModelScope)
        _screen.value = Screen.Table
    }

    /** Taps a card of the hand. */
    fun toggleCard(card: Card) {
        val s = selection.value
        selection.value = s.copy(cards = TablePresenter.toggle(s.cards, card))
    }

    /** Switches the CHECK announcement for the next play. */
    fun setCheck(on: Boolean) {
        selection.value = selection.value.copy(checkOn = on)
    }

    /** Plays the selected cards; [command] is the suit chosen for a Jack. */
    fun playSelection(command: Suit? = null) {
        val c = controller.value ?: return
        val sel = selection.value
        val view = TablePresenter.present(c.snapshot.value, sel.cards, sel.checkOn)
        report(c.play(TablePresenter.moveFor(sel.cards, command, check = view.checkOn)))
    }

    /** Draws one card or the pending penalty. */
    fun draw() {
        val c = controller.value ?: return
        report(c.draw())
    }

    /** Deals a new practice game with the same players. */
    fun playAgain() {
        (controller.value as? PracticeController)?.playAgain()
        selection.value = TableSelection()
    }

    /** Clears the snackbar message. */
    fun messageShown() {
        _message.value = null
    }

    private fun report(error: RuleError?) {
        if (error == null) selection.value = TableSelection() else _message.value = TablePresenter.errorText(error)
    }

    private fun closeGame() {
        controller.value?.close()
        controller.value = null
        selection.value = TableSelection()
    }

    override fun onCleared() {
        closeGame()
    }
}
