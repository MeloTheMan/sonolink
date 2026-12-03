# Review: phase 2 (Modem)
Verdict: PASS WITH FINDINGS

## Scope (tasks, requirements, files read)

- Tasks: S2, S3, S4, S5, S6, S7 of `.kiro/specs/sonolink-sdk/tasks.md` (all ticked), with the notes under S3
  (5 % hard flips vs soft channel) and S5 (no reverberation fallback, max noise correlation 0.33).
- Requirements: S-R2.1-2.4, S-R3.1-3.5, S-R4.1-4.8, S-R5.1-5.4, S-R6.1-6.3, S-R6.5
  (`.kiro/specs/sonolink-sdk/requirements.md`); design §3.1-3.4 and §4 including the uncommitted diff
  (in-band definition, header interleaving, sync implementation note, `SimulatedAudioMedium(clock, ...)`).
- Main code read in full: `dsp/Fft.kt`, `dsp/Goertzel.kt`, `dsp/Chirp.kt`, `fec/Convolutional.kt`, `fec/Crc.kt`,
  `fec/Interleaver.kt`, `fec/Scrambler.kt`, `phy/Profile.kt`, `phy/FrameFormat.kt`, `phy/FrameCoding.kt`,
  `phy/FrameModulator.kt`, `phy/SymbolDemapper.kt`, `phy/SyncDetector.kt`, `phy/FrameDemodulator.kt`,
  `phy/StreamingReceiver.kt`, `phy/EnergyDetector.kt`, `radio/Radio.kt`, `radio/RadioTypes.kt`,
  `radio/ModemRadio.kt`, `sim/SimulatedAudioMedium.kt`, `util/SonoLogger.kt`. Skimmed: `dsp/Windows.kt`.
- Tests read in full: `ViterbiTest`, `FrameModulatorTest`, `FrameDemodulatorTest`, `Channel` (test helper),
  `StreamingReceiverTest`, `ModemRadioSimTest`. Skimmed: `FftTest`, `GoertzelTest`, `ChirpTest`, `CrcTest`,
  `ScramblerTest`, `InterleaverTest`.
