# Review: phase 5 (SonoClip)
Verdict: PASS WITH FINDINGS

## Scope (tasks, requirements, files read)

- Tasks: K2, K3, K4, K5 (`.kiro/specs/sonoclip/tasks.md`, all ticked, with builder notes under K3 and K5).
  K6 and K7 are optional (phase 7) and out of scope.
- Requirements: K-R1.1-1.5, K-R2.1-2.8, K-R3.1-3.3, K-R4.1-4.5, K-R5.3 (name and profile part), K-R7.1-7.3.
  K-R7.4-7.5 re-checked because the phase demo is the app.
- Specs: `requirements.md`, `design.md` (§2-§7, including the uncommitted §3 amendment), `tasks.md`, ROADMAP phase table.
- Main code read in full: `domain/ClipCodec.kt`, `History.kt`, `GroupPolicy.kt`, `GroupCoordinator.kt`,
  `ShareController.kt`, `ClipReceiver.kt`; `clipboard/AndroidClipboard.kt`; `settings/ClipSettings.kt`;
  `ui/ClipViewModel.kt`, `ClipPresenter.kt`, `MainScreen.kt`, `SettingsScreen.kt`; `MainActivity.kt`;
  `src/main/AndroidManifest.xml`.
- Tests read in full: `ClipCodecTest`, `HistoryTest`, `GroupPolicyTest`, `GroupCoordinatorTest`,
  `ShareControllerTest`, `ClipPresenterTest`.
