# Tasks: SonoClip

Global order across specs: see `../ROADMAP.md`. Each task ends with its build/test command green, then its box is
ticked. Estimates are agent hours.

- [x] K1. Module and release build (0.2 h)
  - `sonoclip`: Android app (`dev.sonolink.sonoclip`, minSdk 26, target 36), Compose + Material 3, `MainActivity`
    with an empty Main screen, theme, app name "SonoClip", depends on `sonolink-android`. Release build type: R8 on,
    resource shrinking on, debug signing config. Manifest: `RECORD_AUDIO` only.
  - Smoke unit test.
  - Done when: `.\gradlew.bat :sonoclip:testDebugUnitTest :sonoclip:assembleRelease` passes and
    `sonoclip-release.apk` exists.
  - _Requirements: K-R7.4–7.5_

- [x] K2. Clip message codec (0.3 h)
  - `domain`: `ClipCodec`, `ClipPayload`, limits, compression choice, inflate guard; `History` (20 entries, masking).
  - Tests `ClipCodecTest`, `HistoryTest`.
  - Done when: `:sonoclip:testDebugUnitTest` passes.
  - _Requirements: K-R2.4, 2.8, 3.3, 4.3–4.4_

- [x] K3. Group policy and coordinator (0.6 h)
  - `domain`: `GroupPolicy`, `GroupCoordinator`, `GroupStatus`.
  - Tests `GroupPolicyTest`; `GroupCoordinatorTest` on `SimulatedRoom` (sequential and simultaneous start of 3
    phones → one group within 90 s simulated; join failure recovery).
  - Done when: `:sonoclip:testDebugUnitTest` passes.
  - _Requirements: K-R1.1–1.5_
  - Note: K-R1.2 deviation. A lone phone moves to a group with more members, or as many members and a lower session
    id; age is not used for the move (design §3 explains the deadlock found with ages). Measured: one group of 3
    after 26 to 60 s simulated (seeds 1-6, sequential and simultaneous).

- [x] K4. Share and receive pipeline (0.5 h)
  - `domain`: `ShareController` (plan, confirm reasons, start, cancel, progress, result with failed names), receive
    collector producing `ReceivedClip`, restart on session change.
  - Tests `ShareControllerTest` (refuse and confirm reasons, 2,000-byte text to 2 phones at 5 % loss, cancel,
    failed recipient names).
  - Done when: `:sonoclip:testDebugUnitTest` passes.
  - _Requirements: K-R2.1–2.7, 3.1–3.2, 4.1_

- [x] K5. App UI and Android integration (0.8 h)
  - `clipboard`: `AndroidClipboard` (read with sensitive flag, write with flag on API 33+).
  - `ui`: `ClipViewModel`, Main screen (status, Share button, estimate, confirmation dialog, progress + Cancel,
    result snackbar, history with Copy), Settings screen (name, replace clipboard, profile), permission card,
    lifecycle restart of the group check, link rebuild when settings change.
  - Done when: `:sonoclip:testDebugUnitTest :sonoclip:assembleRelease` passes.
  - _Requirements: K-R1.4, 2.1–2.7, 3.2, 4.2, 4.5, 7.1–7.3, 5.3 (name and profile part)_
  - Note: no group-code field and no lock icon (K6, optional, needs S15). The estimate is shown in the confirmation
    dialog and next to the progress bar, not before a short share starts. The pure texts live in `ClipPresenter`
    (`ClipPresenterTest`); the Android parts (clipboard, ViewModel, screens) are checked on the phone only.

- [x] K6. Group code (optional, 0.3 h, cut group 1, needs S15)
  - Note: `GroupCoordinator(passphrase = code)` derives the policy's key tag itself (`keyTagOf`); `GroupStatus.Alone`
    carries `protected`. The code is kept in the app's private `SharedPreferences` (excluded from backups) and
    hidden from `toString()`. The lock is a 🔒 glyph with a content description (no icon library). Measured
    (`groupCodesKeepGroupsApart`, seeds 1-3): the two "a" phones group after 13.5 to 34 s, "b" stays alone.
    `ShareControllerTest.sensitiveTextInAGroupWithCodeNeedsNoConfirmationAndArrives` also runs a protected share.
  - Code field in Settings; `GroupPolicy` key-tag compatibility; protected group creation; confirmation for
    sensitive text only when no code; lock icon.
  - Tests: `GroupCoordinatorTest` codes "a", "a", "b" → two groups; `ShareControllerTest` sensitive with code needs
    no confirmation.
  - Done when: `:sonoclip:testDebugUnitTest :sonoclip:assembleRelease` passes.
  - _Requirements: K-R5.1–5.4, 4.1_

- [x] K7. Share every copy (optional, 0.3 h, cut group 2)
  - Note: Android 10+ gives clipboard access only to the app with the focus, so a copy made in another app is seen
    when SonoClip regains the focus (`onWindowFocusChanged`), and copies made while SonoClip is on screen (split
    screen, its own text fields) through the listener. The first look after start or after turning the setting on
    is a baseline and is not shared, so opening the app never sends an old clip. `AutoSharePolicy` keeps only
    fingerprints (length, hash) of texts. Checked on the JVM only (`AutoSharePolicyTest`, `ClipPresenterTest`).
    Known limit (review R-7.4): a copy made while a share is running or while the phone is alone is skipped
    silently and not retried; Share clipboard still sends it.
  - Setting "Share every copy"; primary-clip listener while resumed; skips own writes, sensitive clips and long
    texts.
  - Tests: pure `AutoSharePolicy` (skip rules) on the JVM.
  - Done when: `:sonoclip:testDebugUnitTest :sonoclip:assembleRelease` passes.
  - _Requirements: K-R6.1_
