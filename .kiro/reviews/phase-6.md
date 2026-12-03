# Review: phase 6 (Finish)
Verdict: PASS WITH FINDINGS

## Scope (tasks, requirements, files read)

- Tasks: C11 (How to play and variants, plus the DF-2 and DF-3 device-feedback fixes), S18 (SDK documentation and
  final checks). Both are ticked in `.kiro/specs/check-games/tasks.md` and `.kiro/specs/sonolink-sdk/tasks.md`.
- Requirements: C-R8.1, C-R3.5, C-R3.6, C-R2.3 (check-games `requirements.md`); product success criteria 3 and 4.
  Design: check-games `design.md` §3.3 (rule text, used to check How to play), §7.3 (fairness note), §8 (Settings,
  updated in this phase); sonolink-sdk `design.md` §3 to §8 (to cross-check `docs/PROTOCOL.md` numbers).
- Code read (working tree against HEAD 1062300):
  - `check-games/.../ui/RulesText.kt`, `ui/RulesScreen.kt`, `ui/SettingsScreen.kt`, `ui/AppViewModel.kt`,
    `ui/HomeScreen.kt`, `ui/MultiplayerScreens.kt`, `ui/TablePresenter.kt`, `ui/TableScreen.kt`,
    `ui/components/PlayingCard.kt`, `settings/Settings.kt`, `multiplayer/LobbyPresenter.kt`, `MainActivity.kt`
  - `check-games/src/test/.../ui/RulesTextTest.kt`
  - `sonolink-android/.../SonoLinkAndroid.kt`, `audio/AndroidAudioIo.kt`
  - `check-engine/.../net/NetGame.kt` (`start`, `playAgainNow`, `dealAndAnnounce`), `practice/PracticeController.kt`
  - `docs/PROTOCOL.md`, `docs/MANUAL_TESTS.md`, `README.md`, `.kiro/specs/DEVICE_FEEDBACK.md` (DF-2, DF-3)
- README SDK snippet checked against the public API (`SonoLinkConfig`, `SessionOptions`, `createSession`,
  `joinSession`, `JoinResult.Joined/Failed`, `Session.broadcast(data, onProgress)`, `DeliveryReport.success/failed`,
  `IncomingMessage.from/data`, `SonoLinkAndroid.create/dispose`, `estimateSendMs`, `SimulatedRoom(scope, clock,
  seed, loss, ...)`, `room.device(name, appTag)`): all names and signatures exist.