- Convention grep over the phase packages (`Dispatchers`, `currentTimeMillis`, `nanoTime`, `Thread.sleep`,
  global `Random`, `!!`, `runBlocking`, `println`): only hit is a KDoc mention of `Dispatchers.Default` in
  `ModemRadio.kt:31`. No compiler warnings on `:sonolink-core:compileKotlin --rerun-tasks`.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat --offline :sonolink-core:test --rerun-tasks` | BUILD SUCCESSFUL, 48 tests, 0 failures, 0 skipped | 92 s wall (compile included); test execution about 7.4 s, `FrameDemodulatorTest` 3.8 s, `ModemRadioSimTest` 1.6 s |
| `.\gradlew.bat --offline :sonolink-core:compileKotlin --rerun-tasks` | no `w:` warnings | - |
| Reviewer probe (jshell against `build/classes`, not committed): Viterbi with exactly 5 % hard flips, 40-byte blocks, 200 seeds | 173/200 decoded | < 5 s |
| Reviewer probe (jshell): `StreamingReceiver` with frames of 160, 87, 160 bytes in 25 s of noise, random chunks 1..5000 | 3/3 frames, bytes correct, 0 header failures | < 5 s |

Printed figure: `60 s noise: 0 false sync peaks; max correlation over 10 s = 0.3298641` (threshold 0.40).

## Findings

- [ ] R-2.1 [major, non-blocking] S-R3.3 `.kiro/specs/sonolink-sdk/requirements.md:63`: the requirement still says
  "5 % of coded bits are flipped" (hard flips) at 99 %, while `ViterbiTest.kt:28-48` checks a Gaussian soft channel
  with 5 % sign errors and a separate test checks 2 % hard flips. The builder's claim holds: an independent probe
  gives 173/200 at 5 % hard flips, and Hamming-metric Viterbi is already ML for that channel, so the text is
  unachievable as written. The soft-channel reading matches what the demodulator feeds the decoder and is the more
  relevant check. However, the requirement and the test now disagree, and the deviation is recorded only in
  `tasks.md:34`. Fix: reword S-R3.3 in requirements.md (soft channel with 5 % sign errors ≥ 99 %, plus hard flips
  at 2 % ≥ 99 %) and cite the note, so the phase-end requirement table is honest.
- [ ] R-2.2 [minor, non-blocking] S-R6.2 `ModemRadioSimTest.kt:53-67`: with only two nodes, both radios drop every
  frame that starts inside their own transmission, so both `received` lists are empty and the `all { ... }`
  assertions pass vacuously. The test would also pass if reception were broken. Fix: assert both lists are empty
  (the half-duplex outcome), and add a third node C that hears A and B and asserts it emits no frame whose bytes
  differ from `fa` or `fb`. The modem has no body CRC, so a corrupted collision body is filtered only by the
  packet CRC-16 of S8.
- [ ] R-2.3 [minor, non-blocking] S-R5.4 `StreamingReceiverTest.kt:47,51`: gaps are drawn in 0.2-1.8 s (the
  requirement says 0.2-2 s), and frame lengths are 4..20 bytes only. No suite test streams a frame longer than the
  2.7 s ring (`StreamingReceiver.kt` `RING = 1 shl 17`), although 87-byte fragments (3.7 s) are the SonoClip case.
  The reviewer probe shows 160- and 87-byte frames decode correctly, so this is a coverage gap, not a bug. Fix: use
  `1.8 * rate` → `0.2 * rate + nextDouble() * 1.8 * rate` and include one 87- or 160-byte frame in the layout.
- [ ] R-2.4 [minor, non-blocking] S-R5.3 `StreamingReceiverTest.kt:92`: the energy test uses a tone roughly 30 dB
  above the floor, so the 8 dB threshold value is not exercised. Fix: add a pair of in-band tones at about 5 dB
  (expect idle) and about 11 dB (expect busy) over the measured floor.
- [ ] R-2.5 [minor, non-blocking] S-R5.3 `EnergyDetector.kt:42-53`: busy blocks are pushed into the 100-block floor
  history. During a long undecodable signal (more than about 1 s, for example a collision of two 3.7 s fragments),
  the median floor rises to the signal level and energy-busy turns off mid-frame. The code follows design §3.4 as
  written. Fix (design first): keep busy blocks out of the floor history, or freeze the floor while busy.
- [ ] R-2.6 [minor, non-blocking] S-R5.3 `SyncDetector.kt:113`: energy blocks are delivered only when stage A runs
  (every 3,584 samples, about 75 ms), plus the FIR delay. Energy-busy therefore lags the air by up to about 80 ms,
  which matters for carrier sense in S10. Fix: document the latency in design §3.4, or account for it in the MAC
  backoff.
- [ ] R-2.7 [minor, non-blocking] S-R4.7 `FrameDemodulator.kt:95`: a body decode returning `null` is reported as
  `HeaderFailed`, although the header CRC passed. The path is unreachable today (it fires only on a size mismatch),
  but the label would mislead diagnostics. Fix: return `Truncated` or a dedicated `BodyFailed`.
- [ ] R-2.8 [minor, non-blocking] steering dsp "in-band SNR" `Channel.kt:29`: noise is calibrated over a 2,000 Hz
  band, while design §3.1 now defines in-band as first tone − 125 Hz to last tone + 125 Hz (2,187.5 Hz). The tests
  are about 0.4 dB harder than stated, so this is conservative. Fix: derive the bandwidth from
  `profile.bandHighHz - profile.bandLowHz`, or note the 2 kHz convention in the helper KDoc.
- [ ] R-2.9 [minor, non-blocking] explicitApi KDoc `Fft.kt:12-13`: the thread-safety sentence is garbled ("not
  thread-safe only in the sense that ..."). `FrameDemodulator.profile` and `syncThreshold`, and
  `DemodResult.Truncated.length`, have no KDoc. Fix: reword the sentence and add one-line KDoc to those properties.

No blocking findings. All tests are green, and every requirement of the phase demo is met on the waveform
simulator: noise, echo and Doppler survive.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| S-R2.1 FFT/IFFT radix-2 up to 16384 | met | `FftTest` (sizes 2..16384, inverse, naive DFT, Parseval, non-power-of-two rejected) |
| S-R2.2 tone at exact bin ≥ 99 % in bin + mirror | met | `FftTest.toneAtExactBinPutsEnergyInThatBinAndItsMirror` |
| S-R2.3 Goertzel within 1 % of FFT | met | `GoertzelTest.matchesFftBinEnergyWithinOnePercent` |
| S-R2.4 linear chirp with raised-cosine edges | met | `ChirpTest`, `Chirp.kt` (Tukey taper) |
| S-R3.1 CRC-8 0x07 / CRC-16 CCITT-FALSE check values | met | `CrcTest.standardCheckValues` |
| S-R3.2 K=7 171/133 encoder, soft Viterbi | met | `Convolutional.kt`, `ViterbiTest.cleanRoundTrip` |
| S-R3.3 5 % flips, ≥ 99 % of 200 × 40 B | partial (met on the soft channel; hard-flip text unachievable, 173/200 measured; requirement text not amended) | `ViterbiTest.fivePercentRandomFlipsOver200Seeds`, `twoPercentHardFlipsOver200Seeds`; R-2.1 |
| S-R3.4 interleaver inverse, scrambler self-inverse | met | `InterleaverTest`, `ScramblerTest` |
| S-R3.5 16-bit erasure burst after interleaving | met | `ViterbiTest.sixteenBitErasureBurstAfterInterleaving` (20 seeds) |
| S-R4.1 1..160 B → chirp + header + body | met | `FrameModulatorTest.lengthEqualsTheAirtimeFormula`, `outOfRangeLengthsAreRejected` |
| S-R4.2 two profiles and their bands | met | `FrameModulatorTest.profileBands`, `cleanRoundTripForBothProfiles` |
| S-R4.3 ≥ 95 % in band, peak ≤ output level | met | `FrameModulatorTest.energyStaysInBandForBothProfiles`, `peakDoesNotExceedOutputLevel` |
| S-R4.4 exact airtime before modulating | met | `FrameFormat.airtimeSamples/airtimeMs`, asserted against the formula and 861/1501 ms |
| S-R4.5 random offset, 10 dB in-band SNR | met | `FrameDemodulatorTest.randomOffsetWithNoiseAt10DbInBandSnr` (20 seeds) |
| S-R4.6 5 % amplitude, fractional delay, echo ≤ 30 ms, ±15 Hz | met | `FrameDemodulatorTest.attenuatedToFivePercent`, `fractionalDelay`, `echoTaps`, `frequencyShiftOfFifteenHz` |
| S-R4.7 bad header CRC → failed detection | met | `FrameDemodulatorTest.corruptedHeaderGivesFailedDetection` |
| S-R4.8 60 s of noise → no frame | met | `FrameDemodulatorTest.sixtySecondsOfNoiseGiveNoFrame` (max correlation 0.33) |
| S-R5.1 any chunk size, each frame once | met | `StreamingReceiverTest.tenFramesInThirtySecondsOfNoiseWithRandomChunks` (chunks 1..5000) |
| S-R5.2 busy from header until frame end | met | `StreamingReceiverTest.busyFromHeaderDecodeUntilFrameEnd` |
| S-R5.3 energy 8 dB above floor → busy | partial (threshold value not exercised) | `StreamingReceiverTest.energyBusyOnALoudInBandTone`, `ModemRadioSimTest.channelIsBusyAtTheListenerAndIdleAtTheTransmitter`; R-2.4, R-2.5 |
| S-R5.4 10 frames, gaps 0.2-2 s, 30 s noise | met (gaps drawn up to 1.8 s) | `StreamingReceiverTest.tenFramesInThirtySecondsOfNoiseWithRandomChunks`; R-2.3 |
| S-R6.1 `AudioIo` and `Radio` interfaces | met | `radio/Radio.kt` |
| S-R6.2 `ModemRadio` ignores frames heard while transmitting | met (collision assertion vacuous) | `ModemRadioSimTest.threeFramesReachBAndNoneEchoBackToA`, `simultaneousTransmissionsProduceNoWrongFrame`; R-2.2 |
| S-R6.3 waveform medium: per-link delay, gain, noise, virtual time | met | `sim/SimulatedAudioMedium.kt`, all `ModemRadioSimTest` cases under `runTest` |
| S-R6.5 same seed → same losses and timing | met (audio medium; frame medium is S8+) | `ModemRadioSimTest.sameSeedGivesTheSameResult` |

## Resolution (builder, before the phase 2 commit)

- R-2.1: S-R3.3 reworded in requirements.md (soft channel 5 %, hard flips 2 %), matching ViterbiTest.
- R-2.2: the collision test has a third node C that hears A 16 dB louder than B; C must capture A's frame and
  nothing else. Equal-power collisions at a third node can surface a corrupted body; the packet CRC-16 (S8)
  rejects it (documented in the test).
- R-2.3: gaps now 0.2 to 2.0 s; new test streams a 160-byte frame (longer than the ring buffer) in random chunks.
- R-2.4: new test checks the 8 dB energy threshold (+4 dB tone idle, +12 dB tone busy).
- R-2.7: a failed body decode now returns Truncated instead of HeaderFailed.
- R-2.9: Fft KDoc fixed; @property docs added on FrameModulator, FrameDemodulator, StreamingReceiver.
- Not changed: R-2.5 (floor follows design §3.4; length-based busy covers decoded frames), R-2.6 (about 80 ms
  energy-busy latency, acceptable against the 180 ms DIFS), R-2.8 (tests follow the steering's 2 kHz SNR rule).
