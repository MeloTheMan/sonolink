# Tasks: Check Games

Global order across specs: see `../ROADMAP.md`. Each task ends with its build/test command green, then its box is
ticked. Estimates are agent hours.

- [x] C1. Modules and release build (0.3 h)
  - `check-engine`: Kotlin/JVM library, JVM target 17, `api(project(":sonolink-core"))`, JUnit 4 + coroutines-test.
  - `check-games`: Android app (`dev.sonolink.checkgames`, minSdk 26, target 36), Compose + Material 3,
    `MainActivity` with an empty Home screen, theme, app name "Check Games", depends on `check-engine` and
    `sonolink-android`. Release build type: R8 on, resource shrinking on, debug signing config.
  - Manifest: `RECORD_AUDIO` only.
  - Smoke tests in both modules.
  - Done when: `.\gradlew.bat :check-engine:test :check-games:testDebugUnitTest :check-games:assembleRelease` passes
    and `check-games-release.apk` exists.
  - _Requirements: C-R9.1–9.2_

- [x] C2. Cards and deterministic shuffle (0.2 h)
  - `cards`: `Suit`, `Card` (codes, rank, suit, `isSpecial`, `label()`), `SplitMix64`, `shuffledDeck(seed)`.
  - Tests `CardsTest`, `SplitMix64Test` (reference values for seed 0 and 42 frozen in the test, permutation check).
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R1.1–1.2_

- [x] C3. Rules: setup and basic play (0.5 h)
  - `rules`: `Variants`, `PlayerState`, `GameState`, `Move`, `RuleError`, `CheckRules.newGame/validate/apply/legalPlays`
    for plain cards: matching, Joker on top, voluntary draw, reshuffle, win, illegal move rejection.
  - Tests `CheckRulesBasicTest` (incl. the 54-card invariant after every applied move).
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R1.3–1.4, 2.1–2.7_

- [x] C4. Rules: special cards, doubling, CHECK, variants (0.7 h)
  - 7, Joker, Ace, Jack command, penalty stacking and blocking, doubling with summed effects, CHECK call and
    forgotten-CHECK penalty, `Out`, every variant switch.
  - Tests `CheckRulesSpecialsTest`, `CheckRulesDoublingTest`, `CheckRulesVariantsTest`, `CheckCallTest`, `OutTest`.
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R2.3, 3.1–3.7, 4.1–4.3, 5.1–5.3, 7.6 (engine part)_

- [x] C5. Move codec and game log (0.3 h)
  - `log`: `MoveCodec` (entry bytes), `LogHash`, `StartInfo`, `GameLog` with `append`, `replaceAt`, `replay`.
  - Tests `MoveCodecTest` (all move shapes, malformed bytes → null), `GameLogTest` (hash chain; replay equals
    incremental application over a 300-move bot-free scripted game).
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R7.3, 7.8 (engine part)_

- [x] C6. Bots and simulated full games (0.4 h)
  - `bots`: `Bot(seed)` strategy of design §5, seeded 10 % forgotten CHECK.
  - Tests `BotSimulationTest`: 200 seeds × 2..6 players, legal moves only, ends within 2,000 moves, 54 cards at
    every step, every variant combination of a small matrix plays to the end; failing seed printed.
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R6.2, 6.4_

- [x] C7. Practice mode UI (first demo) (1.0 h)
  - `practice`: `GameController` interface, `PracticeController` (bots after 800 ms).
  - `ui`: `AppViewModel` + `Screen`, Home, PracticeSetup (1–5 bots), Table (opponents, top card, active suit,
    penalty, pile, hand with numbered selection, `Play n cards`, `Draw`/`Draw n`, CHECK toggle, Jack suit picker,
    status line), winner dialog with Play again / Home. `TablePresenter` in pure Kotlin.
  - Tests `TablePresenterTest` (button enablement, CHECK toggle visibility, draw label), `PracticeControllerTest`
    (bots move after 800 ms of virtual time; a human illegal play is refused).
  - Done when: `:check-games:testDebugUnitTest :check-games:assembleRelease` passes.
  - _Requirements: C-R6.1, 6.3, 8.2–8.4, 8.6_
  - Note: Home shows only Practice for now; Host, Join, How to play and Settings are added by C10 and C11.
    Smoke-checked on the Galaxy A21s (release APK): deal, select, play, bots, winner dialog, Play again, Back.

