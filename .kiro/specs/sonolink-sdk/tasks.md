# Tasks: SonoLink SDK

Global order across specs: see `../ROADMAP.md`. Each task ends with its build/test command green, then its box is
ticked. Estimates are agent hours. Tasks are listed by layer; the execution order is the ROADMAP's (it runs S16
right after S13, before S14, and treats S15 and S17 as optional).

- [x] S1. Build scaffolding (0.5 h)
  - Note: `local.properties` held `sdk.dir=E\:\Android\Sdk`, which Java properties parse as `E:AndroidSdk`;
    rewritten as `sdk.dir=E\:\\Android\\Sdk`. Library versions pinned to those in the local Gradle cache.
  - Copy `gradle-wrapper.jar`, `gradlew`, `gradlew.bat` from `D:/Sonolink`; write `gradle-wrapper.properties`
    (Gradle 9.3.1 all), `settings.gradle.kts`, root `build.gradle.kts` (plugins `apply false`),
    `gradle.properties` (`org.gradle.jvmargs`, `android.useAndroidX=true`), `gradle/libs.versions.toml`.
  - `sonolink-core`: Kotlin/JVM, `explicitApi()`, JVM target 17, coroutines, JUnit 4 + kotlin-test + coroutines-test.
  - `sonolink-android`: Android library (namespace `dev.sonolink.android`, compileSdk 36, minSdk 26), `api(project(":sonolink-core"))`.
  - `util`: `Clock`, `Address`/`SessionId` value classes, big-endian byte helpers; one smoke test per module.
  - Done when: `.\gradlew.bat :sonolink-core:test :sonolink-android:testDebugUnitTest :sonolink-android:assembleRelease` passes.
  - _Requirements: S-R1.1–1.4_

- [x] S2. DSP primitives (0.4 h)
  - `dsp`: radix-2 complex FFT/IFFT (in place, precomputed twiddles), Goertzel bin energy, raised-cosine ramps and
    Tukey window, linear chirp generator.
  - Tests `FftTest` (tone in one bin, IFFT(FFT(x)) = x, Parseval), `GoertzelTest` (matches FFT within 1 %),
    `ChirpTest` (length, peak level, energy in band).
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R2.1–2.4_

- [x] S3. Error detection and correction (0.6 h)
  - `fec`: CRC-8 (0x07), CRC-16/CCITT-FALSE, PN9 scrambler, symbol-spread interleaver, K=7 convolutional encoder,
    soft-decision Viterbi decoder, Gray code helpers.
  - Tests `CrcTest` (check values), `ScramblerTest`, `InterleaverTest` (inverse), `ViterbiTest` (clean, 5 % random
    flips over 200 seeds ≥ 99 % success, 16-bit erasure burst after interleaving).
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R3.1–3.5_
  - Note: 5 % *hard* flips (full-confidence wrong bits at random positions) cannot reach 99 % with any decoder of
    this K = 7 code (ML decoding gives about 90 %, measured 180/200). `ViterbiTest` checks S-R3.3 on the soft
    channel the decoder sees: Gaussian soft values with 5 % wrong signs (measured flip rate asserted in
    4.5–5.5 %), ≥ 198/200 blocks. A second test checks 2 % hard flips at ≥ 198/200.

- [x] S4. Profiles and frame modulator (0.4 h)
  - `phy`: `Profile` (`ULTRASONIC_ROBUST`, `AUDIBLE_ROBUST`), `FrameFormat` (symbol layout, `airtimeSamples(len)`,
    `airtimeMs(len)`), `FrameModulator` (bytes → float waveform, design §3.1–3.2).
  - Tests `FrameModulatorTest`: length equals the airtime formula for lengths 1, 16, 160; peak ≤ output level;
    ≥ 95 % energy in band for both profiles; lengths 0 and 161 rejected.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R4.1–4.4_

