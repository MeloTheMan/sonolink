---
name: acoustic-debugging
description: How to diagnose SonoLink modem and link failures (no frame detected, header CRC failures, body decode errors, lost ACKs) from the simulated acoustic channel or a real phone - SNR, chirp sync peak, profile bands and bins, echo, Doppler, channel-busy and self-hearing. Use when a phy/radio/sim test fails or frames do not get through on a device.
---

# Acoustic debugging

Reference numbers (`sonolink-sdk/design.md` §3): 48 kHz, symbol 960 samples = 768 tone + 192 guard, bins of
62.5 Hz, 32 tones from bin b0. `ULTRASONIC_ROBUST` b0 = 284 (17,750 to 19,687.5 Hz), `AUDIBLE_ROBUST` b0 = 64
(4,000 to 5,937.5 Hz). Sync chirp 2,048 samples + 384 silent, threshold 0.40. Header 6 symbols. Body
`ceil((16 L + 12) / 8)` symbols. Airtime `2048 + 384 + 6·960 + body·960 + 480` samples.

## 1. Locate the failing stage first

Walk the receive chain in order and stop at the first stage that fails. Fixing a later stage is wasted work.

| Stage | Symptom | Measure | Usual causes |
|---|---|---|---|
| Signal present | nothing detected, energy detector idle | in-band RMS vs out-of-band RMS of the capture | wrong profile, gain 0 on a sim link, speaker volume, mic source with noise suppression |
| Sync | no `RxFrame`, no header attempt | peak of the normalized correlation (expect > 0.7 clean, 0.40 threshold) | chirp template mismatch (band, taper, length), normalization over full band instead of in-band, sample-rate mismatch |
| Timing | header CRC fails on clean input | offset between found peak and true start (sim knows it) | peak taken at chirp start vs end, the 384-sample gap forgotten, off-by-one in symbol windows |
| Tones | header CRC fails at moderate SNR | argmax bin per symbol vs transmitted tone | window not on the 768 tone samples, Goertzel bin index off by b0, Gray map inverted |
| Soft bits | Viterbi output random | sign of soft bits for known bits | sign convention (positive = 1) mixed up, noise estimate 0 (division), clipping missing |
| Body | header OK, body fails | count of bit errors before Viterbi (re-encode the decoded payload) | interleaver inverse wrong, scrambler seed, tail bits, padding to multiple of 8 |
| MAC / transport | frames decode, deliveries fail | channel state timeline, own-transmission drop window | busy never clears, self-hearing not suppressed (150 ms), ACK sent during another frame |

## 2. Quick measurements (write a throwaway test or a `main` in `src/test`)

- **In-band SNR**: FFT the noise-only part and the frame part; sum power over bins b0..b0+31 at 768-point
  resolution. `SNR_dB = 10 log10((P_frame - P_noise) / P_noise)`. The spec target is 10 dB in-band.
- **Sync peak**: print the maximum normalized correlation and its index for the buffer; also print it for a
  noise-only buffer (must stay well under 0.40). A clean loopback below 0.9 means the template or the
  normalization is wrong, not the channel.
- **Tone map**: for each symbol print `argmax` of the 32 Goertzel energies per group and the ratio
  max / second max. Ratios under 2 at high SNR point to window misalignment or echo.
- **Bit error rate before Viterbi**: re-encode the expected payload and compare hard decisions. Viterbi K=7 at
  rate 1/2 fixes isolated errors up to a few %; bursts need the interleaver.
- Dump a waveform for listening or plotting: write 16-bit PCM WAV (44-byte header, little-endian) under
  `build/tmp/`, never in `src`.

## 3. Simulated channel knobs (`dev.sonolink.core.sim`)

- `SimulatedAudioMedium(sampleRate, noiseRms, seed)`; `link(a, b, gain, delayMs)` (default gain 0.3, delay 2 ms,
  self-path 1.0). Raise `noiseRms` step by step to find the SNR cliff; the same seed reproduces a failure.
- Impairments in modem tests: attenuation (5 %), fractional delay (resample by linear or windowed-sinc
  interpolation), echo taps 5 to 30 ms at gain up to 0.5, frequency shift ±15 Hz (multiply by a complex
  exponential via the analytic signal, or resample by (1 ± 15/18,700)).
- `SimulatedFrameMedium(seed, defaultLoss, latencyMs = 120)`: `setLoss(a, b, p)`, `setAudible(a, b, false)` for
  hidden nodes. Use it to separate protocol bugs from modem bugs: if the protocol fails here, the modem is
  innocent.

## 4. Known failure patterns

- **Echo** (room reverberation, 5 to 30 ms): energy of the previous symbol leaks into the next tone window. The
  192-sample guard covers 4 ms only. Fix order: reverberation fallback of design §3.3 step 6, then the ROADMAP
  checkpoint (symbol length 1,920 samples, 31.25 Hz bins).
- **Frequency offset**: ±15 Hz is a quarter bin; worse means a sample-rate mismatch (44.1 vs 48 kHz) on a device.
- **Clipping**: output level above 0.5 on a phone speaker distorts and spreads energy out of band. Keep 0.5.
- **Ultrasonic roll-off on phones**: the Galaxy A21s speaker and mic lose 10 to 20 dB above about 19 kHz, so
  the top tones of group B are weak. Check per-bin received energy on a device capture before blaming the code.
  `AUDIBLE_ROBUST` on the same phones isolates hardware roll-off from bugs.
- **Mic processing**: `MIC` or `VOICE_COMMUNICATION` sources suppress noise and remove near-ultrasonic tones.
  Use `UNPROCESSED`, else `VOICE_RECOGNITION`.
- **Self-hearing**: a node decodes its own frame or marks the channel busy during its own transmission; check the
  150 ms suppression window in `ModemRadio`.
- **Real-time overrun on Android**: demodulation slower than capture shows as bursts of lost frames after a few
  seconds; log the receiver backlog (samples waiting) every second at `Log.d`.

## 5. On a real phone

Use the skill `android-device-test` for adb. Capture `adb logcat -s SonoLink` while one phone transmits; look for
sync peaks under 0.40 (signal too weak or wrong profile) vs CRC failures after sync (alignment or echo). Try
`AUDIBLE_ROBUST` first: if it works and ultrasonic does not, the problem is acoustic, not logic.