- PROTOCOL.md numbers checked against the SDK design: airtime formula and its three examples (0.86 s, 1.50 s,
  3.7 s recomputed), chirp threshold 0.40, 8 dB busy detector, DIFS 180 ms, slots 150 ms, cw 4..32, SIFS 120 ms,
  ACK slot = airtime(ACK) + 350 ms, windows of 8, 6 rounds, 56-byte chunks, beacon/heartbeat/liveness timers,
  discovery expiry 35 s, PBKDF2 10,000 iterations. All match.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat check assembleRelease --offline` | BUILD SUCCESSFUL; 292 unit tests in the XML reports of the five modules, 0 failures, 0 errors, 0 skipped; both release APKs present (`check-games-release.apk` 1.35 MB, `sonoclip-release.apk` 1.30 MB) | 87 s (most tasks up to date) |
| `.\gradlew.bat :check-games:compileDebugKotlin :check-games:testDebugUnitTest --rerun --offline` | BUILD SUCCESSFUL, no `w:` compiler warnings; `RulesTextTest` 6/6 pass | 7 s |
| Merged release manifests (`merged_manifests/release/.../AndroidManifest.xml`, both apps) | `RECORD_AUDIO` and the AndroidX `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` only; no `INTERNET` | n/a |

## Findings

- [ ] R-6.1 [minor] C-R8.1 `check-engine/src/test/kotlin/dev/sonolink/check/net/NetGameTest.kt:137`: every
  `game.start()` call uses the default `Variants()`, so no test shows that non-default house rules given to
  `NetGame.start(variants)` reach the guests' state. The pieces are covered (`NetMessagesTest` round-trips a
  non-default variants byte, `RulesTextTest.practiceDealsWithTheChosenHouseRules` covers practice), and
  `AppViewModel.kt:290` passes `_settings.value.variants` by inspection. Fix: one `NetGameTest` case that starts
  with `Variants(doubling = false, handSize = 3)` and asserts `state.variants` and hand sizes on every phone.
- [ ] R-6.2 [minor] layering `check-games/src/main/kotlin/dev/sonolink/checkgames/multiplayer/LobbyPresenter.kt:5`:
  the `multiplayer` package now imports `ui.RulesText`, while `ui` already depends on `multiplayer`. The cycle
  compiles inside one module but inverts the presenter/UI direction. Fix: move `RulesText.summary`/`lobbyLine`
  (and `VariantSwitch`) to a neutral package such as `dev.sonolink.checkgames.rules`, or have the view model pass
  the line in.
- [ ] R-6.3 [minor] style `check-games/src/main/kotlin/dev/sonolink/checkgames/ui/AppViewModel.kt:199`: line is
  121 characters (limit 120). Fix: break the `PracticeController(...)` arguments over lines.
- [ ] R-6.4 [minor] accessibility `check-games/src/main/kotlin/dev/sonolink/checkgames/ui/SettingsScreen.kt:102`:
  the hand-size buttons are labelled "-" and "+" only, so TalkBack reads "minus"/"plus" without saying what they
  change (outside the scope of DF-2, which covered cards and the CHECK toggle). The same file also lacks a final
  newline. Fix: `semantics { contentDescription = "Fewer cards dealt" / "More cards dealt" }` on the two buttons.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| C-R8.1 Home offers Practice, Host, Join, How to play, Settings (name, profile, variants for hosting) | met (host path tested by parts, R-6.1) | `HomeScreen.kt:72` (How to play), `MainActivity.kt:139,176`, `SettingsScreen.kt:66-75`, `Settings.kt:33-58`, `AppViewModel.kt:290`; `RulesTextTest.everySwitchReadsAndWritesItsOwnFlag`, `lobbyShowsHostRulesAndTellsGuestsTheyComeWithTheDeal`, `practiceDealsWithTheChosenHouseRules` |
| C-R3.5 `stacking` switch | met | Engine: `CheckRulesVariantsTest` (earlier phase); UI switch `VariantSwitch.STACKING`, persisted `KEY_STACKING` |
| C-R3.6 `twoBlocks` / `jackBlocks` switches | met | Engine: `CheckRulesVariantsTest`; `VariantSwitch.TWO_BLOCKS/JACK_BLOCKS`; `RulesTextTest.everySwitchReadsAndWritesItsOwnFlag` |
| C-R2.3 `jackOnAnything` switch | met | `VariantSwitch.JACK_ON_ANYTHING`; `RulesTextTest.summaryListsHandSizeAndActiveRules` |
| C11 How to play (design §3.3 defaults, §7.3 fairness note) | met | `RulesText.kt:43-108` matches §3.3 (7 +2, Joker +4 and any card after, Ace skips k, Jack commands, 2/Jack block, CHECK draws 2, doubling up to 4); `RulesTextTest.howToPlayCoversEverySpecialCardAndTheFairnessNote` |
| C11 lobby shows rules (host) / "arrive with the deal" (guest), shortcut noted | met | `LobbyPresenter.kt:49-81`, `MultiplayerScreens.kt:62`; note in check-games `tasks.md` C11 and `design.md` §8 |
| Play again keeps the game's variants | met | `NetGame.kt:265` reuses `g.log.start.variants`; `PracticeController.kt:68` |
| DF-2 card and CHECK semantics | met (device recheck pending) | `PlayingCard.kt:68-71` merged `contentDescription` and `selected`; `TableScreen.kt:204-211` one `toggleable` node, `Role.Switch`, "Announce CHECK"; `RulesTextTest.spokenCardNames`; `MANUAL_TESTS.md` C11 |
| DF-3 profile in `audio started` | met (device recheck pending) | `AndroidAudioIo.kt:84`, `SonoLinkAndroid.kt:63`; `MANUAL_TESTS.md` D7 |
| S18 `docs/PROTOCOL.md` (frame, packet, MAC, transport, sessions, security, limits) | met | `docs/PROTOCOL.md` §1-8; security marked designed but not built (S15 cut) |
| S18 `docs/MANUAL_TESTS.md` | met | Both apps, D1-D8, C1-C11, K1-K8 |
| S18 `README.md` (what, modules, build, SDK snippet, apps, limits) | met | `README.md`; snippet matches the public API |
| Product criterion 3: release APKs, no network permission | met | Both release APKs built; merged manifests without `INTERNET` |
| Product criterion 4: full JVM suite green | met | `check`: 292 tests, 0 failures |