- [x] C8. Multiplayer messages (0.2 h)
  - Note: codecs in `NetCodec`; trailing bytes are rejected too. A single-card `Entry` is 8 + 1 = 9 bytes.
  - `net`: `NetMessage` sealed interface (`Start`, `Entry`, `SyncRequest`, `Log`, `Status`) with codecs.
  - Tests `NetMessagesTest` (round trips, truncated or unknown input → null, sizes: a single-card `Entry` ≤ 9 bytes).
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R7.2–7.5_

- [x] C9. Replicated multiplayer game (1.0 h)
  - Note: host = first seat still in the session (seat 0 = START sender) instead of the lowest address, so a
    `START` forwarded on a `needStart` request cannot change the host. The author's answer to `STATUS` is a
    reliable broadcast of `LOG`. Entries of a game whose `START` was missed are kept and trigger
    `SYNC_REQUEST(needStart)`. Design §7.2 updated. `NetGame.start/playAgain` take/return values instead of
    throwing; `NetGame` also takes a seeded `Random` (game id and seed) and has `sessionLost()` for the app.
  - Measured (`NetGameTest`, 5 % loss, bots think 0.5 s): 2 players 5.3 s, 3 players 6.9 s, 4 players 10.2 s per
    move (seeds 402–410 at 4 players: 8.2–12.5 s). Above 10 s at 4 players, so the ROADMAP checkpoint applies:
    the app caps tables at 3 (cut item 6, size only; host hand-over is implemented and tested, so it stays).
    The engine keeps 4 players and its 4-player test. Whole class runs in about 4 s wall time.
  - `net`: `NetGame` actor (lobby, start, local and remote entries, validation of sender and legality, hash check,
    pending future entries, `SyncRequest`/`Log`, host `Status` and `Out`, host hand-over, `playAgain`,
    `LinkStatus`).
  - Tests `NetGameTest` on `SimulatedRoom` with bots driving every seat: 2, 3 and 4 players at 5 % loss end with the
    same state on all phones; a forced lost `Entry` is recovered through `Status`; the current player leaves and
    is removed by `Out`; the host leaves and the next host sends `Status`; `playAgain` starts a fresh game.
    Record the mean time per move in the test output.
  - Done when: `:check-engine:test` passes.
  - _Requirements: C-R7.1–7.9_

- [x] C10. Multiplayer UI (0.9 h)
  - Note: tables are capped at 3 phones (`LobbyPresenter.MAX_TABLE_PLAYERS`, see C9). `MultiplayerManager`
    (pure Kotlin) owns the link: created on first Host/Join after the permission, stopped on Home, rebuilt after
    a settings change (`SonoLinkAndroid.dispose` added for that). Settings screen holds name and profile only;
    variants come with C11. Guests see the winner dialog without "Play again"; the host's new `START` replaces it.
  - `multiplayer`: `SonoLinkAndroid.create` on first use (after permission), HostLobby (player list, Start when
    2–4), JoinList (discovered games with player counts, join with progress and failure reasons), Table reuse with
    link status, leave confirmation, media volume hint, permission denial card.
  - `settings`: name and sound profile in `SharedPreferences`.
  - Tests: `LobbyPresenterTest` (Start enablement, join failure messages) on the JVM.
  - Done when: `:check-games:testDebugUnitTest :check-games:assembleRelease` passes.
  - _Requirements: C-R7.1–7.2, 8.1, 8.5, 8.7_

- [x] C11. How to play and variants (0.4 h; variant switches are cut group 3)
  - Note: variant switches were kept (not cut). Settings holds the house rules (5 switches, hand size 3-7); they
    apply to practice and to `START` when hosting. Shortcut: guests cannot see the host's rules before the deal,
    because nothing carries them before `START` (adding them to the beacon would change the session protocol), so
    the guest lobby says "House rules are set by the host and arrive with the deal"; the host lobby shows them.
    Tests `RulesTextTest` (rules text, switches, summary, lobby line, practice deal with variants, card names).
    Also fixed DF-2 (card `contentDescription`, CHECK toggle semantics) and DF-3 (profile in `audio started`).
  - Rules screen (short illustrated text of design §3.3 defaults, fairness note of §7.3).
  - Settings: variant switches and hand size used when hosting; shown read-only in the lobby for joiners.
  - Done when: `:check-games:testDebugUnitTest :check-games:assembleRelease` passes.
  - _Requirements: C-R8.1, 3.5–3.6, 2.3_
