package dev.sonolink.check.bots

import dev.sonolink.check.cards.Suit
import dev.sonolink.check.rules.Move
import dev.sonolink.check.rules.c
import dev.sonolink.check.rules.cards
import dev.sonolink.check.rules.table
import kotlin.test.Test
import kotlin.test.assertEquals

class BotStrategyTest {
    private val bot = Bot(1, forgetCheckPercent = 0)

    private fun Move.cardsPlayed() = (this as? Move.Play)?.cards ?: emptyList()

    @Test
    fun stacksSevensWhenTheNextPlayerIsCloseToWinning() {
        val s = table(listOf("7H 7S 2C 9D 9S", "3C 4C"), top = "9H", penalty = 2)
        assertEquals(setOf(c("7H"), c("7S")), bot.choose(s).cardsPlayed().toSet())
    }

    @Test
    fun blocksWithATwoWhenItHasOneStackerAndTheNextPlayerIsFarFromWinning() {
        val s = table(listOf("7H 2C 9D 9S", "3C 4C 5C 6C KD"), top = "9H", penalty = 2)
        assertEquals(cards("2C"), bot.choose(s).cardsPlayed())
    }

    @Test
    fun blocksWithAJackAndCommandsItsBestSuit() {
        val s = table(listOf("JC 9D 8D 3S", "3C 4C 5C 6C KD"), top = "9H", penalty = 4)
        val move = bot.choose(s) as Move.Play
        assertEquals(cards("JC"), move.cards)
        assertEquals(Suit.DIAMONDS, move.command)
    }

    @Test
    fun drawsThePenaltyWhenNothingAnswersIt() {
        val s = table(listOf("AH 9D 9S", "3C 4C"), top = "9H", penalty = 2)
        assertEquals(Move.Draw, bot.choose(s))
    }

    @Test
    fun attacksAPlayerWithOneCard() {
        val s = table(listOf("5H 7H KH QS", "3C"), top = "9H")
        assertEquals(cards("7H"), bot.choose(s).cardsPlayed())
    }

    @Test
    fun shedsDoublesOfPlainCardsAndKeepsJokersAndJacks() {
        val s = table(listOf("X1 JH 5H 5S 5C KD", "3C 4C 6C"), top = "9H")
        val played = bot.choose(s).cardsPlayed()
        assertEquals(3, played.size)
        assertEquals(c("5H"), played.first())
    }

    @Test
    fun playsTheJokerWhenItIsTheOnlyOption() {
        val s = table(listOf("X1 3C 4D", "3S 4S 6S"), top = "9H")
        assertEquals(cards("X1"), bot.choose(s).cardsPlayed())
    }

    @Test
    fun takesTheWinningPlay() {
        val s = table(listOf("5S 5H", "3C 4C"), top = "5D")
        assertEquals(2, bot.choose(s).cardsPlayed().size)
    }

    @Test
    fun announcesCheckWhenLeftWithOneCard() {
        val s = table(listOf("5H KD", "3C 4C"), top = "9H")
        val move = bot.choose(s) as Move.Play
        assertEquals(true, move.check)
        val forgetful = Bot(1, forgetCheckPercent = 100).choose(s) as Move.Play
        assertEquals(false, forgetful.check)
    }

    @Test
    fun drawsWhenNothingIsLegal() {
        val s = table(listOf("3C 4D", "3S 4S"), top = "9H")
        assertEquals(Move.Draw, bot.choose(s))
    }
}
