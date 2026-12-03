# Design: Check Games

## 1. Overview

```
check-games (Android app, Compose)
  MainActivity ─ AppViewModel ─ Screen state (Home, PracticeSetup, HostLobby, JoinList, Table, Rules, Settings)
        │                       │
        │          ┌────────────┴─────────────┐
        │   PracticeController           NetGame (multiplayer)          both implement GameController
        │   (human + bots, no audio)     (SonoLink Session, app tag 0x20)
        │          └────────────┬─────────────┘
        ▼                       ▼
  TablePresenter ──► TableView (pure data for the table composable)
                                │
check-engine (pure Kotlin)      ▼
  cards ─ rules (CheckRules, GameState, Variants) ─ log (MoveCodec, GameLog, LogHash) ─ bots ─ net (messages, NetGame)
```

`check-engine` has no Android dependency. `NetGame` depends only on the `Session` interface of `sonolink-core`, so
complete multiplayer games run in JVM tests on `SimulatedRoom`.

## 2. Cards (`cards`)

```kotlin
enum class Suit { SPADES, HEARTS, DIAMONDS, CLUBS }          // symbols ♠ ♥ ♦ ♣
@JvmInline value class Card(val code: Int)                  // 0..53
    // suit = code / 13, rank = code % 13 + 1 (1 = Ace, 11 = Jack, 12 = Queen, 13 = King); 52, 53 = Jokers
class SplitMix64(seed: Long) { fun nextLong(): Long; fun nextInt(bound: Int): Int }  // bound via rejection sampling
fun shuffledDeck(seed: Long): List<Card>                    // Fisher–Yates from the last index down
```

## 3. Rules (`rules`)

### 3.1 State

```kotlin
data class Variants(
    val doubling: Boolean = true, val stacking: Boolean = true,
    val twoBlocks: Boolean = true, val jackBlocks: Boolean = true,
    val jackOnAnything: Boolean = false, val handSize: Int = 5,
)  // encoded as 1 bitmask byte + handSize byte

data class GameState(
    val players: List<PlayerState>,        // seat order; PlayerState(id: Int, hand: List<Card>, out: Boolean)
    val drawPile: List<Card>,              // index 0 = top
    val discard: List<Card>,               // last = top card
    val activeSuit: Suit?,                 // null = anything goes (Joker on top, no penalty)
    val pendingPenalty: Int,
    val current: Int,                      // seat index of the player to move
    val reshuffles: Int,
    val winner: Int?,                      // seat index
    val lastMove: AppliedMove?,            // for UI messages ("Bob played two 7s, Alice draws 4")
)
```

### 3.2 Moves

```kotlin
sealed interface Move {
    data class Play(val cards: List<Card>, val command: Suit? = null, val check: Boolean = false) : Move
    data object Draw : Move                       // 1 card, or the whole pending penalty
}
sealed interface LogEntry { data class ByPlayer(val move: Move) ; data class Out(val seat: Int) }

object CheckRules {
    fun newGame(seed: Long, playerCount: Int, variants: Variants): GameState
    fun legalPlays(state: GameState): List<Move.Play>  // all legal single cards and doublings (orders collapsed to "last card" choice)
    fun validate(state: GameState, move: Move): RuleError?
    fun apply(state: GameState, move: Move): GameState     // throws IllegalArgumentException on an illegal move
    fun applyOut(state: GameState, seat: Int): GameState
}
```

### 3.3 Rule details (authoritative for the implementation)

- **Setup**: deck = `shuffledDeck(seed)`. Deal `handSize` cards one at a time, seat 0 first. Flip the next card as
  starter; while it is special (Ace, 2, 7, Jack, Joker), move it to the bottom of the draw pile and flip again.
  `activeSuit` = starter suit, `current = 0`.
- **Matching (no penalty)**: legal first card = Joker, or same suit as `activeSuit`, or same rank as the top card
  (rank match does not apply while a Jack command is active, except Jack on Jack), or any card when
  `activeSuit == null`. Jack: same rule unless `jackOnAnything`.
- **Facing a penalty** (`pendingPenalty > 0`): legal first cards are 7 or Joker (if `stacking`), 2 (if `twoBlocks`),
  Jack (if `jackBlocks`), all regardless of suit; or `Draw`. Aces and plain cards are illegal.
- **Doubling** (if `doubling`): up to 4 cards in total, all of the first card's rank (two Jokers allowed); without
  `doubling` only one card.