- [x] S5. Frame demodulator on a buffer (0.9 h)
  - `phy`: `SyncDetector` (FFT matched filter, in-band normalization), `FrameDemodulator` (energies, noise estimate,
    soft bits, header CRC-8, body decode). Works on a complete buffer.
  - Tests `FrameDemodulatorTest`: clean round trip for 1/32/160 bytes and both profiles; random offset with white
    noise at 10 dB in-band SNR (20 seeds); 5 % amplitude; fractional delay; echo taps (5–30 ms, gain ≤ 0.5);
    ±15 Hz shift; corrupted header gives a failed detection; 60 s of noise gives no frame.
  - If the echo case fails, implement the reverberation fallback of design §3.3 step 6.
  - Done when: `:sonolink-core:test` passes in under 60 s.
  - _Requirements: S-R4.5–4.8_
  - Note: all echo cases pass without the reverberation fallback, so it is not implemented. Max noise-only sync
    correlation measured 0.33 (threshold 0.40); the test class runs in about 4 s.

- [x] S6. Streaming receiver and channel activity (0.7 h)
  - `phy`: `StreamingReceiver` (ring buffer, search/header/body states, `RxFrame`, length-based busy) and
    `EnergyDetector` (20 ms blocks, median floor, 8 dB threshold), publishing `ChannelState`.
  - Tests `StreamingReceiverTest`: 10 frames with random gaps in 30 s of noise, chunk sizes random in 1..5000,
    all decoded once, no extras; busy published from header decode until frame end; energy busy on a loud tone.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R5.1–5.4_

- [x] S7. Radio, ModemRadio and the waveform-level simulated medium (0.7 h)
  - `radio`: `AudioIo`, `Radio`, `RxFrame`, `ChannelState`, `ModemRadio` (own-transmission suppression).
  - `sim`: `SimulatedAudioMedium` + `SimulatedAudioIo` (virtual-time chunks, link gain/delay, self path, noise).
  - Tests `ModemRadioSimTest` (`runTest`): A transmits 3 frames, B receives all 3 and A receives none of its own;
    two nodes transmitting at once produce no wrong frame; same seed gives the same result.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R6.1–6.3, 6.5_

- [x] S8. Packet codec (0.3 h)
  - Note: `MEMBERS` also carries `flags(1: open) capacity(1)` (design §5 updated) so that any member can close the
    session and a new advertiser knows the capacity. The fragment payload codec of §7.1 (`FragmentPayload`) lives
    in `packet` with the other codecs and is covered by `PacketCodecTest`.
  - `packet`: `PacketType`, `PacketFlags` (incl. `ackSlots`), `Packet`, `PacketCodec.encode/decode` with CRC-16;
    payload codecs for `BEACON`, `JOIN_REQUEST`, `JOIN_REJECT`, `MEMBERS`, `HEARTBEAT`, `ACK`.
  - Tests `PacketCodecTest`: round trips; a flipped bit anywhere is rejected; 10,000 random byte arrays never throw.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R7.1–7.3_

- [x] S9. Frame-level simulated medium (0.4 h)
  - `sim`: `SimulatedFrameMedium` and `SimRadio` (airtime from `FrameFormat`, latency, per-link loss, audibility,
    half-duplex, collisions, seeded).
  - Tests `SimulatedFrameMediumTest`: delivery with airtime + latency timing; loss rate within ±3 % over 2,000
    frames; overlapping frames lost at the receiver that hears both; transmitter hears nothing while on air;
    inaudible link never delivers; same seed gives the same trace.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R6.4–6.5_

- [x] S10. Channel access (0.4 h)
  - Note: slot raised from 60 to 150 ms (longer than the 120 ms sense delay of the medium) and an interrupted
    countdown resumes with `[0, 2·cw)` extra slots (design §6 updated with measurements). With the design's
    first numbers only 51 % of frames were collision-free. The test aggregates 10 seeds (288/300 measured).
  - Note (phase 3 review): extra slots bounded by `cwMin` (not the doubled `cw`), after a member-list resend was
    measured at 139 s with them scaled. Per-seed floor 18/30 also asserted; worst seed 20/30.
  - `mac`: `ChannelAccess` (single transmitter coroutine, priorities `RESPONSE`/`BURST`/`NORMAL`, DIFS, frozen
    backoff, contention window doubling and reset, `reserve(untilMs)`).
  - Tests `ChannelAccessTest` on `SimulatedFrameMedium`: a NORMAL frame waits for idle + DIFS; backoff freezes while
    busy; a reservation delays NORMAL but not RESPONSE; 3 nodes × 10 frames started together: ≥ 80 % of frames
    collision-free on first try (raw MAC, no retries).
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R8.1–8.3_

