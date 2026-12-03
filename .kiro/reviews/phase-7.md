# Review: phase 7 (Optional)
Verdict: PASS WITH FINDINGS

## Scope (tasks, requirements, files read)

- Tasks: S15 (security), K6 (SonoClip group code), K7 (share every copy), S17 (sound check). All four are ticked
  in `.kiro/specs/sonolink-sdk/tasks.md` and `.kiro/specs/sonoclip/tasks.md`, with notes.
- Requirements: S-R11.1-11.4, S-R13.6, K-R5.1-5.4, K-R4.1, K-R6.1. Design: sonolink-sdk `design.md` §5 (sealed
  types table) and §9, §11 (`soundCheck`); sonoclip `design.md` §6 auto-share bullet.
- Code read (uncommitted on top of 75b4d6d):
  - core: `security/SessionCipher.kt`, `security/Sealing.kt`, the diffs of `transport/Transport.kt`,
    `session/SessionManager.kt`, `api/SonoLink.kt`, `api/Types.kt`; tests `PassphraseCipherTest`, `SecureSessionTest`.
  - sonoclip: `domain/AutoSharePolicy.kt`, the diffs of `domain/GroupCoordinator.kt`, `settings/ClipSettings.kt`,
    `ui/ClipViewModel.kt`, `ui/ClipPresenter.kt`, `ui/SettingsScreen.kt`, `clipboard/AndroidClipboard.kt`,
    `MainActivity.kt`, `AndroidManifest.xml`; `domain/ShareController.kt` (plan/confirm rules); tests
    `AutoSharePolicyTest` and the diffs of `GroupCoordinatorTest`, `ShareControllerTest`, `ClipPresenterTest`.
  - android: `SoundCheck.kt`, the `SonoLinkAndroid.soundCheck` diff, `audio/AndroidAudioIo.kt` (input flow, chunk
    allocation); test `SoundCheckTest`.
  - docs: the diffs of `docs/PROTOCOL.md` §6, `README.md`, `docs/MANUAL_TESTS.md` (K9-K12), sonoclip `design.md`.
