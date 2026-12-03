# How Kiro builds SonoLink

SonoLink (an SDK that links phones by near-ultrasonic sound, plus Check Games and SonoClip) was written by Kiro
agents from specs, with no human edits to the code. This page lists every Kiro feature the repository uses, where
it lives and what it does.

| Feature | Where | What it does here |
|---|---|---|
| Steering, always included | `.kiro/steering/product.md`, `tech.md`, `structure.md`, `testing.md` | Product principles, toolchain and conventions, module layout, test rules. Loaded in every session. |
| Steering, conditional (`fileMatch`) | `.kiro/steering/dsp.md`, `android-audio.md`, `check-engine.md` | Modem invariants for `dsp`/`fec`/`phy`/`radio`/`sim`; device facts for the Android audio layer; determinism rules for the Check engine. Kiro loads each one only when matching files are in play. |
| Specs | `.kiro/specs/{sonolink-sdk,check-games,sonoclip}/` (`requirements.md`, `design.md`, `tasks.md`) and `.kiro/specs/ROADMAP.md` | EARS requirements, design, and ticked task lists (prefixes S, C, K). The ROADMAP sets the order of work across the three specs, the checkpoints and the cut list. |
| Custom agent | `.kiro/agents/sonolink-builder.json` | Sole author of the code. It works through the ROADMAP task by task: build, test, fix, tick. At the end of each phase it runs the reviewer (and the device tester if an app changed), then commits the phase as `Phase <n>: <name> (<task ids>)`; it never pushes. |
| Subagents | `.kiro/agents/sonolink-reviewer.json`, `sonolink-device-tester.json` | The builder invokes them (`subagent/<name>` tools and a `subagent` allow rule). The reviewer checks a phase against its requirements, runs the tests and writes `.kiro/reviews/phase-<n>.md`; it can write only there. The device tester installs the APKs on a Samsung Galaxy A21s over adb, takes screenshots and logcat, and writes `.kiro/specs/DEVICE_FEEDBACK.md`, which the builder reads at its next start. |
| Agent hooks (inline, V3) | `hooks` in the three agent files; scripts in `.kiro/hooks/scripts/` | See the hooks table below. |
| Workspace hooks (`version: v1`) | `.kiro/hooks/related-tests.json`, `progress-log.json`, `release-check.json` | Shared by Kiro IDE and CLI. See the hooks table below. |
| Skills | `.kiro/skills/android-device-test`, `acoustic-debugging`, `check-rules` | Loaded on demand (`skill://` resources of all three agents): adb recipes and the device check list; how to diagnose a modem failure stage by stage; a quick reference of the Check rules with the edge cases tests must cover. |
| Permissions | `permissions.rules` in each agent | The builder cannot write `.kiro/agents`, `.kiro/settings` or `.git`. The reviewer writes only reviews. The device tester writes only device feedback and run artifacts, and the destructive adb commands are denied. |
| Headless orchestration | `kiro-cli chat --v3 --no-interactive --trust-all-tools --trust-workspace --agent sonolink-builder --model claude-opus-5.5 "Implementation, phase <n> ..."` | A driver script runs one non-interactive session per ROADMAP phase. In each session the hooks add context at the start, guard every tool call and gate the end of the session on green tests. |

## Hooks

| Hook | Trigger | Script | Effect |
|---|---|---|---|
| progress-summary | SessionStart (builder) | `session-start.sh` → `progress.sh` | Marks the start of the run, resets the Stop gate counter, and injects ticked/total tasks per spec, the next unticked task in ROADMAP order, open device feedback items and the latest review verdicts. |
| guard-shell, guard-write | PreToolUse (`shell`, `write`) on all agents | `guard.sh` | Exits 2 with the reason on stderr to block git push, `commit --amend`/`--no-verify`, reset --hard, clean, rebase and file checkout/restore (plain `git add` and `git commit` are allowed), recursive deletes outside build directories, edits of `.kiro/agents` and `.kiro/settings`, and destructive adb commands (reboot, uninstalling other apps, changing settings). |
| activity-log | PostToolUse (`write`) on all agents | `log-write.sh` | Appends `time tool path` for every changed file to `.kiro/logs/activity.log`. This is the audit trail of the build. |
| subagent-report-check | SubagentStop (builder) | `subagent-check.sh` | Asks a subagent once to write its report file if it is missing. |
| progress-after-compaction | PostCompact (builder) | `progress.sh --compact` | Re-injects ROADMAP progress after the conversation is summarized. |
| stop-gate | Stop (builder, 900 s) | `stop-gate.sh` | Runs the unit tests of the modules changed in the run, or `./gradlew test` when it cannot tell which changed. On failure it returns `{"decision":"block","reason":...}` with the failing tests, so the builder keeps fixing. It stops blocking after 3 blocks in a row. |
| device-context | SessionStart (device tester) | `device-context.sh` | Phone state, installed packages, APK build times, open feedback items. |
| related-tests | PostFileSave `\.kt$` (workspace) | `related-tests.sh` | Prints the Gradle command for the saved file's module and its `*Test` class. |
| progress-log | PostFileSave on `tasks.md`, `ROADMAP.md`, `DEVICE_FEEDBACK.md` (workspace) | `progress.sh --oneline` | Appends one progress line per tick to `.kiro/logs/progress.log`, which gives the build timeline. |
| release-check | Manual (workspace) | `release-check.sh` | Runs `./gradlew assembleRelease` in the background, lists the APK sizes and checks that no merged manifest contains `INTERNET`. The report goes to `.kiro/logs/release-check.log`. In a terminal: `bash .kiro/hooks/scripts/release-check.sh --foreground`. |

The scripts use only Git Bash tools (bash, sed, awk, grep), so they need no jq or Python. Every hook except the
Stop gate finishes in a few seconds.

## Where to look after a run

- `.kiro/logs/activity.log`: every file written, every blocked command, every Stop gate result.
- `.kiro/logs/progress.log`: the timeline of ticked tasks.
- `.kiro/reviews/phase-<n>.md`: independent phase reviews.
- `.kiro/specs/DEVICE_FEEDBACK.md` and `.kiro/device-runs/`: results on the real phone, with screenshots and logcat.
