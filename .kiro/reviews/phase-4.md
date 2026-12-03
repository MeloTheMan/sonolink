# Review: phase 4 (Check by sound)
Verdict: PASS WITH FINDINGS

## Scope (tasks, requirements, files read)

- Tasks: S14 (Android audio layer and factory), C8 (multiplayer messages), C9 (replicated multiplayer game),
  C10 (multiplayer UI). All four are ticked; their notes were read (host = first present seat, LOG reply to STATUS
  is a reliable broadcast, app capped at 3 players after 10.2 s per move at 4 players).
- Requirements: S-R13.1-13.5, C-R7.1-7.9, C-R8.1, 8.5, 8.7. Design: check-games design.md sections 4 and 7.1-7.3
  and 8 (including the uncommitted diff of 7.2/7.3); ROADMAP checkpoint "after phase 4" and cut item 6.
- Files read in full: `check-engine/.../net/NetMessages.kt`, `net/NetGame.kt`, `NetMessagesTest.kt`,
  `NetGameTest.kt`; `sonolink-android/.../SonoLinkAndroid.kt`, `audio/AndroidAudioIo.kt`, `audio/Pcm.kt`, both
  manifests and the merged check-games manifests (debug and release); `check-games/.../multiplayer/
  MultiplayerManager.kt`, `LobbyPresenter.kt`, `LobbyPresenterTest.kt`, `ui/AppViewModel.kt` (lines 100-381).
- Skimmed: `MainActivity.kt` (permission flow, BackHandler, leave dialog, volume hint), `MultiplayerScreens.kt`,
  `TablePresenter.kt` link texts, `SonoLink.pause/resume/start`, `SessionManager` session methods (thread safety
  of calls coming from the Main dispatcher: guarded by `synchronized(lock)` and the transport mutex).