- SDK surface checked: `core/api/Session.kt`, `core/api/SonoLink.kt` (create/join/estimate), `core/util/Ids.kt`.
- Convention scan of `sonoclip/src/main`: no `Log.*`, `println` or `!!`; no `android.*` import under `domain/`;
  `Dispatchers.Default` only in `ClipViewModel.onCleared` (app code, allowed). `toString()` of `ClipPayload`,
  `HistoryEntry`, `ReceivedClip`, `ClipRead`, `SharePlan.Ready` never prints the text.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat --offline :sonoclip:testDebugUnitTest --rerun` | BUILD SUCCESSFUL, 35 tests, 0 failures, 0 skipped | 9.4 s wall |
| `.\gradlew.bat --offline :sonoclip:assembleRelease` | BUILD SUCCESSFUL, `sonoclip-release.apk` 1,301,399 B | 17 s wall |

Per class: `ClipCodecTest` 9 (0.23 s), `GroupCoordinatorTest` 5 (2.0 s, seeds 1-6 sequential and simultaneous),
`GroupPolicyTest` 6, `HistoryTest` 2, `ShareControllerTest` 6 (0.65 s), `ClipPresenterTest` 6, `SonoClipSmokeTest` 1.
Merged release manifest: `RECORD_AUDIO` plus the AndroidX `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`; no `INTERNET`.
No device check of SonoClip exists yet (`.kiro/specs/DEVICE_FEEDBACK.md` has no SonoClip run; `docs/MANUAL_TESTS.md`
does not exist yet), so the clipboard adapter, permission card and lifecycle paths are unverified on a phone.

## Findings

- [ ] R-5.1 [major] K-R2.5 `sonoclip/src/main/kotlin/dev/sonolink/sonoclip/ui/ClipViewModel.kt:172`: a share with an
  estimate under 60 s and no sensitive flag starts immediately; the estimate first appears in the progress line
  after sending has begun, while K-R2.5 says "BEFORE sending THE app SHALL show the estimated duration". The deviation
  is only noted under K5 in `tasks.md`; `requirements.md:65` and design §6 ("estimate line") still require it. Fix:
  either amend K-R2.5 in `requirements.md` (estimate shown when sending starts, confirmation above 60 s) with the
  reason, or show the estimate in the snackbar or a line before calling `start(plan)`.
- [ ] R-5.2 [minor] K-R1.2 `.kiro/specs/sonoclip/requirements.md:47` vs
  `sonoclip/src/main/kotlin/dev/sonolink/sonoclip/domain/GroupPolicy.kt:77`: the lone-phone move uses members then
  lower session id, not "as many members and is older". The design §3 and the K3 note explain why (age skew deadlock)
  and the tests cover the new rule (`GroupPolicyTest.twoLoneGroupsNeverBothMove`), but the requirement text was not
  updated. Fix: reword K-R1.2 to "as many members and a lower session id".
- [ ] R-5.3 [minor] K-R3.3 `sonoclip/src/main/kotlin/dev/sonolink/sonoclip/domain/ClipReceiver.kt:42`: the ignore path
  for undecodable messages is covered only at codec level; no test sends a bad clip message through a session and
  checks that history stays empty and nothing is emitted. Fix: add one case to `ShareControllerTest` that
  `broadcast`s `byteArrayOf(2, 0, 65)` and asserts the receivers' history is empty.
- [ ] R-5.4 [minor] K-R7.1 `sonoclip/src/main/kotlin/dev/sonolink/sonoclip/MainActivity.kt:124`: after the user denies
  the permission twice (Android 11+), "Allow microphone" relaunches a request that the system answers at once with
  "denied", so the button does nothing visible. Fix: when `shouldShowRequestPermissionRationale` is false after a
  denial, open the app's settings page (`ACTION_APPLICATION_DETAILS_SETTINGS`) instead.
- [ ] R-5.5 [minor] K-R4.2, K-R7.1-7.2 (no file): the Android-only paths (sensitive flag written via
  `PersistableBundle`, clipboard read on tap, permission card, coordinator restart on `ON_START`) have no device
  evidence yet, as the K5 note says. Fix: run `sonolink-device-tester` on SonoClip with two phones before the phase 5
  commit, or record that it is deferred.

No blocker: every test is green, the release APK builds, and the group, share and receive pipeline meets the phase
demo ("SonoClip groups and shares text") on the simulator.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| K-R1.1 listen 6 s + 0-3 s, best group or create | met | `GroupCoordinator.kt` `run()`; `GroupPolicyTest.initialChoicePrefersMembersThenAgeThenLowerId`; `GroupCoordinatorTest` |
| K-R1.2 re-check 5 s / 20 s, move when alone | met (rule amended in design only, R-5.2) | `GroupPolicyTest.recheckIntervals`, `aloneMovesOnlyToAGroupRankedAbove`, `twoLoneGroupsNeverBothMove`, `groupsOfTwoOrMoreNeverMove` |
| K-R1.3 failed join creates own group, retries | met | `GroupCoordinatorTest.failedJoinCreatesOwnGroupThenMergesLater` |
| K-R1.4 status looking / alone / names | met | `GroupCoordinator.status`; `ClipPresenterTest.statusTexts`; `GroupCoordinatorTest` sequential asserts other names |
| K-R1.5 3 phones, sequential and simultaneous, one group within 90 s | met | `GroupCoordinatorTest.threePhonesOpenedOneAfterAnother…`, `threePhonesOpenedTogether…` (seeds 1-6, 90 s limit) |
| K-R2.1 read primary clip, broadcast | met (device unverified) | `AndroidClipboard.readText`; `ClipViewModel.shareClipboard`; `ShareControllerTest` |
| K-R2.2 "Nothing to share" | met | `ShareControllerTest.refuseReasons`; `ClipPresenterTest.refuseTextsGiveTheLimit` |
| K-R2.3 "No other phone in the group" | met | `ShareControllerTest.refuseReasons` (no group and alone in group) |
| K-R2.4 10,000 chars / 2,048 bytes, message with limit | met | `ClipCodecTest.limitsAreEnforced`; `ShareControllerTest.refuseReasons`; `ClipPresenterTest` ("10,000 characters", "2,048 bytes") |
| K-R2.5 estimate before sending, confirm above 60 s | partial (R-5.1) | `ShareControllerTest.confirmReasonsAndEstimate` (SDK estimate, LONG_TRANSFER above 60 s); short shares show it only once started |
| K-R2.6 progress bar, Cancel stops | met | `ShareControllerTest.cancelStopsTheSend` (no partial delivery, next share works); `MainScreen.kt` progress + Cancel |
| K-R2.7 "Sent to all" or failed names | met | `ShareControllerTest.failedRecipientsAreNamed`; `ClipPresenterTest.resultsAndReceivedTexts` |
| K-R2.8 Deflate when smaller, flag | met | `ClipCodecTest.longRepetitiveTextIsCompressed`, `compressionIsChosenOnlyWhenSmaller` |
| K-R3.1 history with sender and time | met | `ClipReceiver.kt`; `ShareControllerTest.twoThousandByteTextReachesTwoPhonesAtFivePercentLoss` (text, sender) |
| K-R3.2 replace clipboard (default on) | met (device unverified) | `ClipViewModel.onReceived`; `ClipSettingsStore.load` default true |
| K-R3.3 ignore unknown version / bad Deflate | met at codec level (R-5.3) | `ClipCodecTest.badVersionReservedFlagsAndTruncationAreRejected`, `corruptDeflateIsRejected`, `inflateBombIsStopped` |
| K-R4.1 confirm sensitive without code | met | `ShareControllerTest.confirmReasonsAndEstimate` (with and without code) |
| K-R4.2 sensitive flag sent, `EXTRA_IS_SENSITIVE` set | met (device unverified, R-5.5) | `ClipCodecTest.sensitiveFlagRoundTrips`; `ShareControllerTest.failedRecipientsAreNamed` (receiver entry sensitive); `AndroidClipboard.write` |
| K-R4.3 masked history, Copy still works | met | `HistoryTest.sensitiveTextIsMaskedButKept`; `ClipViewModel.copy` uses `entry.text` |
| K-R4.4 20 entries, memory only | met | `HistoryTest.keepsTheLastTwentyNewestFirst`; no persistence code; `allowBackup=false` |
| K-R4.5 never log clipboard | met | no `Log`/`println` in `sonoclip/src/main`; text-free `toString()` overrides |
| K-R5.3 (name, profile) leave and regroup | met (device unverified) | `ClipSettings.needsNewLink`; `ClipPresenterTest.settingsNamesAndRebuildRule`; `ClipViewModel.updateSettings` |
| K-R7.1 permission explanation and ask again | partial (R-5.4) | `MainScreen.PermissionCard`; `MainActivity` launcher |
| K-R7.2 pause on background, regroup on return | met (device unverified) | `ClipViewModel.onForeground/onBackground`; `GroupCoordinatorTest.stoppedCoordinatorKeepsItsGroupAndRestarts` |
| K-R7.3 settings in SharedPreferences | met for the non-optional fields | `ClipSettingsStore` (name, replace, profile); code and "Share every copy" belong to K6/K7 |
| K-R7.4 release APK, R8, debug key | met | `:sonoclip:assembleRelease` green |
| K-R7.5 RECORD_AUDIO, no INTERNET | met | merged release manifest |

## Fixes applied by the builder (2026-12-03)
- R-5.1: K-R2.5 amended in requirements.md (estimate in the confirmation dialog over 60 s, next to the progress bar otherwise); design §6 updated.
- R-5.2: K-R1.2 text updated to "as many members and a lower session id".
- R-5.3: `ShareControllerTest.receiverIgnoresBadClipMessages` sends bad clip messages through a session.
- R-5.4: "Allow microphone" opens the app's system settings once the system no longer shows the permission dialog.
- R-5.5: device run requested from sonolink-device-tester (see DEVICE_FEEDBACK.md).
