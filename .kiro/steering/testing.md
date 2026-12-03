---
inclusion: always
---

# Testing

Complements `tech.md` (commands, definition of done) and `structure.md` (test layout).

- Every task ends with its named tests plus all earlier tests of the touched modules green. Run the narrowest
  command first (`./gradlew :sonolink-core:test --tests '*.ViterbiTest'`), the module next, `check` at phase end.
- Coroutine code is tested with `runTest` and virtual time: no real sleeps, no `Dispatchers.*` in core, timeouts
  through `withTimeout` in virtual time. A protocol test that takes more than a few seconds of wall time is doing
  real waiting somewhere.
- Seeds are fixed. A test that loops over seeds puts the failing seed in its assertion message.
- Codec tests: a round trip for every type plus malformed input (truncated, wrong type byte, wrong CRC) that
  returns `null` or a failure value without throwing.
- Never weaken an assertion, raise a tolerance or add `@Ignore` to get green. If a spec threshold cannot be met,
  take the documented fallback (ROADMAP checkpoints) and note it under the task in `tasks.md`.
- `*E2eTest` classes stay under 60 s each. Print timing figures the ROADMAP asks for (mean time per move in
  `NetGameTest`).

## Kiro automation around tests

- The Stop gate of `sonolink-builder` runs the unit tests of the modules changed in the run when the agent tries to
  finish; failures come back as a new turn (at most 3 times in a row). Log: `.kiro/logs/stop-gate-last.log`.
- Saving a `*.kt` file prints the related test command (workspace hook `related-tests`).
- Phase reviews: subagent `sonolink-reviewer` writes `.kiro/reviews/phase-<n>.md`. Real-phone checks: subagent
  `sonolink-device-tester` writes `.kiro/specs/DEVICE_FEEDBACK.md`.