- Not reviewed: `SettingsScreen.kt`, `HomeScreen.kt` layout, the Compose code beyond grep.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat --offline --no-build-cache :check-engine:cleanTest :check-engine:test :sonolink-android:cleanTestDebugUnitTest :sonolink-android:testDebugUnitTest :check-games:cleanTestDebugUnitTest :check-games:testDebugUnitTest` | BUILD SUCCESSFUL | 19 s wall |
| `:check-engine:test` | 98 tests, 0 failures, 0 skipped. `NetGameTest` 7/7 (5.05 s), `NetMessagesTest` 7/7 (0.12 s) | |
| `:sonolink-android:testDebugUnitTest` | 10 tests, 0 failures. `PcmTest` 6/6, `AudioSourceChoiceTest` 3/3 | |
| `:check-games:testDebugUnitTest` | 21 tests, 0 failures. `LobbyPresenterTest` 7/7 | |

`NetGameTest` output (5 % loss, bot think 0.5 s): 2 players seed 201, 8 moves, 5.28 s per move; 3 players seed 301,
38 moves, 6.85 s; 4 players seed 401, 30 moves, 10.19 s. This matches the C9 note and justifies the 3-player cap.
`assembleRelease` was not run: `check-games-release.apk` (05:26) is newer than the latest source change (05:14),
and the merged release manifest holds only `RECORD_AUDIO` plus the AndroidX
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, with no `INTERNET`.

## Findings

Blockers: none.

- [ ] R-4.1 [major] C-R7.3 / C9 `check-engine/src/main/kotlin/dev/sonolink/check/net/NetGame.kt:344`: `accept()`
  takes an `Out` entry from any seated player (`from in g.players`). Design 7.2 says "the host for `Out`", and the
  replacement path at line 330 does check `from == hostOf(g)`, so the two paths disagree. Also no test sends an
  entry from the wrong sender or an illegal move and asserts that it is rejected, although C9 lists "validation of
  sender and legality". Fix: either require `from == hostOf(g)` at line 344 or record in design 7.2 why any seat
  is accepted (diverging host views during hand-over). Then add one `NetGameTest` case that injects a `ByPlayer`
  entry from a non-current seat and an illegal move, and asserts that the logs are unchanged.
- [ ] R-4.2 [major] C-R7.7, C-R7.1 `.kiro/specs/check-games/requirements.md:127,115`: the requirement still says
  "the remaining player with the lowest address" takes over and "capacity 4". The code uses the first present seat
  (design 7.2 was updated) and the app creates sessions with capacity 3 (cut item 6). The requirement is not met as
  written. Fix: update both requirement lines to the implemented behaviour and reference the C9 note, as
  testing.md asks for documented fallbacks.
- [ ] R-4.3 [major] S-R13.2, S-R13.3, S-R13.4 `sonolink-android/.../SonoLinkAndroid.kt`, `audio/AndroidAudioIo.kt`:
  the permission `SecurityException`, the real capture source, and background pause/resume (microphone indicator
  off) have no evidence. JVM tests cover only the pure helpers, `.kiro/specs/DEVICE_FEEDBACK.md` does not exist,
  and the S14 note says "Device checks pending (C10)". The phase goal "Check Games multiplayer over sound" has
  only been shown on the simulated room. Fix: run `sonolink-device-tester` (2 phones if available, else a single
  phone for permission denial, background mic-off and Host/Join screens) before committing the phase, or record in
  tasks.md that the device check is deferred to a named later task.
- [ ] R-4.4 [minor] C-R7.2 `check-engine/src/test/kotlin/dev/sonolink/check/net/NetGameTest.kt:131`: no test
  asserts that `start()` closes the session (no late join gets `CLOSED`, or `SessionInfo.open == false`). Fix:
  assert `!hostSession.info.open` (or a 4th device's join fails with `CLOSED`) after `start()` in one test.
- [ ] R-4.5 [minor] C-R7.2 `NetGame.kt:171`: `start()` calls `session.setOpen(false)` before the actor validates the
  request. When the actor refuses (a game is still running), the session stays closed and nobody can join.
  Fix: close the session only after `startGame` returns null (for example, inside the actor or after `await()`
  succeeds).
- [ ] R-4.6 [minor] C-R7.5 `NetGameTest.kt`: the tests assert `statusSent >= 1` but never check the 20 s idle delay
  or the "at most every 20 s" spacing. Fix: record STATUS send times in `TestSession` and assert gaps of at least
  `statusIdleMs` in `lostEntryIsRecoveredThroughStatus`.
- [ ] R-4.7 [minor] C-R7.4 `NetGame.kt:323-327`: the "index ahead → keep aside + `SYNC_REQUEST`" path is only
  exercised by chance under 5 % loss. No test asserts it. Fix: in a 3-player test, drop one `ENTRY` to a single
  recipient (others get it), and assert that this phone sent `SYNC_REQUEST` and ends identical.
- [ ] R-4.8 [minor] C8 `check-engine/src/test/kotlin/dev/sonolink/check/net/NetMessagesTest.kt:57`: the task says a
  single-card `Entry` "= 9 bytes" but the test asserts `<= 9`. Fix: `assertEquals(9, bytes.size)`.
- [ ] R-4.9 [minor] S-R13.1 `sonolink-android/.../audio/AndroidAudioIo.kt:108-131`: `play()` does not take the
  `lifecycle` mutex. `framesWritten` is read and written on `Dispatchers.IO` while `start()` resets it. When
  `stop()` releases the track during a frame, `play()` can poll a released track for up to frame length + 1 s.
  Fix: check a `@Volatile` "running" flag in the poll loop (return when stopped) and reset `framesWritten` only
  under the same lock.
- [ ] R-4.10 [minor] S-R13.1 `AndroidAudioIo.kt:193`: `tryEmit` on a `DROP_OLDEST` buffer drops capture chunks
  without any log, so a demodulator that falls behind shows up only as sync loss. Fix: count dropped chunks
  (`subscriptionCount`/buffer full check) and `Log.d` the count once per second at most.
- [ ] R-4.11 [minor] C10 `check-games/.../multiplayer/MultiplayerManager.kt`: the KDoc says the class "also runs on a
  simulated room", but no test drives it: host/join/leaveGame/reset ordering is untested. Fix (optional): one JVM
  test with two `SimulatedRoom` devices: host, join, `leaveGame`, `reset`, then check that `game` is null and the
  link is stopped.
- [ ] R-4.12 [minor] C-R8.1 `check-games/.../settings/Settings.kt`: settings hold name and profile only. Variants
  are deferred to C11 (noted in C10). This is acceptable, and cut item 4 covers it if C11 is cut. Fix: none now;
  keep the C10 note in sync if C11 is cut.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| S-R13.1 build on `AndroidAudioIo` 48 kHz mono | met | `SonoLinkAndroid.create`, `AndroidAudioIo` (48 kHz, 960-sample reads, buffer `max(min*2, 19200)`), `PcmTest` |
| S-R13.2 `SecurityException` without permission | partial | `AndroidAudioIo.start` lines 60-65; no test, no device check (R-4.3) |
| S-R13.3 UNPROCESSED else VOICE_RECOGNITION | met (JVM) | `CaptureSource.choose`, `AudioSourceChoiceTest`; device unverified |
| S-R13.4 pause/resume with process lifecycle | partial | `bindToProcessLifecycle` (`ON_STOP` → `pause`, `ON_START` → `resume`); no test or device evidence (R-4.3) |
| S-R13.5 no volume change, expose ratio | met | `mediaVolumeRatio`, `VolumeRatio.of`; no `setStreamVolume` anywhere in the module |
| C-R7.1 host creates tag 0x20 session, others list and join | partial | `AppViewModel.APP_TAG = 0x20`, `MultiplayerManager.host/join`, `LobbyPresenterTest.gameList…`; capacity 3, not 4 (R-4.2) |
| C-R7.2 start with 2-4, close session, broadcast START | partial | `NetGame.start`, `NetGameTest.*EndIdentical`; session closing untested and done before validation (R-4.4, R-4.5) |
| C-R7.3 broadcast move + length + hash, same engine | met | `NetMessage.Entry`, `NetGame.onLocalMove/accept`; sender validation looser than design for `Out` and untested (R-4.1) |
| C-R7.4 ahead → request missing moves | partial | `onEntry` pending + `requestSync`; no dedicated test (R-4.7) |
| C-R7.5 STATUS after 20 s idle, at most every 20 s | partial | `onTick`, `lostEntryIsRecoveredThroughStatus` (`statusSent >= 1`); timing not asserted (R-4.6) |
| C-R7.6 host sends OUT for departed current player | met | `hostDuties`, `currentPlayerWhoLeavesIsRemovedByOut` (Out(2) in log, seat 2 out, not winner) |
| C-R7.7 host hand-over | partial | `hostLeavesAndNextHostTakesOver` passes; rule implemented is "first present seat", not "lowest address" (R-4.2) |
| C-R7.8 identical state after each move | met | `awaitFinished` compares entries, hash, state and the 54-card invariant on every phone |
| C-R7.9 2, 3, 4 players at 5 % loss identical | met | `two/three/fourPlayersAtFivePercentLossEndIdentical` (seeds 201, 301, 401) |
| C-R8.1 home offers Practice, Host, Join, How to play, Settings | partial | `HomeScreen.kt`, `SettingsScreen.kt` (name, profile); variants deferred to C11 (R-4.12) |
| C-R8.5 link status on the table | met | `NetGame.publish` → `LinkStatus`; `TablePresenter.linkText` (Sending %, Waiting for name, Resynchronising, Lost) |
| C-R8.7 permission denied → multiplayer unavailable, practice works | met | `MainActivity` `withMic`/`micLauncher`, `AppViewModel.runLink` catches `SecurityException`, `LobbyPresenter.PERMISSION_TEXT` |
| C8 codec (round trips, malformed → null, sizes) | met | `NetMessagesTest` (round trip of every type, every truncation, trailing byte, bad fields, 20,000 random inputs with seed); size assertion weak (R-4.8) |

## Resolution (builder, same run)

- R-4.1 fixed: `accept()` takes an `Out` entry only from the host. `NetGameRulesTest` covers wrong sender,
  illegal move, `Out` from a non-host and an entry of another game.
- R-4.2 fixed: C-R7.1 and C-R7.7 (and the glossary) updated to capacity 3 in the app and the first present seat.
- R-4.3 open: the phone was locked for the device run (`DEVICE_FEEDBACK.md`); noted under S14.
- R-4.4, R-4.6, R-4.7 fixed: `NetGameRulesTest` checks that start closes the session, the 20 s `STATUS`
  timing, and the kept future entry with its `SYNC_REQUEST`.
- R-4.5 fixed: `start()` checks for a running game before closing the session.
- R-4.8 fixed: the single-card `Entry` size is asserted equal to 9.
- R-4.9 fixed: `play()` stops waiting once the track was released by `stop()`.
- R-4.10: documented in code; `DROP_OLDEST` gives no overflow signal. R-4.11, R-4.12: left (C11 adds variants).
