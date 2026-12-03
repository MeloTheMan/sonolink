package dev.sonolink.check

/** Constants shared by the Check engine and the Check Games app. */
object CheckEngine {
    /** SonoLink app tag that keeps Check Games sessions apart from other apps. */
    const val APP_TAG: Int = 0x20

    /** Number of cards in a Check deck: 52 plus two Jokers. */
    const val DECK_SIZE: Int = 54
}
