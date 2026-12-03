package dev.sonolink.checkgames.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.sonolink.android.SonoLinkAndroid
import dev.sonolink.check.GameController
import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.net.NetGame
import dev.sonolink.check.net.NetPhase
import dev.sonolink.check.rules.RuleError
import dev.sonolink.checkgames.multiplayer.GameItemView
import dev.sonolink.checkgames.multiplayer.LobbyPresenter
import dev.sonolink.checkgames.multiplayer.LobbyView
import dev.sonolink.checkgames.multiplayer.MultiplayerManager
import dev.sonolink.checkgames.practice.PracticeController
import dev.sonolink.checkgames.settings.Settings
import dev.sonolink.checkgames.settings.SettingsStore
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.SonoEvent
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.core.util.SessionId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.random.Random

/** The screens of Check Games. */
sealed interface Screen {
    /** Entry menu. */
    data object Home : Screen

    /** Choice of the number of bots. */
    data class PracticeSetup(val botCount: Int = 2) : Screen

    /** Waiting room of a multiplayer table, for the host and the guests. */
    data object Lobby : Screen

    /** List of nearby tables. */
    data object JoinList : Screen

    /** Name, sound profile and house rules. */
    data object Settings : Screen

    /** How to play. */
    data object Rules : Screen

    /** A game in progress (practice or multiplayer). */
    data object Table : Screen
}

/** Local, not-yet-played choices on the table. */
data class TableSelection(val cards: List<Card> = emptyList(), val checkOn: Boolean = false)

/** Join list state: nearby games, the one being joined and the last failure. */
data class JoinListView(val games: List<GameItemView>, val joining: SessionId?, val error: String?)