- [x] S11. Reliable transport (1.1 h)
  - Note: later rounds resend only what a recipient with a known bitmap misses; when only silent recipients
    remain the sender probes with one fragment instead of resending the whole window, and it stops waiting once
    every ACK is in (design §7.2 updated, estimate formula too). Measured: 2,000 B to 3 at 10 % loss 207 s
    (239 s with whole-window resends); estimates within +18 % at 0 % loss. No ROADMAP fallback needed.
  - `transport`: fragmenting/reassembly, windows of 8, bursts, recipient list on the ACK-requesting frame, ranked
    ACK slots, bitmap merge, probe round, max rounds, `DeliveryReport`, dedup LRU with re-ACK, 60 s expiry,
    cancellation, progress, `estimateMs`, reservation calls into `ChannelAccess`, unreliable datagrams.
  - Tests `TransportTest` (virtual time, frame-level sim): unicast 10 bytes at 0 % loss; broadcast to 3 at 10 %
    loss; 2,000 bytes to 3 recipients at 10 % loss all delivered; unreachable recipient reported failed while others
    succeed; duplicate not delivered twice; cancel stops transmission; progress is monotonic and ends at 1.0;
    3 nodes broadcasting at the same instant all deliver (S-R8.4); estimate within ±40 % of measured time at 0 % loss.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R7.4, 8.4, 9.1–9.9_

- [x] S12. Discovery and sessions (0.9 h)
  - Note: a joiner addresses the advertiser of the latest beacon on every retry, and any member answers a join
    addressed to it (a beacon can predate an advertiser change). Frames that defer to another device before their
    countdown get the same extra backoff slots as a resumed countdown: two NORMAL frames waiting for the same
    reservation end otherwise collided (seen as join timeouts). Design §6 and §8 updated. `MEMBERS` diffs emit
    `MemberLeft(REMOVED)`. Passphrases are rejected until S15 (`WRONG_PASSPHRASE` / `IllegalArgumentException`).
  - `session`: `SessionManager` (addresses, beacons, discovered sessions with expiry and app-tag filter, create,
    join with retries, reject reasons, MEMBERS versioning, advertiser rule, heartbeats with hash, 60 s liveness,
    leave, open/close, session-id filtering).
  - Tests `SessionManagerTest`: discovery within 15 s; join of 2 devices one after another; member lists equal on
    all devices; capacity reached gives `FULL`; closed gives `CLOSED`; no answer gives `TIMEOUT`; silent member
    removed after 60 s; leave removes at once; advertiser leaves and the next one keeps beaconing; two sessions in
    the same room do not mix; a different app tag is not discovered.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R10.1–10.9_

- [x] S13. Public API facade (0.5 h)
  - Note: `SonoLink` takes an optional `SonoLogger`; `SonoEvent.SessionLost` carries the session id;
    `SimulatedRoom.device(name, appTag)` returns a stopped `SonoLink` and `radioOf(device)` its `SimRadio`.
  - `api`: `SonoLink`, `Session`, `SonoLinkConfig`, `Timing`, `SessionOptions`, `SessionInfo`, `Member`,
    `IncomingMessage`, `DeliveryReport`, `broadcastUnreliable`, `JoinResult`, `SonoEvent`, `LinkState`; wiring of all layers; KDoc.
  - `sim`: `SimulatedRoom` helper building N `SonoLink` instances on one `SimulatedFrameMedium` (used by
    `check-engine` and `sonoclip` tests).
  - Tests `SonoLinkApiTest`: 3 devices create/join/broadcast/send/leave through the public API only; events emitted;
    pause stops reception and resume restores it.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R12.1–12.4_

- [x] S14. Android audio layer and factory (0.5 h)
  - Note: `create` runs the protocol and the demodulator each on `Dispatchers.Default.limitedParallelism(1)`
    (two separate scopes), so core state stays single-threaded while the modem has its own thread budget.
    Pure helpers: `Pcm`, `CaptureSource.choose`, `AudioBuffers`, `VolumeRatio`. `dispose(link)` unbinds a link
    from the process lifecycle. Device checks of S-R13.2/13.4 (permission, background pause) not run yet: the
    test phone was locked during the phase 4 run (`DEVICE_FEEDBACK.md`, run 2026-12-03 04:39).
  - `sonolink-android`: `AndroidAudioIo`, audio source choice, PCM helpers, `SonoLinkAndroid.create`, permission
    check, `ProcessLifecycleOwner` pause/resume, `mediaVolumeRatio`, logger bridge. Manifest declares
    `RECORD_AUDIO` only.
  - Tests `PcmTest`, `AudioSourceChoiceTest` (JVM).
  - Done when: `:sonolink-android:testDebugUnitTest :sonolink-android:assembleRelease` passes.
  - _Requirements: S-R13.1–13.5_

