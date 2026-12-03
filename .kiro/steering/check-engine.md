---
inclusion: fileMatch
fileMatchPattern: ["check-engine/**/*.kt", "check-games/src/*/kotlin/dev/sonolink/checkgames/practice/**", "check-games/src/*/kotlin/dev/sonolink/checkgames/multiplayer/**"]
---

# Check engine

- `check-games/design.md` §3.3 is the authoritative rule text; the skill `check-rules` is a quick reference with
  the edge cases that tests must cover. When the code and §3.3 disagree, §3.3 wins.
- `CheckRules` is pure: `apply()` returns a new `GameState`, no clock, no I/O, no `kotlin.random.Random`. Shuffles use
  `SplitMix64` so every phone computes the same deck from the same seed.
- After every `apply()` / `applyOut()` in tests, assert the 54-card invariant.
- Multiplayer state is a pure function of (seed, variants, player order, move log). A desync between phones is a
  bug in determinism first, in transport second: compare the log hash chains before looking at the radio.
