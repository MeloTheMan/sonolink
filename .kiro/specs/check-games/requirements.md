# Requirements: Check Games

## Introduction

Check Games is an Android app for the Cameroonian *Check* shedding card game. A player can practise alone against
bots, or play with 2 to 4 phones on a table, every move travelling by sound through the SonoLink SDK. The rules,
bots and the replicated multiplayer game live in the pure-Kotlin module `check-engine`; the app module
`check-games` holds the Compose UI and Android glue.

Rules of Check vary between groups. The rules below are the defaults of this app; the host can switch off the
listed variants.

## Glossary

- **Deck**: 54 cards, four suits (spades, hearts, diamonds, clubs) of 13 ranks (Ace to King) plus 2 Jokers.
  Card codes: `suit · 13 + (rank − 1)` for 0..51, 52 and 53 for the Jokers.
- **Discard pile / top card**: the face-up pile; the last card placed is the top card.
- **Active suit**: the suit to follow: the top card's suit, or the suit commanded by a Jack.
- **Special cards**: 7 (next player draws 2), Joker (next player draws 4), Ace (next player skips a turn),
  Jack (commands a suit), 2 (blocks a pending penalty).
- **Pending penalty**: the number of cards the next player must draw after 7s and Jokers, unless they stack or block.
- **Doubling**: playing 2 to 4 cards of the same rank (or both Jokers) in one move; their effects add up.
- **CHECK**: the announcement a player must make when a move leaves them with exactly one card.
- **Move log**: the ordered list of moves since the start; with the seed, variants and player order it determines
  the whole game state on every device.
- **Host**: the player who created the game (seat 0); if the host leaves, the remaining player with the lowest seat.

## Requirements

### Requirement 1: Cards and deterministic dealing

**User story:** As a player, I want every phone to compute the same shuffled deck, so that a game can be replicated
by exchanging moves only.

1. THE engine SHALL represent the 54 cards with the codes of the glossary and render them as rank plus suit symbol.
2. THE engine SHALL shuffle with a SplitMix64 generator seeded by a 64-bit game seed (Fisher–Yates), so that the
   same seed gives the same order on every device.
3. WHEN a game starts THE engine SHALL deal 5 cards to each player (variant `handSize`, 3 to 7), one at a time in
   player order, then flip the starter card; WHILE the starter is a special card THE engine SHALL put it at the
   bottom of the draw pile and flip the next card.
4. THE first player SHALL be the first player of the player order.

### Requirement 2: Basic play

**User story:** As a player, I want to play a matching card or draw, so that the game moves on.

1. WHEN no penalty is pending THE player SHALL be allowed to play a card of the active suit, a card of the same rank
   as the top card, or a Joker.
2. WHEN the top card is a Joker and no penalty is pending THE player SHALL be allowed to play any card.
3. A Jack SHALL follow the same matching rule as other cards; WHERE the variant `jackOnAnything` is enabled THE Jack
   SHALL be playable on any card.
4. WHEN no penalty is pending THE player SHALL be allowed to draw one card instead of playing, even if they could
   play; drawing ends the turn.
5. WHEN the draw pile is empty and a card must be drawn THE engine SHALL shuffle the discard pile except the top
   card into a new draw pile, deterministically from the seed and the reshuffle count; IF no card is available at
   all THEN the draw SHALL be skipped.
6. WHEN a player plays their last card THE player SHALL win at once and the game SHALL end, whatever the card.
7. THE engine SHALL reject any move that is not legal in the current state and leave the state unchanged.

### Requirement 3: Special cards

**User story:** As a player, I want the special cards to work as in the Cameroonian game, so that it plays like the
real thing.

1. WHEN a 7 is played THE pending penalty SHALL increase by 2; WHEN a Joker is played it SHALL increase by 4.
2. WHEN an Ace is played THE next player SHALL be skipped.
3. WHEN a Jack is played THE player SHALL command a suit, which becomes the active suit; only that suit, a Jack or
   a Joker SHALL then be playable.
4. WHILE a penalty is pending THE player whose turn it is SHALL either stack (play a 7 or a Joker of any suit), block
   (play a 2 of any suit, or a Jack of any suit which then commands), or draw the whole penalty, which ends their
   turn and clears the penalty.
5. WHERE the variant `stacking` is disabled THE player facing a penalty SHALL NOT be allowed to stack.
6. WHERE the variant `twoBlocks` is disabled THE 2 SHALL NOT block; WHERE the variant `jackBlocks` is disabled THE
   Jack SHALL NOT block.
7. WHEN a 2 blocks a penalty THE penalty SHALL be cleared and the 2 SHALL become the top card with its suit active.

