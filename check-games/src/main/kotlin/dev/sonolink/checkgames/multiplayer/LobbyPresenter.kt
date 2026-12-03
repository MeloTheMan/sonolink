package dev.sonolink.checkgames.multiplayer

import dev.sonolink.check.rules.CheckRules
import dev.sonolink.check.rules.Variants
import dev.sonolink.checkgames.settings.RulesText
import dev.sonolink.core.api.JoinFailure
import dev.sonolink.core.api.Member
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId

/** The lobby (host or guest) as drawn on screen. */
data class LobbyView(
    val isHost: Boolean,
    val title: String,
    val players: List<String>,
    val countText: String,
    val startEnabled: Boolean,
    val status: String,
    val rulesText: String,
)

/** One nearby game in the join list. */
data class GameItemView(
    val id: SessionId,
    val title: String,
    val playersText: String,
    val joinable: Boolean,
)

/** Pure text and enablement rules of the multiplayer screens. */
object LobbyPresenter {
    /**
     * Most phones at one table. `NetGame` supports 4, but a move then takes about 10 s (ROADMAP checkpoint after
     * phase 4), so the app caps tables at 3.
     */
    const val MAX_TABLE_PLAYERS: Int = 3

    /** Fewest phones to start. */
    const val MIN_TABLE_PLAYERS: Int = CheckRules.MIN_PLAYERS

    /** Below this media volume ratio the lobby suggests turning the volume up. */
    const val LOW_VOLUME_RATIO: Float = 0.5f

    /** True when the host may start: 2..[MAX_TABLE_PLAYERS] players and no start already in progress. */
    fun startEnabled(playerCount: Int, starting: Boolean): Boolean =
        !starting && playerCount in MIN_TABLE_PLAYERS..MAX_TABLE_PLAYERS

    /**
     * The lobby for [members] (join order, the host first), seen by [self]. [hostVariants] are the house rules
     * the host will deal with; guests pass null, since the rules only reach them with `START`.
     */
    fun lobby(
        isHost: Boolean,
        members: List<Member>,
        self: Address,
        starting: Boolean,
        hostVariants: Variants? = null,
    ): LobbyView {
        val names = members.mapIndexed { i, m ->
            val tags = listOfNotNull("you".takeIf { m.address == self }, "host".takeIf { i == 0 })
            if (tags.isEmpty()) m.name else "${m.name} (${tags.joinToString(", ")})"
        }
        val count = members.size
        val canStart = startEnabled(count, starting)
        val status = when {
            starting -> "Dealing by sound\u2026"
            !isHost -> "Waiting for the host to start the game\u2026"
            count < MIN_TABLE_PLAYERS -> "Waiting for players. Ask them to open Join a game nearby."
            count < MAX_TABLE_PLAYERS -> "Ready. Start now or wait for one more player."
            else -> "The table is full. Start the game."
        }
        val hostName = members.firstOrNull()?.name ?: "Host"
        return LobbyView(
            isHost = isHost,
            title = if (isHost) "Your table" else "$hostName's table",
            players = names,
            countText = "$count / $MAX_TABLE_PLAYERS players",
            startEnabled = isHost && canStart,
            status = status,
            rulesText = RulesText.lobbyLine(hostVariants),
        )
    }

    /** Nearby games, joinable ones first. */
    fun games(sessions: List<SessionInfo>): List<GameItemView> = sessions
        .map { s ->
            val joinable = s.open && s.members < s.capacity
            GameItemView(
                id = s.id,
                title = "${s.name}'s table",
                playersText = when {
                    !s.open -> "${s.members} players, game started"
                    s.members >= s.capacity -> "${s.members} / ${s.capacity} players, full"
                    else -> "${s.members} / ${s.capacity} players"
                },
                joinable = joinable,
            )
        }
        .sortedBy { !it.joinable }

    /** Why a join failed, in words. */
    fun joinFailureText(reason: JoinFailure): String = when (reason) {
        JoinFailure.TIMEOUT -> "No answer from the table. Move the phones closer and turn the volume up, then retry."
        JoinFailure.FULL -> "This table is full."
        JoinFailure.CLOSED -> "This game has already started."
        JoinFailure.WRONG_PASSPHRASE -> "This table is protected by a group code."
    }

    /** A hint when the media volume is low, or null. */
    fun volumeHint(ratio: Float): String? =
        if (ratio < LOW_VOLUME_RATIO) "Media volume is low: turn it up so the other phones hear this one." else null

    /** Explanation shown when the microphone permission is denied. */
    const val PERMISSION_TEXT: String =
        "Multiplayer sends every move by sound, so it needs the microphone. Practice works without it."
}
