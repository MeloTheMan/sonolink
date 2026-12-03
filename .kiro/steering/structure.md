---
inclusion: always
---

# Project structure

## Modules

```
SonoLink-Kiroween/
├── settings.gradle.kts            # includes the five modules below
├── build.gradle.kts               # plugin declarations only (apply false)
├── gradle.properties
├── gradle/libs.versions.toml      # every version and library alias
├── gradle/wrapper/                # wrapper jar + properties
├── gradlew, gradlew.bat
├── sonolink-core/                 # Kotlin/JVM library: the SDK core, no Android
├── sonolink-android/              # Android library: audio I/O, lifecycle, factory; exposes core as `api`
├── check-engine/                  # Kotlin/JVM library: Check rules, bots, replicated multiplayer game
├── check-games/                   # Android app: Check Games
├── sonoclip/                      # Android app: SonoClip
├── docs/                          # PROTOCOL.md, MANUAL_TESTS.md (written in the final tasks)
└── README.md                      # written in the final task
```

Dependency direction (never the reverse):

```
check-games ──► check-engine ──► sonolink-core
     └────────► sonolink-android ──► sonolink-core
sonoclip ─────► sonolink-android ──► sonolink-core
```

`check-engine` depends on `sonolink-core` only for the `Session` API and the simulated medium used in its tests.

## Packages

| Module | Root package | Sub-packages |
|---|---|---|
| `sonolink-core` | `dev.sonolink.core` | `dsp` (FFT, chirp, tones), `fec` (CRC, scrambler, interleaver, convolutional/Viterbi), `phy` (profiles, modulator, demodulator, streaming receiver), `radio` (`Radio`, `AudioIo`, `ModemRadio`), `sim` (simulated audio and frame media), `packet`, `mac` (channel access), `transport`, `session` (discovery, membership), `security`, `api` (public facade: `SonoLink`, `Session`, config, events), `util` (`Clock`, byte helpers) |
| `sonolink-android` | `dev.sonolink.android` | `audio` (`AndroidAudioIo`), root (`SonoLinkAndroid` factory, lifecycle binding, volume helper) |
| `check-engine` | `dev.sonolink.check` | `cards`, `rules`, `bots`, `log` (move codec, replicated log), `net` (messages, `NetGame`) |
| `check-games` | `dev.sonolink.checkgames` | `ui` (screens, components, theme), `practice`, `multiplayer`, `settings` |
| `sonoclip` | `dev.sonolink.sonoclip` | `domain` (pure Kotlin: message codec, group policy, share controller), `ui`, `settings`, `clipboard` (Android clipboard adapter) |

Application ids: `dev.sonolink.checkgames`, `dev.sonolink.sonoclip`.

## Source layout

- Main code in `src/main/kotlin`, JVM tests in `src/test/kotlin`, mirroring the main package of the class under test.
- Test class names end in `Test` (`ViterbiTest`, `CheckRulesDoublingTest`). Slow end-to-end tests end in `E2eTest`
  and stay under 60 s each on the dev machine.
- Shared test helpers of `sonolink-core` that other modules need (simulated medium builders) live in main code under
  `dev.sonolink.core.sim`, so `check-engine` and `sonoclip` tests can use them without test fixtures plumbing.
- In apps, anything with logic (presenters, policies, codecs) is plain Kotlin with no `android.*` import, so it is
  covered by `testDebugUnitTest`. Composables and Android adapters stay thin.

## Specs and planning

- `.kiro/specs/ROADMAP.md`: global task order across the three specs and the cut list.
- `.kiro/specs/<spec>/requirements.md`, `design.md`, `tasks.md` for `sonolink-sdk`, `check-games`, `sonoclip`.
- Task ids are prefixed per spec: `S` (SDK), `C` (Check Games), `K` (SonoClip). Requirements are referenced as
  `<spec-prefix>-R<n>.<m>`, for example `S-R3.2`.
- Never edit `.kiro/agents` or `.kiro/settings`.