/** App-wide state holder: current screen, the running game, the table selection and multiplayer. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val settingsStore = SettingsStore(application)
    private val _settings = MutableStateFlow(settingsStore.load())

    /** Current settings. */
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private val _screen = MutableStateFlow<Screen>(Screen.Home)

    /** The screen to show. */
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val controller = MutableStateFlow<GameController?>(null)
    private val selection = MutableStateFlow(TableSelection())
    private val _message = MutableStateFlow<String?>(null)

    /** A one-line message for a snackbar (refused move, link error), or null. */
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _permissionDenied = MutableStateFlow(false)

    /** True after the microphone permission was refused; Home then shows an explanation. */
    val permissionDenied: StateFlow<Boolean> = _permissionDenied.asStateFlow()

    private val _volumeHint = MutableStateFlow<String?>(null)

    /** "Turn the volume up" hint for the multiplayer screens, or null. */
    val volumeHint: StateFlow<String?> = _volumeHint.asStateFlow()

    private val multiplayer = MultiplayerManager(
        scope = viewModelScope,
        clock = SonoLinkAndroid.clock,
        random = Random(SecureRandom().nextLong()),
        createLink = {
            val s = _settings.value
            SonoLinkAndroid.create(application, SonoLinkConfig(s.name, appTag = APP_TAG, profile = s.profile))
        },
        disposeLink = { SonoLinkAndroid.dispose(it) },
    )

    private val starting = MutableStateFlow(false)
    private val joining = MutableStateFlow<SessionId?>(null)
    private val joinError = MutableStateFlow<String?>(null)
    private var phaseJob: Job? = null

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

    /** The lobby of the multiplayer game, or null. */
    val lobby: StateFlow<LobbyView?> = multiplayer.game
        .flatMapLatest { g ->
            if (g == null) {
                flowOf(null)
            } else {
                combine(g.phase, starting) { phase, isStarting ->
                    (phase as? NetPhase.Lobby)?.let {
                        LobbyPresenter.lobby(
                            isHost = hosting, it.players, g.selfAddress, isStarting,
                            hostVariants = if (hosting) _settings.value.variants else null,
                        )
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Nearby games for the join list. */
    val joinList: StateFlow<JoinListView> =
        combine(multiplayer.discovered.map { LobbyPresenter.games(it) }, joining, joinError) { games, j, e ->
            JoinListView(games, j, e)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, JoinListView(emptyList(), null, null))

    /** True when the table belongs to a multiplayer game (back asks before leaving). */
    val inMultiplayerGame: Boolean get() = controller.value is NetGame

    /** True when this phone created the multiplayer table. */
    var hosting: Boolean = false
        private set

    init {
        viewModelScope.launch {
            multiplayer.lastEvent.collect { ev ->
                when (ev) {
                    is SonoEvent.LinkError -> _message.value = "Audio problem: ${ev.message}"
                    is SonoEvent.SessionLost -> _message.value = "You are no longer connected to the table."
                    is SonoEvent.MemberLeft -> if (controller.value is NetGame) {
                        _message.value = "${ev.member.name} left the table."
                    }
                    else -> Unit
                }
            }
        }
    }

    /** Goes back to the home screen, closing any game and releasing the microphone. */
    fun goHome() {
        closeGame()
        joinError.value = null
        joining.value = null
        _screen.value = Screen.Home
        viewModelScope.launch { multiplayer.stop() }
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
        val s = _settings.value
        controller.value =
            PracticeController(s.name, botCount, Random.nextLong(), viewModelScope, variants = s.variants)
        _screen.value = Screen.Table
    }

    /** Opens the settings screen. */
    fun openSettings() {
        _screen.value = Screen.Settings
    }

    /** Opens How to play. */
    fun openRules() {
        _screen.value = Screen.Rules
    }

    /** Saves new settings; the sound link is rebuilt on next use when the name or the profile changed. */
    fun updateSettings(edited: Settings) {
        val clean = Settings.cleanName(edited.name) ?: _settings.value.name
        val next = edited.copy(name = clean)
        val previous = _settings.value
        if (next == previous) return
        _settings.value = next
        settingsStore.save(next)
        if (next.name != previous.name || next.profile != previous.profile) {
            viewModelScope.launch { multiplayer.reset() }
        }
    }

    /** Records the microphone permission answer. */
    fun onPermissionResult(granted: Boolean) {
        _permissionDenied.value = !granted
    }

    /** Updates the volume hint from the current media volume ratio. */
    fun onVolumeRatio(ratio: Float) {
        _volumeHint.value = LobbyPresenter.volumeHint(ratio)
    }

    /** Creates a table and opens its lobby. Call only with the microphone permission. */
    fun hostGame() {
        _permissionDenied.value = false
        closeGame()
        hosting = true
        _screen.value = Screen.Lobby
        viewModelScope.launch {
            val game = runLink { multiplayer.host(_settings.value.name) } ?: return@launch
            watch(game)
        }
    }

    /** Opens the list of nearby tables. Call only with the microphone permission. */
    fun openJoinList() {
        _permissionDenied.value = false
        closeGame()
        hosting = false
        joinError.value = null
        _screen.value = Screen.JoinList
        viewModelScope.launch {
            runLink {
                multiplayer.leaveGame()
                multiplayer.startLink()
            }
        }
    }

    /** Joins the nearby table [id]. */
    fun join(id: SessionId) {
        if (joining.value != null) return
        val info = multiplayer.discovered.value.firstOrNull { it.id == id } ?: return
        joining.value = id
        joinError.value = null
        viewModelScope.launch {
            val result = runLink { multiplayer.join(info) }
            joining.value = null
            when (result) {
                is JoinResult.Joined -> {
                    val game = multiplayer.game.value ?: return@launch
                    _screen.value = Screen.Lobby
                    watch(game)
                }
                is JoinResult.Failed -> joinError.value = LobbyPresenter.joinFailureText(result.reason)
                null -> Unit
            }
        }
    }

    /** Host: deals the game to the lobby. */
    fun startGame() {
        val game = multiplayer.game.value ?: return
        if (starting.value) return
        starting.value = true
        viewModelScope.launch {
            game.start(_settings.value.variants)?.let { _message.value = it.message }
            starting.value = false
        }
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

    /** Deals a new game with the same players (practice, or multiplayer host). */
    fun playAgain() {
        when (val c = controller.value) {
            is PracticeController -> c.playAgain()
            is NetGame -> viewModelScope.launch {
                if (!c.playAgain()) _message.value = "At least two players are needed for a new game."
            }
            else -> Unit
        }
        selection.value = TableSelection()
    }

    /** True when the winner dialog may offer "Play again". */
    val canPlayAgain: Boolean get() = when (val c = controller.value) {
        is PracticeController -> true
        is NetGame -> c.isHost
        else -> false
    }

    /** Clears the snackbar message. */
    fun messageShown() {
        _message.value = null
    }

    private fun watch(game: NetGame) {
        phaseJob?.cancel()
        phaseJob = viewModelScope.launch {
            game.phase.collect { phase ->
                if (phase !is NetPhase.Lobby && controller.value !== game) {
                    controller.value = game
                    selection.value = TableSelection()
                    if (_screen.value == Screen.Lobby) _screen.value = Screen.Table
                }
                if (phase is NetPhase.Playing && phase.log.length == 0) selection.value = TableSelection()
            }
        }
    }

    /** Runs a link operation; a missing permission or audio failure goes back to Home with an explanation. */
    private suspend fun <T> runLink(block: suspend () -> T): T? = try {
        block()
    } catch (e: SecurityException) {
        _permissionDenied.value = true
        _screen.value = Screen.Home
        null
    } catch (e: IllegalStateException) {
        _message.value = e.message ?: "The sound link is not available."
        _screen.value = Screen.Home
        null
    }

    private fun report(error: RuleError?) {
        if (error == null) selection.value = TableSelection() else _message.value = TablePresenter.errorText(error)
    }

    private fun closeGame() {
        phaseJob?.cancel()
        phaseJob = null
        val c = controller.value
        if (c !is NetGame) c?.close()
        controller.value = null
        selection.value = TableSelection()
        starting.value = false
    }

    override fun onCleared() {
        closeGame()
        // viewModelScope is cancelled here; leave and release the microphone on the link's own scope.
        multiplayer.releaseIn(CoroutineScope(SupervisorJob() + Dispatchers.Default))
    }

    private companion object {
        /** SonoLink app tag of Check Games. */
        const val APP_TAG = 0x20
    }
}