### Requirement 4: Doubling

**User story:** As a player, I want to put down several cards of the same rank at once, so that I can empty my
hand faster.

1. WHERE the variant `doubling` is enabled THE player SHALL be allowed to play 2 to 4 cards of the same rank, or two
   Jokers, in one move, provided the first card is legal on its own.
2. THE cards SHALL be placed in the order chosen by the player; the last one SHALL become the top card.
3. THE effects SHALL add up: k sevens add 2k, k Jokers add 4k, k Aces skip k players (wrapping around the table),
   k Jacks give one command, k twos give one block.

### Requirement 5: The CHECK call

**User story:** As a player, I want to announce CHECK when I have one card left, as in the real game, and be
penalised if I forget.

1. WHEN a move leaves the player with exactly one card THE move SHALL carry the CHECK announcement.
2. IF such a move does not carry the announcement THEN THE player SHALL draw 2 penalty cards at the end of the move.
3. WHEN a move carries the announcement without leaving one card THE announcement SHALL have no effect.

### Requirement 6: Bots and practice mode

**User story:** As a lone player, I want to play against bots, so that I can learn and enjoy the game without
other phones.

1. THE practice mode SHALL seat the human and 1 to 5 bots, with a random seed, and SHALL NOT use the microphone.
2. THE bots SHALL only play legal moves, using a simple strategy (stack or block when attacked, attack a player
   close to winning, keep Jokers and Jacks for later, play doubles to shed cards) and SHALL announce CHECK, except
   for a seeded 10 % chance of forgetting.
3. THE bots SHALL wait about 0.8 s before each move so the human can follow.
4. WHEN 200 seeded games are played by bots at each table size from 2 to 6 THE engine SHALL end every game within
   2,000 moves and SHALL keep exactly 54 cards in play at every step.

### Requirement 7: Multiplayer over sound

**User story:** As a group of friends, I want to play one game across our phones by sound, so that each phone shows
the same table.

1. THE host SHALL create a game (a SonoLink session with app tag `0x20`, capacity 3 in the app; the engine
   supports 4, see design §7.3); other phones SHALL see it in a list of nearby games and join it.
2. WHEN the host starts the game with 2 to 4 players THE host SHALL close the session to new members and broadcast
   a `START` message with the seed, the variants and the player order.
3. WHEN it is a player's turn THE player's phone SHALL broadcast a `PLAY` message with the move, the new log length
   and a 16-bit log hash; every phone SHALL apply it with the same rules engine.
4. IF a phone receives a message whose log length is ahead of its own THEN it SHALL request the missing moves from
   the sender and apply them in order.
5. WHILE the game has not progressed for 20 s THE host SHALL broadcast an unacknowledged `STATUS` (log length and
   hash), at most every 20 s, so that a phone that missed the last move asks for it.
6. IF the player whose turn it is has left the session (timeout or leave) THEN THE host SHALL broadcast an `OUT`
   message that removes that player, puts their cards at the bottom of the draw pile and passes the turn.
7. WHEN the host leaves THE remaining player with the lowest seat SHALL take over the host duties.
8. WHEN every message is delivered THE game state SHALL be identical on all phones after each move.
9. WHEN complete games of 2, 3 and 4 players are run over the frame-level simulated medium with 5 % loss THE final
   state SHALL be identical on all phones.

### Requirement 8: User interface

**User story:** As a player, I want a clear table, so that I always know whose turn it is and what I can play.

1. THE home screen SHALL offer Practice, Host a game, Join a game, How to play and Settings (name, sound profile,
   variants for hosting).
2. THE table SHALL show the opponents with their card counts and CHECK status, the top card, the active suit, the
   pending penalty, the draw pile size, whose turn it is, and the player's hand.
3. THE player SHALL select one or more cards in order (numbered badges), and the play button SHALL show the number
   of cards and be enabled only when the selection is a legal move.
4. WHEN a Jack is played THE app SHALL ask for the commanded suit; WHEN the move leaves one card THE app SHALL show a
   CHECK toggle that the player must switch on themselves.
5. WHILE a move is being sent or awaited THE table SHALL show the link status (sending, waiting for a named player,
   resynchronising).
6. WHEN the game ends THE app SHALL show the winner and offer to play again (practice) or return home.
7. IF the microphone permission is denied THEN multiplayer SHALL be unavailable with an explanation, while practice
   remains available.

### Requirement 9: Build

1. THE app SHALL build as a release APK (`check-games-release.apk`) signed with the debug key, with R8 enabled.
2. THE app manifest SHALL request `RECORD_AUDIO` and SHALL NOT request `INTERNET`.
