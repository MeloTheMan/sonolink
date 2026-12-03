package dev.sonolink.check

import dev.sonolink.check.rules.GameState
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.RuleError
import kotlinx.coroutines.flow.StateFlow

/** State of the link to the other phones, shown on the table. Practice games are always [Idle]. */
sealed interface LinkStatus {
    /** Nothing in flight. */
    data object Idle : LinkStatus

    /** The local move is being sent; [progress] in 0..1. */
    data class Sending(val progress: Float) : LinkStatus

    /** Waiting for the move of the named player. */
    data class WaitingFor(val name: String) : LinkStatus

    /** Missing moves are being fetched from another phone. */
    data object Resyncing : LinkStatus

    /** The session was lost. */
    data object Lost : LinkStatus
}

/** What a table shows at one moment: the game, the local seat, the seat names and the link. */
data class GameSnapshot(
    val state: GameState,
    val mySeat: Int,
    val names: List<String>,
    val link: LinkStatus = LinkStatus.Idle,
)

/**
 * A running game seen from one phone, implemented by the practice controller (human plus bots) and by the
 * multiplayer game over sound. The UI only talks to this interface.
 */
interface GameController {
    /** Current table; replaced after every applied move. */
    val snapshot: StateFlow<GameSnapshot>

    /** Plays [move] for the local seat; returns why it was refused, or null when it was accepted. */
    fun play(move: Move.Play): RuleError?

    /** Draws for the local seat; returns why it was refused, or null when it was accepted. */
    fun draw(): RuleError?

    /** Stops timers and background work. The controller is unusable afterwards. */
    fun close()
}
