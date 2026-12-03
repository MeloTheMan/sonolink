package dev.sonolink.checkgames.multiplayer

import dev.sonolink.check.net.NetGame
import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoEvent
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Owns the SonoLink instance of the app and the multiplayer game in progress. Pure Kotlin: the Android factory
 * is passed in as [createLink], so this class also runs on a simulated room.
 *
 * The link is created on first use (after the microphone permission was granted) and stopped when the player
 * leaves multiplayer, so the microphone is only open while hosting, browsing or playing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MultiplayerManager(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val random: Random,
    private val createLink: () -> SonoLink,
    private val disposeLink: suspend (SonoLink) -> Unit = { it.stop() },
) {
    private val linkFlow = MutableStateFlow<SonoLink?>(null)
    private val gameFlow = MutableStateFlow<NetGame?>(null)
    private var eventsJob: Job? = null

    /** The running game, or null. */
    val game: StateFlow<NetGame?> = gameFlow.asStateFlow()

    /** Nearby Check Games tables (empty while the link is stopped). */
    val discovered: StateFlow<List<SessionInfo>> = linkFlow
        .flatMapLatest { it?.discoveredSessions ?: flowOf(emptyList()) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Session events of interest to the UI (members leaving, link errors). */
    val lastEvent = MutableStateFlow<SonoEvent?>(null)

    /** Creates the link if needed and starts it. Throws [SecurityException] without the microphone permission. */
    suspend fun startLink(): SonoLink {
        val link = linkFlow.value ?: createLink().also { created ->
            linkFlow.value = created
            eventsJob = scope.launch {
                created.events.collect { ev ->
                    lastEvent.value = ev
                    if (ev is SonoEvent.SessionLost) gameFlow.value?.sessionLost()
                }
            }
        }
        link.start()
        return link
    }

    /** Creates a table named after [playerName] and returns its game (in the lobby phase). */
    suspend fun host(playerName: String): NetGame {
        leaveGame()
        val link = startLink()
        val session = link.createSession(
            SessionOptions(name = playerName, capacity = LobbyPresenter.MAX_TABLE_PLAYERS),
        )
        return NetGame(session, scope, clock, Random(random.nextLong())).also { gameFlow.value = it }
    }

    /** Joins [info]; on success the game (in the lobby phase) is in [game]. */
    suspend fun join(info: SessionInfo): JoinResult {
        leaveGame()
        val result = startLink().joinSession(info)
        if (result is JoinResult.Joined) {
            gameFlow.value = NetGame(result.session, scope, clock, Random(random.nextLong()))
        }
        return result
    }

    /** Leaves the current game (announcing it) but keeps the link listening. */
    suspend fun leaveGame() {
        val game = gameFlow.value ?: return
        gameFlow.value = null
        game.close()
        linkFlow.value?.currentSession?.value?.leave()
    }

    /** Leaves any game and releases the microphone. */
    suspend fun stop() {
        leaveGame()
        linkFlow.value?.stop()
    }

    /**
     * Leaves and releases the microphone from [releaseScope], for when the owner's scope is being cancelled
     * (`ViewModel.onCleared`).
     */
    fun releaseIn(releaseScope: CoroutineScope) {
        val game = gameFlow.value
        val link = linkFlow.value
        gameFlow.value = null
        game?.close()
        eventsJob?.cancel()
        linkFlow.value = null
        if (link != null) releaseScope.launch { disposeLink(link) }
    }

    /** Stops and forgets the link, so that the next use builds one with new settings (name, profile). */
    suspend fun reset() {
        leaveGame()
        eventsJob?.cancel()
        eventsJob = null
        val link = linkFlow.value ?: return
        linkFlow.value = null
        lastEvent.value = null
        disposeLink(link)
    }
}
