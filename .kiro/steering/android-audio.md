---
inclusion: fileMatch
fileMatchPattern: ["sonolink-android/**/*.kt", "sonolink-android/**/AndroidManifest.xml", "check-games/src/main/**/AndroidManifest.xml", "sonoclip/src/main/**/AndroidManifest.xml"]
---

# Android audio layer (`sonolink-android`)

Design: `sonolink-sdk/design.md` §11. This file adds the device facts that tests on the JVM cannot show.

- Capture: `AudioRecord`, 48,000 Hz, mono, PCM 16-bit, 960-sample reads on a dedicated thread. Source
  `UNPROCESSED` only when `AudioManager.getProperty(PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"`, else
  `VOICE_RECOGNITION`. Never `MIC` or `VOICE_COMMUNICATION`: their echo cancelling and noise suppression remove
  the 18 kHz band.
- Buffer size: at least `max(getMinBufferSize() * 2, 9600 * 2 bytes)`; a read loop that falls behind drops samples
  and shows as sync loss in bursts.
- Playback: `AudioTrack` with `USAGE_MEDIA`, `CONTENT_TYPE_SONIFICATION` or `MUSIC`, `MODE_STREAM`, kept open while
  running. `play()` returns when the playback head has passed the last sample (`playbackHeadPosition`), not when
  `write()` returns.
- Never call `AudioManager.setStreamVolume` or change ringer modes (product principle 2). Use
  `mediaVolumeRatio()` to suggest "turn the volume up".
- Lifecycle: `ProcessLifecycleOwner` `ON_STOP` stops capture and playback (the microphone indicator must go off),
  `ON_START` resumes. Release `AudioRecord`/`AudioTrack` in `stop()`; Android 12 keeps the privacy dot on otherwise.
- `RECORD_AUDIO` is the only runtime permission; `start()` throws `SecurityException` when it is missing. Merged
  manifests must not contain `INTERNET` (`bash .kiro/hooks/scripts/release-check.sh` checks it).
- Logging: tag `SonoLink`, frame-level events at `Log.d` (start, sync peak, CRC result), never payload bytes,
  clipboard text or passphrases.
- Keep logic in pure helpers (PCM conversion, audio source choice) so `testDebugUnitTest` covers it; the device
  checks are in the skill `android-device-test` and in `docs/MANUAL_TESTS.md`.
- Test phone: Samsung Galaxy A21s (Android 12, adb serial `R58NB4DTY4L`). Its speaker rolls off above about
  19 kHz, so the top tones of `ULTRASONIC_ROBUST` arrive 10 to 20 dB weaker than the bottom ones.