- [x] S15. Security (optional, 0.6 h, cut group 1 with K6)
  - Note: sealing sits in `Transport` (outbound, through a `cipherFor(sessionId)` lookup) and in
    `SessionManager.onFrame` (inbound, before liveness and dispatch); packets that fail to open still reserve their
    ACK slots. An empty passphrase counts as none; joining an unprotected session with a code gives
    `WRONG_PASSPHRASE`. `estimateSendMs` adds the 10 sealing bytes per frame in a protected session.
    `SessionOptions.toString()` hides the passphrase. `docs/PROTOCOL.md` §6 updated (S18 note is superseded).
  - `security`: `SessionCipher` interface, `PassphraseCipher` (PBKDF2, AES-CTR, truncated HMAC, key tag); sealing
    in the packet path for the types of design §5; beacon key tag; `WRONG_PASSPHRASE` from key-tag mismatch.
  - Tests `PassphraseCipherTest` (round trip, tampered header/nonce/ciphertext/tag rejected, different passphrase
    rejected, key tag stable), `SecureSessionTest` (protected session: right code joins and receives; wrong code
    fails and receives nothing; unprotected members of the same room see nothing in clear).
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R11.1–11.4_

- [x] S16. Waveform end-to-end test (0.4 h)
  - Note: no timing constant needed a change on real waveforms. Measured (seed 16): B joined at 6.4 s, C at
    12.0 s, broadcast and unicast done at 30 s virtual, 3.6 s wall; seeds 17–21 also pass with no dropped ACK.
  - `SonoLinkE2eTest`: 3 nodes, `ModemRadio` on `SimulatedAudioMedium` with noise and per-link gains; node B and C
    join A's session; A broadcasts 40 bytes; both receive; C sends to B, B receives. Under 60 s wall time.
  - Fix any timing constant that only shows up with real waveforms (e.g. ACK slot vs. decode delay) in `Timing`.
  - Done when: `:sonolink-core:test` passes.
  - _Requirements: S-R14.1_

- [x] S17. Sound check (optional, 0.4 h, cut first)
  - Note: the check opens its own `AndroidAudioIo` per profile (300 ms lead, 16-byte probe, 500 ms tail) and decodes
    the capture with `FrameDemodulator`; it must run while no link is running. Pure part `SoundCheck` (probe,
    `evaluate`, `SoundCheckReport.recommended`) covered by `SoundCheckTest`. Neither app calls it yet (the apps keep
    the plain profile choice, as in the cut list); not run on the phone.
  - `SonoLinkAndroid.soundCheck(context)`: per profile, play a known frame and decode it from the own microphone;
    `SoundCheckReport(profile → ok, peak correlation)`. Pure decision logic unit-tested.
  - Done when: `:sonolink-android:testDebugUnitTest :sonolink-android:assembleRelease` passes.
  - _Requirements: S-R13.6_

- [x] S18. SDK documentation and final checks (0.4 h)
  - Note: `docs/PROTOCOL.md` documents security as designed but not built (S15 cut). Merged release manifests of
    both apps list `RECORD_AUDIO` only (plus the AndroidX dynamic-receiver signature permission), no `INTERNET`.
    `check assembleRelease` green: 292 unit tests, both release APKs built.
  - `docs/PROTOCOL.md` (frame, packet, MAC, transport, sessions, security, limits), `docs/MANUAL_TESTS.md`
    (on-device checklist for both apps), `README.md` (what, modules, build, SDK usage snippet, apps, limits).
  - Verify merged manifests of both apps contain no `INTERNET` permission.
  - Done when: `.\gradlew.bat check assembleRelease` passes and both release APKs exist.
  - _Requirements: product success criteria 3–4_
