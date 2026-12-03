---
inclusion: always
---

# Tech stack and conventions

## Toolchain

| Item | Version / value | Notes |
|---|---|---|
| Host | Windows 10, PowerShell or Git Bash | Use `.\gradlew.bat` (PowerShell) or `./gradlew` (Git Bash). |
| JDK running Gradle | JDK 24 (on PATH) | No toolchain auto-provisioning. Bytecode target is set explicitly to 17. |
| Gradle | 9.3.1 via the wrapper | `gradle-wrapper.jar`, `gradlew`, `gradlew.bat` copied from `D:/Sonolink`; `gradle-wrapper.properties` written by us (`gradle-9.3.1-all.zip`, already in the local cache). |
| Android Gradle Plugin | 9.1.0 | Already in the local Gradle cache. AGP 9 has built-in Kotlin: do **not** apply `org.jetbrains.kotlin.android` in Android modules. |
| Kotlin | 2.2.21 | `org.jetbrains.kotlin.jvm` for pure modules, `org.jetbrains.kotlin.plugin.compose` for apps. |
| Android SDK | `E:\Android\Sdk`, compileSdk 36, targetSdk 36, minSdk 26 | Build tools 36.0.0. `local.properties` already exists and is git-ignored. |
| Coroutines | kotlinx-coroutines 1.10.2 (core, android, test) | |
| UI | Jetpack Compose, BOM 2025.12.01, Material 3, `activity-compose` | No Navigation library: a small sealed `Screen` state in each app. |
| Tests | JUnit 4.13.2, `kotlin-test-junit`, `kotlinx-coroutines-test` | Same framework in JVM and Android unit tests. |

All versions live in `gradle/libs.versions.toml`. If a pinned version fails to resolve or is incompatible, change
it there, record the reason in a comment, and keep the rest of the build untouched. Fallback if AGP 9 built-in Kotlin
misbehaves: set `android.builtInKotlin=false` in `gradle.properties` and apply `org.jetbrains.kotlin.android`.

## Dependencies policy

- `sonolink-core` and `check-engine`: Kotlin stdlib and `kotlinx-coroutines-core` only. `javax.crypto` and
  `java.util.zip` from the JDK are allowed (both exist on Android).
- `sonolink-android`: core + `androidx.core`, `androidx.lifecycle:lifecycle-process`.
- Apps: Compose, `activity-compose`, `lifecycle-viewmodel-compose`, `lifecycle-runtime-compose`. Settings in
  `SharedPreferences`. No DI framework, no Room, no DataStore, no networking library.
- Adding any other dependency needs a one-line justification in `libs.versions.toml`.

## Commands

```powershell
.\gradlew.bat :sonolink-core:test                 # SDK core: DSP, codecs, protocol on the simulated channel
.\gradlew.bat :check-engine:test                  # Check rules, bots, replicated game over the simulated channel
.\gradlew.bat :sonolink-android:testDebugUnitTest
.\gradlew.bat :check-games:testDebugUnitTest :sonoclip:testDebugUnitTest
.\gradlew.bat assembleRelease                     # both release APKs
.\gradlew.bat check assembleRelease               # everything before ticking the last task of a phase
```

Release APKs: `check-games/build/outputs/apk/release/check-games-release.apk` and
`sonoclip/build/outputs/apk/release/sonoclip-release.apk`. Release builds use R8 (`isMinifyEnabled = true`,
`isShrinkResources = true`) and are signed with the debug signing config.

## Definition of done for a task

1. The code compiles with no new warnings that matter (unused code, unchecked casts are fixed, not suppressed).
2. The tests named in the task exist and pass, together with all earlier tests of the touched modules.
3. If the task touches an app or `sonolink-android`, `assembleRelease` for that app passes.
4. The task checkbox in its `tasks.md` is ticked. Nothing is committed or pushed.

## Kotlin conventions

- Kotlin official code style, 4-space indent, max line length 120. English everywhere (identifiers, comments, docs, UI).
- `sonolink-core` uses `explicitApi()`: every public declaration is deliberate and has KDoc.
- Prefer immutable data classes, `sealed interface` for message and event types, `@JvmInline value class` for
  addresses and ids. No `!!` outside tests.
- Binary formats: big-endian, explicit byte offsets, a `encode()`/`decode()` pair per type, and a round-trip test.
  `decode()` returns `null` (or a sealed failure) on malformed input; it never throws on untrusted bytes.
- Errors: expected failures are values (`DeliveryReport`, `JoinResult`); exceptions only for programmer errors and
  missing permissions.

## Concurrency and time (important for testability)

- Core code never references `Dispatchers.*`, `System.currentTimeMillis()`, `Thread.sleep()` or global `Random`.
  It receives a `CoroutineScope`, a `Clock` (monotonic milliseconds) and a seeded `kotlin.random.Random`.
- All waiting uses `delay()` or flow suspension, so `runTest` virtual time drives the whole protocol in tests.
- Signal processing is CPU work: in tests it runs on the test dispatcher (instant in virtual time); on Android the
  audio layer runs capture on a dedicated thread and demodulation on `Dispatchers.Default`.
- Shared mutable state in the protocol is confined to a single coroutine (actor style) or guarded by a `Mutex`.

## Determinism

- Game state is a pure function of (seed, variants, player order, move log). Card shuffles use our own SplitMix64
  generator, never `kotlin.random.Random`, so every device computes the same deck.
- Tests use fixed seeds. A test that loops over seeds prints the failing seed.

## Android specifics

- Permissions: `RECORD_AUDIO` only. Merged manifests must not contain `INTERNET`; a task checks this.
- Audio: 48 kHz mono. Capture source `UNPROCESSED` when supported, otherwise `VOICE_RECOGNITION`. Playback with
  `USAGE_MEDIA`. The SDK pauses audio when the process goes to the background and resumes it on return.
- No instrumented tests are required (no device is guaranteed during development). Manual on-device checks are
  listed in `docs/MANUAL_TESTS.md`.

## Security

- Optional passphrase per session: PBKDF2-HMAC-SHA256 key derivation, AES-128-CTR plus truncated HMAC-SHA256.
- Never log passphrases, keys or clipboard contents. Clipboard text is never persisted to disk.