- Convention greps over the main code of core, android and sonoclip found no `Dispatchers.*`,
  `System.currentTimeMillis`, `Thread.sleep` or global `Random` in core and no `!!` in any main code. The sonoclip
  manifest has `RECORD_AUDIO` only and `allowBackup="false"`. The release APKs (12:45 / 12:46) are newer than the
  last source change (12:34). assembleRelease was not re-run because this phase has no APK demo.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat --offline :sonolink-core:test --rerun :sonolink-android:testDebugUnitTest --rerun :sonoclip:testDebugUnitTest --rerun` | BUILD SUCCESSFUL | 58 s wall |
| `:sonolink-core:test` | 126 tests, 0 failures, 0 skipped | 44.1 s summed |
| `:sonolink-android:testDebugUnitTest` | 14 tests, 0 failures | 3.2 s |
| `:sonoclip:testDebugUnitTest` | 43 tests, 0 failures | 8.0 s |

Phase tests: `PassphraseCipherTest` 7/7 (1.4 s), `SecureSessionTest` 2/2 (1.1 s), `GroupCoordinatorTest` 7/7
(5.6 s), `ShareControllerTest` 8/8, `AutoSharePolicyTest` 2/2, `ClipPresenterTest` 8/8, `SoundCheckTest` 4/4
(2.5 s). All run in virtual time.

## Findings

- [ ] R-7.1 [minor] S-R11.1 docs/PROTOCOL.md:145-148: the sealed-payload formula is garbled. In both places the
  backtick before `nonce` was read as an escape for a newline, so the text reads "Sealed payload = ⏎once(4) ‖ …,
  IV = ⏎once ‖ source ‖ 0…0". Every inline-code backtick of the rewritten §6 is also gone (`SessionOptions(...)`,
  `JOIN_REQUEST`, `"SonoLink/v1/"`, …). Fix: rewrite lines 138-159 with the backticks restored and
  "`nonce(4) ‖ …`" / "IV = `nonce ‖ source ‖ 0…0`" on single lines.
- [ ] R-7.2 [minor] S-R11.2 sonolink-core/src/main/kotlin/dev/sonolink/core/session/SessionManager.kt:230: no
  session-level test covers two drop rules of `unseal()`: a sealed packet with a tampered body sent over the
  medium, and a clear packet of a sealed type sent into a protected session. Only the cipher-level rejection
  (`PassphraseCipherTest`) and the forged-key-tag join (`SecureSessionTest`) are exercised. Fix: in
  `SecureSessionTest`, use `setDropRule` or a raw `radio.send` to inject a clear `DATA` and a bit-flipped sealed
  `DATA` into the protected session, then assert that the inbox stays empty and that no ACK is sent.
- [ ] R-7.3 [minor] S-R11.1 sonolink-core/src/main/kotlin/dev/sonolink/core/transport/Transport.kt:87,249: nonces
  are 32-bit random values per packet. With AES-CTR, a repeated (nonce, source) pair under one key reuses the
  keystream, and the birthday bound is about 77k packets per sender. This is harmless at the session sizes used
  here, but `docs/PROTOCOL.md` §6 "Known limits" does not mention it. Fix: add one line to the known limits, or use
  a per-sender counter as the nonce.
- [ ] R-7.4 [minor] K-R6.1 sonoclip/src/main/kotlin/dev/sonolink/sonoclip/domain/AutoSharePolicy.kt:77: `lastSeen`
  is updated before `plan()` is asked. A copy made while a share is in progress (`Busy`) or while alone is skipped
  as `REFUSED` with no snackbar, and that copy is never retried. Fix: set `lastSeen` only when the decision is
  `Share`, or for skip reasons that are final (OWN_WRITE, SENSITIVE, TOO_LONG); or show a snackbar for `Busy`.
- [ ] R-7.5 [minor] K-R6.1 sonoclip/src/main/kotlin/dev/sonolink/sonoclip/ui/ClipViewModel.kt:184: the
  integration of `checkAutoShare` (settings gate, baseline on toggle, `onOwnWrite` before writes) is covered only
  by `docs/MANUAL_TESTS.md` K11/K12, and those checks have not been run on the phone (see the task note). Fix: run
  K9-K12 with `sonolink-device-tester` before relying on the feature in the demo.
- [ ] R-7.6 [minor] K-R5.1 sonoclip/src/main/kotlin/dev/sonolink/sonoclip/domain/GroupCoordinator.kt:175 and
  SessionManager.kt:220: PBKDF2 (10,000 iterations) runs twice per stack build. `keyTagOf` runs in the
  coordinator constructor on the main thread, and `cipherOf` runs again on the first create or join. The app also
  imports `dev.sonolink.core.security.PassphraseCipher` directly, which goes against product principle 4. Fix:
  expose a `SonoLink.keyTagOf(passphrase)` (or similar) that reuses the manager's cached cipher, and call it off
  the main thread.
- [ ] R-7.7 [minor] S-R13.6 sonolink-android/src/main/kotlin/dev/sonolink/android/SonoLinkAndroid.kt:101:
  `soundCheck` only documents "call it while no link is running". When a link is running, a second `AudioRecord`
  either fails or makes the link miss frames. Fix: check the registry of running links and throw
  `IllegalStateException`, or return a report marked as not run.
- [ ] R-7.8 [minor] style: two lines are over the 120-character limit:
  sonoclip/src/main/kotlin/dev/sonolink/sonoclip/ui/ClipViewModel.kt:66 (129 characters) and
  sonolink-core/src/main/kotlin/dev/sonolink/core/security/Sealing.kt:37 (121 characters). The import of
  `KeyboardOptions` in `SettingsScreen.kt:4` is out of order. Fix: wrap the two lines and sort the imports.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| S-R11.1 PBKDF2 10k, salt from app tag, AES-128-CTR, 6-byte HMAC over header‖nonce‖ciphertext, sealed types | met | `SessionCipher.kt` (`ITERATIONS = 10_000`, salt `"SonoLink/v1/$appTag"`), `Sealing.SEALED_TYPES` matches design §5; `PassphraseCipherTest.roundTripAndSize` (+10 bytes), `tamperedHeaderNonceCiphertextOrTagIsRejected`, `sealedPacketsRoundTripThroughTheCodec`; `SecureSessionTest.othersInTheRoomSeeNothingInClear` (every sealed type has SEALED set, no secret or name in clear) |
| S-R11.2 unauthenticated sealed packet dropped silently | met (session-level drop partly tested, R-7.2) | `SessionManager.unseal` + `reserveSlots`; forged-key-tag join ends in `TIMEOUT` in `SecureSessionTest` |
| S-R11.3 wrong passphrase: join fails, nothing received | met | `SecureSessionTest.rightCodeJoinsAndReceivesWrongCodeFailsAndReceivesNothing` (null and wrong code give `WRONG_PASSPHRASE`, colliding tag gives `TIMEOUT`, C's inbox is empty) |
| S-R11.4 16-bit key tag in beacons | met | `SessionManager` beacon `keyTag = cipher?.keyTag`; `PassphraseCipherTest.keyTagIsStableAndDependsOnTheKey`; `SecureSessionTest` asserts `info.keyTag` equals `PassphraseCipher("tide").keyTag` |
| S-R13.6 sound check per profile | met (pure part; device path not run on the phone, apps do not call it, as the cut list allows) | `SoundCheck.kt`, `SonoLinkAndroid.soundCheck`; `SoundCheckTest` (decoded at gain 0.2 with peak > 0.6, noise / other frame / other profile / truncated probe not ok, recommendation order) |
| K-R5.1 code: only matching key tag, else protected group | met | `GroupPolicy.compatible`, `GroupCoordinator(passphrase)`; `GroupCoordinatorTest.groupCodesKeepGroupsApart` (seeds 1-3, both in a protected group) |
| K-R5.2 no code ignores protected groups | met | `GroupCoordinatorTest.aPhoneWithoutCodeIgnoresProtectedGroups` |
| K-R5.3 changing the code re-forms the group | met | `ClipSettings.needsNewLink` includes `groupCode`; `ClipPresenterTest` |
| K-R5.4 codes "a", "a", "b" give two groups | met | `GroupCoordinatorTest.groupCodesKeepGroupsApart` (A+B `InGroup(protected)`, Chloe `Alone(protected)`) |
| K-R4.1 confirmation for sensitive text only without a code | met | `ShareController.plan` (`sensitive && !hasCode`), `ClipViewModel.share` passes `hasCode`; `ShareControllerTest.sensitiveTextInAGroupWithCodeNeedsNoConfirmationAndArrives` (protected group, `confirm == null`, delivered and flagged sensitive) |
| K-R6.1 share every copy: foreground only, non-sensitive, no confirmation, estimate < 60 s | met (policy tested; view-model wiring checked only on paper, R-7.4, R-7.5) | `AutoSharePolicy.decide`, `MAX_ESTIMATE_MS = 60_000`; `AutoSharePolicyTest.skipRules` (59,999 ms shared, 60,000 ms skipped, own write, sensitive, baseline), `resetSetsANewBaseline`; listener registered in `onResume` and removed in `onPause`, focus check in `MainActivity` |
| K-R7.3 settings hold the code and "Share every copy" | met | `ClipSettingsStore` keys `group_code`, `share_every_copy`; `toString()` hides the code (`ClipPresenterTest`) |
