package dev.sonolink.checkgames.multiplayer

import dev.sonolink.checkgames.settings.Settings
import dev.sonolink.core.api.JoinFailure
import dev.sonolink.core.api.Member
import dev.sonolink.core.api.SessionInfo
import dev.sonolink.core.util.Address
import dev.sonolink.core.util.SessionId
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LobbyPresenterTest {
    private val ana = Member(Address(0x10), "Ana")
    private val bruno = Member(Address(0x20), "Bruno")
    private val chloe = Member(Address(0x30), "Chloe")
    private val dele = Member(Address(0x40), "Dele")

    private fun info(id: Int, members: Int, capacity: Int = 3, open: Boolean = true) = SessionInfo(
        id = SessionId(id), name = "T$id", appTag = 0x20, members = members, capacity = capacity, ageSec = 5,
        open = open, protected = false, keyTag = null, advertiser = Address(1),
    )

    @Test
    fun startEnabledOnlyWithTwoToThreePlayers() {
        assertFalse(LobbyPresenter.startEnabled(1, starting = false))
        assertTrue(LobbyPresenter.startEnabled(2, starting = false))
        assertTrue(LobbyPresenter.startEnabled(3, starting = false))
        assertFalse(LobbyPresenter.startEnabled(4, starting = false), "tables are capped at 3")
        assertFalse(LobbyPresenter.startEnabled(2, starting = true), "no double start")
    }

    @Test
    fun hostLobbyShowsPlayersAndStartState() {
        val alone = LobbyPresenter.lobby(isHost = true, listOf(ana), ana.address, starting = false)
        assertFalse(alone.startEnabled)
        assertEquals(listOf("Ana (you, host)"), alone.players)
        assertEquals("1 / 3 players", alone.countText)
        assertTrue(alone.status.startsWith("Waiting for players"))

        val two = LobbyPresenter.lobby(isHost = true, listOf(ana, bruno), ana.address, starting = false)
        assertTrue(two.startEnabled)
        assertEquals(listOf("Ana (you, host)", "Bruno"), two.players)

        val full = LobbyPresenter.lobby(isHost = true, listOf(ana, bruno, chloe), ana.address, starting = false)
        assertTrue(full.startEnabled)
        assertTrue(full.status.contains("full"))

        val dealing = LobbyPresenter.lobby(isHost = true, listOf(ana, bruno), ana.address, starting = true)
        assertFalse(dealing.startEnabled)

        val tooMany = LobbyPresenter.lobby(true, listOf(ana, bruno, chloe, dele), ana.address, starting = false)
        assertFalse(tooMany.startEnabled)
    }

    @Test
    fun guestLobbyNeverStarts() {
        val guest = LobbyPresenter.lobby(isHost = false, listOf(ana, bruno), bruno.address, starting = false)
        assertFalse(guest.startEnabled)
        assertEquals("Ana's table", guest.title)
        assertEquals(listOf("Ana (host)", "Bruno (you)"), guest.players)
        assertTrue(guest.status.contains("Waiting for the host"))
    }

    @Test
    fun joinFailureMessages() {
        assertTrue(LobbyPresenter.joinFailureText(JoinFailure.TIMEOUT).contains("No answer"))
        assertEquals("This table is full.", LobbyPresenter.joinFailureText(JoinFailure.FULL))
        assertEquals("This game has already started.", LobbyPresenter.joinFailureText(JoinFailure.CLOSED))
        assertTrue(LobbyPresenter.joinFailureText(JoinFailure.WRONG_PASSPHRASE).isNotBlank())
        val texts = JoinFailure.entries.map { LobbyPresenter.joinFailureText(it) }
        assertEquals(texts.size, texts.toSet().size, "every reason has its own text")
    }

    @Test
    fun gameListSortsJoinableFirstAndExplainsTheRest() {
        val items = LobbyPresenter.games(listOf(info(1, 3), info(2, 1), info(3, 2, open = false)))
        assertEquals(listOf(2, 1, 3), items.map { it.id.value })
        assertEquals(listOf(true, false, false), items.map { it.joinable })
        assertEquals("1 / 3 players", items[0].playersText)
        assertEquals("3 / 3 players, full", items[1].playersText)
        assertEquals("2 players, game started", items[2].playersText)
        assertEquals("T2's table", items[0].title)
    }

    @Test
    fun volumeHintBelowHalf() {
        assertNotNull(LobbyPresenter.volumeHint(0.2f))
        assertNull(LobbyPresenter.volumeHint(0.5f))
        assertNull(LobbyPresenter.volumeHint(1f))
    }

    @Test
    fun settingsNames() {
        assertEquals("Ana", Settings.cleanName("  Ana "))
        assertNull(Settings.cleanName("   "))
        assertEquals(16, Settings.cleanName("x".repeat(40))?.length)
        val name = Settings.defaultName(Random(3))
        assertTrue(name.matches(Regex("Player\\d{3}")), name)
    }
}
