# Roadmap

Budget: about 18 agent hours, deadline **2026-12-04 14:00 PT**. Task ids: `S` = `sonolink-sdk`, `C` = `check-games`,
`K` = `sonoclip`. Work strictly in this order; a task starts only when the previous one is green and ticked.

## Global order

| Phase | Tasks | Hours | Cumulative | Demo at the end of the phase |
|---|---|---|---|---|
| 0. Scaffolding | S1, C1, K1 | 1.0 | 1.0 | Both release APKs build (empty screens). |
| 1. Check offline | C2, C3, C4, C5, C6, C7 | 3.1 | 4.1 | **Check Games practice mode** against bots, release APK. |
| 2. Modem | S2, S3, S4, S5, S6, S7 | 3.7 | 7.8 | Frames survive noise, echo and Doppler on the waveform simulator (tests). |
| 3. Protocol | S8, S9, S10, S11, S12, S13, S16 | 4.0 | 11.8 | Sessions and reliable broadcast on the frame simulator; full stack on real waveforms (`SonoLinkE2eTest`). |
| 4. Check by sound | S14, C8, C9, C10 | 2.6 | 14.4 | **Check Games multiplayer** over sound, simulated games of 2–4 players identical. |
| 5. SonoClip | K2, K3, K4, K5 | 2.2 | 16.6 | **SonoClip** groups and shares text. |
| 6. Finish | C11, S18 | 0.8 | 17.4 | Rules screen, docs, `check assembleRelease` green. |
| 7. Optional | S15 + K6, K7, S17 | 1.6 | 19.0 | Group code, share every copy, sound check. Only if ahead of budget. |

Phase 1 comes before the modem so that a playable app exists after about 4 hours, whatever happens to the acoustic
work. The SDK's riskiest parts (S5 demodulator, S11 transport) then get phases 2 and 3 with nothing else in flight.

## Checkpoints and fallbacks

- **After S5**: if the 10 dB SNR or echo tests still fail after the reverberation fallback, keep the frame format and
  double the symbol length (1,920 samples, 31.25 Hz bins) for both profiles. Halves the rate, keeps every layer above.
- **After S11**: if broadcast to 3 at 10 % loss is not reliable, cap sessions at 4 members and raise `maxRounds` to 8
  before touching the design.
- **After phase 4**: record the mean time per move printed by `NetGameTest`. Above 10 s at 4 players, cap multiplayer
  at 3 players (cut item 6).
- **Feature freeze** when about 2 hours of budget remain: finish the current task, then go straight to S18.

## Cut list (first to cut at the top)

1. **S17** sound check. Apps simply offer the profile choice.
2. **K7** share every copy.
3. **S15 + K6** security and group code. SonoClip groups by app tag only; the sensitive-text confirmation always
   applies.
4. **C11 variant switches**. Defaults only; `START` still carries the variants byte. Keep the How to play screen.
5. **Audible profile in the apps' settings** (the SDK keeps both profiles and their tests).
6. **Check multiplayer size**: cap at 2–3 players, and drop host hand-over (C-R7.7): the game ends if the host leaves.
7. **SonoClip long texts**: limit to one burst (8 fragments, about 440 bytes encoded) and drop the long-transfer
   confirmation.

Never cut: the simulated acoustic channel, the modem and codec tests, the Check rules tests, practice mode, and a
release APK per app.

## Rules of the road

- After each task: build, run the task's tests and all earlier tests of the touched modules, fix everything, tick the
  box in the spec's `tasks.md`.
- If a task overruns its estimate by more than 50 %, stop adding scope inside it: meet its tests with the simplest
  correct code, note the shortcut in the task, and move on.
- At the end of each phase (all tasks ticked, tests green, review done), commit it: `git add -A` and `git commit -m "Phase <n>: <name> (<task ids>)"`; never push, amend, rebase or use `--no-verify`. No changes under `.kiro/agents` or `.kiro/settings`.
