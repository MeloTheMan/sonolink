---
inclusion: fileMatch
fileMatchPattern: ["sonolink-core/src/*/kotlin/dev/sonolink/core/dsp/**", "sonolink-core/src/*/kotlin/dev/sonolink/core/fec/**", "sonolink-core/src/*/kotlin/dev/sonolink/core/phy/**", "sonolink-core/src/*/kotlin/dev/sonolink/core/radio/**", "sonolink-core/src/*/kotlin/dev/sonolink/core/sim/**"]
---

# DSP, coding and modem (`dsp`, `fec`, `phy`, `radio`, `sim`)

The numbers are in `.kiro/specs/sonolink-sdk/design.md` §3 (physical layer) and §4 (radio, simulated media).
Read those sections before changing a modem file. Do not change the numbers in code only: change the design first.

## Invariants to keep

- 48 kHz mono float in [-1, 1]. Symbol 960 samples (768 tone + 192 guard), bins of 62.5 Hz, 32 tones from b0
  (284 ultrasonic, 64 audible). Any change of these numbers changes `airtimeSamples()` and every test using it.
- `FrameModulator` output: peak equals the output level, chirp at full level, each of the two tones at level / 2.
  Keep at least 95 % of the energy in band (raised-cosine ramps on every tone edge).
- Soft bits: positive means bit 1, clipped to ±8, scaled by the noise estimate. Viterbi takes the same sign
  convention. A sign mix-up shows as 100 % header CRC failures on clean input.
- Encoders and decoders are pure functions of their input. No allocation per sample in the hot loops of the
  streaming receiver; reuse buffers (the phone runs this on `Dispatchers.Default` in real time).
- `decode()` / demodulation return `null` or a failure value on bad input; never throw on received samples.

## Tests

- Every DSP or modem test uses a fixed seed and prints it in the assertion message when it loops over seeds.
- SNR in tests is in-band SNR (signal power over noise power within the 2 kHz band), not full-band SNR.
- A modem test must stay fast: build waveforms once per test, keep 60 s noise runs to one per class.
- For diagnosis use the skill `acoustic-debugging` (SNR, sync peak, bins, channel simulator knobs).