- **Effects**, applied after placing the cards in the given order (top card = last):
  - Sevens: `pendingPenalty += 2k`. Jokers: `pendingPenalty += 4k`; `activeSuit = null`.
  - 2 facing a penalty: `pendingPenalty = 0`. Jack facing a penalty: `pendingPenalty = 0`, then command.
  - Jack: `command` is required; `activeSuit = command`.
  - Otherwise `activeSuit` = suit of the top card (for a 7 played on a Joker penalty, the 7's suit).
  - Ace: next seat = current + 1 + k (skipping out players, wrapping). Others: next = current + 1.
- **Draw**: `pendingPenalty > 0` → draw `pendingPenalty` cards (as many as available), penalty cleared;
  otherwise draw 1. The turn passes. The top card and `activeSuit` are unchanged; after a penalty from a Joker,
  `activeSuit` stays null, so the next player may play anything.
- **Reshuffle**: when a card must be drawn and the pile is empty, the discard pile minus its top card is shuffled
  with `SplitMix64(seed xor (reshuffles + 1) * 0x9E3779B97F4A7C15)` and becomes the draw pile.
- **CHECK**: if after the play the hand has exactly 1 card and `check == false`, the player draws 2 cards.
- **Win**: hand empty after a play → `winner = current`, no effect applied. One player left after `Out` → winner.
- **Out**: the seat is marked out, its hand goes to the bottom of the draw pile, the pending penalty is cleared,
  and if it was that seat's turn the turn passes to the next active seat.
- **Invariant**: cards in hands + draw pile + discard = 54 at every step (tested).

## 4. Log (`log`)

- **Move codec** (1 + k bytes): byte 0 = `count` (bits 0–2, 0 = Draw) | `check` (bit 3) | `hasCommand` (bit 4) |
  `commandSuit` (bits 5–6); then k card codes. `Out` entry = `0x80, seat`.
  A single move is 2 bytes, two Jacks with a command 3 bytes.
- **LogHash**: `h₀ = 0xFFFF`, `hₙ = CRC-16(hₙ₋₁ as start value, bytes of entry n)`.
- `GameLog(start: StartInfo, entries: List<LogEntry>)`; `replay()` rebuilds the `GameState` from scratch, used after
  a resync or a replaced entry (games are short, replay is cheap).

## 5. Bots (`bots`)

`Bot(seed).choose(state, seat): Move`, deterministic for a given (seed, state):

1. Facing a penalty: stack with 7s (prefer) or Jokers if the next player has ≤ 2 cards or the bot holds ≥ 2 stackers;
   otherwise block with a 2, then a Jack; otherwise stack anyway if possible; otherwise draw.
2. Next player has 1 card: attack (7, Joker, Ace) if possible.
3. Otherwise play the legal option that sheds the most non-special cards (doublings included), keeping Jokers and
   Jacks while another option exists. Jack command = suit the bot holds most of.
4. Draw only when nothing is legal.
5. CHECK announced when required, except with a seeded 10 % chance.

## 6. Practice mode (`check-games/practice`)

`PracticeController(humanName, botCount, seed, scope, clock)`: holds a `GameLog`, exposes
`state: StateFlow<GameState>` and the `GameController` intents. After each move, if the next seat is a bot, it waits
800 ms (virtual time in tests) and plays the bot's move. No SonoLink instance is created.

## 7. Multiplayer (`check-engine/net`)

### 7.1 Messages (payload of `Session.broadcast` / `send`, first byte = type)

| Type | Id | Sent by | Delivery | Fields |
|---|---|---|---|---|
| `START` | 1 | host | reliable broadcast (repeated by unicast to failed members) | gameId(2) seed(8) variants(2) playerCount(1) addresses(2 each) |
| `ENTRY` | 2 | current player (moves), host (`Out`) | reliable broadcast | gameId(2) index(2) hashAfter(2) entry bytes |
| `SYNC_REQUEST` | 3 | a phone that is behind | unicast | gameId(2) fromIndex(2) needStart(1) |
| `LOG` | 4 | the phone asked | unicast | gameId(2) fromIndex(2) count(1) then per entry: length(1) bytes |
| `STATUS` | 5 | host | unacknowledged broadcast (`Session.broadcastUnreliable`) | gameId(2) length(2) hash(2) |

`STATUS` is a cheap hint: losing one costs nothing, so it never asks for ACKs.

### 7.2 `NetGame`

```kotlin
class NetGame(session: Session, scope: CoroutineScope, clock: Clock) : GameController {
    val phase: StateFlow<NetPhase>        // Lobby(players), Playing(log, state, mySeat, link: LinkStatus), Finished(winner)
    suspend fun start(variants: Variants)  // host only, 2..4 members; closes the session
    suspend fun playAgain()                // host only, new gameId and seed, same members
    override fun play(move: Move.Play); override fun draw()
}
```

- A single actor coroutine processes, in order: incoming messages, local intents, timers.
- **Local move**: validated, appended to the log, applied, then broadcast as `ENTRY`. Recipients that failed are
  retried once by unicast; after that the resync paths below recover.
- **Incoming `ENTRY` at index n**:
  - n == log length: accept if the sender is the current player's address (or the host for `Out`) and the move is
    legal; apply; check `hashAfter`. A hash mismatch triggers `SYNC_REQUEST(fromIndex = 0)` to the sender.
  - n > log length: keep it aside, send `SYNC_REQUEST(fromIndex = length)` to the sender.
  - n < log length: an `Out` from the host replaces a move at the same index (rollback by replay); otherwise ignore.
- **`STATUS(length, hash)`** from the host: if behind, `SYNC_REQUEST` to the host. If ahead, only the author of the
  first entry the host lacks answers with `LOG` (one reply, no channel flood). The reply is a reliable broadcast,
  so every phone that missed the same entry catches up at once (`LOG` only ever extends a log).
- **Host duties** (host = the first seat whose phone is still in the session; the START sender takes seat 0, so it
  is host while present; a player a phone has never seen in its member list counts as present):
  `STATUS` after 20 s without progress, then every 20 s; `Out` for the current player once they are gone from
  `session.members`.
- **Link status** for the UI: `Idle`, `Sending(progress)`, `WaitingFor(name)`, `Resyncing`, `Lost`.
- Message `gameId` mismatches are ignored, so a new game in the same session never mixes with the old one.

### 7.3 Fairness and limits

Hands are derived from the seed on every phone and only hidden by the UI; a modified app could read them. This is
stated in How to play and in the README. `NetGame` supports up to 4 players, but the app caps tables at 3
(ROADMAP checkpoint after phase 4, cut item 6): `NetGameTest` measured 10.2 s per move at 4 players and 5 % loss
(6.9 s at 3), above the 10 s threshold. Each move is one data frame plus one ACK slot per recipient (about 1.2 s
each), so the cost grows with every extra phone.

## 8. UI (`check-games/ui`)

- **Screens** (sealed `Screen` in `AppViewModel`): `Home`, `PracticeSetup(botCount)`, `HostLobby`, `JoinList`,
  `Table`, `Rules`, `Settings`. Back press goes to `Home` (leaving a multiplayer game asks for confirmation).
- **Table**: top row of opponent chips (name, card count, "CHECK!" badge, turn highlight, out marker); centre: top
  card, active suit chip (commanded suit highlighted), pending penalty "+4", draw pile with count; bottom: hand in a
  horizontally scrolling row, sorted by suit then rank; selection badges 1..4; buttons `Play n cards`, `Draw`
  (`Draw 4` when a penalty is pending), `CHECK` toggle (shown when the selection would leave one card); Jack suit
  picker dialog; status line (last move text and link status); winner dialog.
- **Card rendering**: Compose `Card` with rank and suit symbol, red for hearts and diamonds, Joker in a distinct
  colour. No image assets.
- **TablePresenter** (pure Kotlin): `(GameState, mySeat, selection, names, linkStatus) → TableView`; selection
  legality uses `CheckRules.validate`. Unit-tested.
- **Theme**: Material 3 dark, green felt background; a small pumpkin-orange accent for Kiroween.
- **Permission**: `RECORD_AUDIO` requested when entering Host or Join; denial shows an explanation card on Home.
- **Settings**: name (default "Player" + 3 digits), sound profile (Ultrasonic / Audible), variants (used in
  practice and when hosting), stored in `SharedPreferences`. The host lobby shows the house rules; guests learn
  them from `START` (nothing carries them earlier).

## 9. Testing strategy

| Test | What |
|---|---|
| `CardsTest`, `SplitMix64Test` | codes, rendering, fixed-seed reference values, shuffle is a permutation |
| `CheckRulesBasicTest` | setup, matching, Joker on top, draw, reshuffle, win, illegal moves rejected |
| `CheckRulesSpecialsTest` | 7, Joker, Ace (incl. 2 players), Jack command, stacking, blocking with 2 and Jack |
| `CheckRulesDoublingTest` | 2–4 same rank, two Jokers, summed effects, skip wrap, illegal mixes |
| `CheckRulesVariantsTest` | each variant off |
| `CheckCallTest` | CHECK required, forgotten → +2, ignored when not relevant |
| `MoveCodecTest`, `GameLogTest` | round trips, hash chain, replay equals incremental state |
| `BotSimulationTest` | 200 seeds × 2..6 players: legal moves only, ends ≤ 2,000 moves, 54-card invariant |
| `NetMessagesTest` | codec round trips, malformed input returns null |
| `NetGameTest` | on `SimulatedRoom`, bots drive each seat: 2/3/4 players at 5 % loss end identical; a dropped `ENTRY` is recovered via `STATUS`; current player leaves → `Out`; host leaves → new host; `playAgain` |
| `TablePresenterTest`, `PracticeControllerTest` (app, JVM) | button states, CHECK toggle visibility, bots play after 800 ms |
