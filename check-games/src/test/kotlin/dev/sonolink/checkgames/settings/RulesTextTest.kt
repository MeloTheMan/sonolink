package dev.sonolink.checkgames.settings

import dev.sonolink.check.cards.Card
import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.Variants
import dev.sonolink.checkgames.multiplayer.LobbyPresenter
import dev.sonolink.checkgames.practice.PracticeController
import dev.sonolink.checkgames.ui.TablePresenter
import dev.sonolink.core.api.Member
import dev.sonolink.core.util.Address
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RulesTextTest {
    @Test
    fun howToPlayCoversEverySpecialCardAndTheFairnessNote() {
        val titles = RulesText.sections.map { it.title }
        for (word in listOf("7", "Joker", "Ace", "Jack", "CHECK", "Doubling", "Fair play")) {
            assertTrue(titles.any { it.contains(word) }, "no section about $word in $titles")
        }
        val all = RulesText.sections.joinToString(" ") { it.body }
        assertTrue(all.contains("a 2 (the penalty is cancelled)"), "2 blocks is explained")
        assertTrue(all.contains(RulesText.FAIRNESS_NOTE))
        assertTrue(RulesText.sections.all { it.body.isNotBlank() })
    }

    @Test
    fun everySwitchReadsAndWritesItsOwnFlag() {
        val base = Variants()
        for (switch in VariantSwitch.entries) {
            val flipped = switch.set(base, !switch.get(base))
            assertEquals(!switch.get(base), switch.get(flipped), "$switch")
            val others = VariantSwitch.entries.filter { it != switch }
            assertTrue(others.all { it.get(flipped) == it.get(base) }, "$switch changed another flag")
            assertEquals(base.handSize, flipped.handSize)
        }
    }

    @Test
    fun summaryListsHandSizeAndActiveRules() {
        assertEquals("5 cards each. Doubling, Stacking, 2 blocks, Jack blocks.", RulesText.summary(Variants()))
        val bare = Variants(false, false, false, false, false, handSize = 3)
        assertEquals("3 cards each. No special rule switched on.", RulesText.summary(bare))
        assertTrue(RulesText.summary(Variants(jackOnAnything = true)).contains("Jack on anything"))
    }

    @Test
    fun lobbyShowsHostRulesAndTellsGuestsTheyComeWithTheDeal() {
        val ana = Member(Address(0x10), "Ana")
        val bruno = Member(Address(0x20), "Bruno")
        val v = Variants(doubling = false, handSize = 7)
        val host = LobbyPresenter.lobby(true, listOf(ana, bruno), ana.address, starting = false, hostVariants = v)
        assertEquals("House rules: 7 cards each. Stacking, 2 blocks, Jack blocks.", host.rulesText)
        val guest = LobbyPresenter.lobby(false, listOf(ana, bruno), bruno.address, starting = false)
        assertTrue(guest.rulesText.contains("set by the host"), guest.rulesText)
    }

    @Test
    fun practiceDealsWithTheChosenHouseRules() = runTest {
        val v = Variants(doubling = false, handSize = 3)
        val pc = PracticeController("Ann", 2, 5L, backgroundScope, variants = v)
        val state = pc.snapshot.value.state
        assertEquals(v, state.variants)
        assertTrue(state.players.all { it.hand.size == 3 }, "hands: ${state.players.map { it.hand.size }}")
        val total = state.players.sumOf { it.hand.size } + state.drawPile.size + state.discard.size
        assertEquals(Card.DECK_SIZE, total)
        pc.close()
    }

    @Test
    fun spokenCardNames() {
        assertEquals("7 of hearts", TablePresenter.spokenName(Card.of(7, Suit.HEARTS)))
        assertEquals("Jack of spades", TablePresenter.spokenName(Card.of(Card.JACK, Suit.SPADES)))
        assertEquals("Ace of diamonds", TablePresenter.spokenName(Card.of(Card.ACE, Suit.DIAMONDS)))
        assertEquals("King of clubs", TablePresenter.spokenName(Card.of(Card.KING, Suit.CLUBS)))
        assertEquals("Joker", TablePresenter.spokenName(Card.JOKER_1))
        val names = Card.fullDeck().filter { !it.isJoker }.map { TablePresenter.spokenName(it) }
        assertEquals(52, names.toSet().size)
        assertFalse(names.any { it.contains("null") })
    }
}
