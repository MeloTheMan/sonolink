# Device feedback

## Run 2026-12-03 10:01 UTC: Galaxy A21s, Android 12, Check Games release APK (built 11:00 local, installed 11:01 local)
Phase 6 recheck of Check Games only (SonoClip not touched). Phone unlocked, media volume 15 of 15 (not touched). APK size
1,350,599 bytes, versionName 1.0, installed with `-r -g`. Cold start (`am start -W`) 1126 ms. Audio source `VOICE_RECOGNITION`.
No `INTERNET` in the installed package (count 0). Crash buffer empty, 0 `FATAL`/`AndroidRuntime`/`ANR` lines in the app and
audio logs. Settings were changed during the run and restored at the end (5 cards, all defaults, Ultrasonic, name Player574).
Run folder: `.kiro/device-runs/20261203-1001/`.

| Check | Result | Evidence |
|---|---|---|
| 1 Home shows "How to play" (between Join and Settings). It opens a scrolling screen with Goal, Your turn, Doubling, 7: draw 2, Joker: draw 4, Ace: skip, Jack: command, CHECK!, Playing by sound, Fair play. Small card pictures sit next to Your turn (9 of hearts, 9 of clubs), 7, Joker, Ace and Jack. The Back button returns Home | PASS | cg-01-home.png, cg-02-rules-1b.png, cg-03-rules-2.png, cg-04-ui.xml |
| 2 Settings has "House rules" with "Cards dealt" - / + and five switches (Doubling, Stacking, 2 blocks, Jack blocks, Jack on anything; defaults on, on, on, on, off). Set 3 cards (the - button greys out at 3) and Doubling off, Save, reopen Settings: 3 and Doubling off kept, the other switches unchanged | PASS | cg-05-settings-1.png, cg-07-settings-bottom.png, cg-11-ui.xml |
| 3 Practice with 3 cards and no Doubling: Pumpkin 3 cards, Ghost 3 cards, my hand 3, draw pile 44 (54 - 9 - 1). After restoring defaults: Pumpkin 5, Ghost 5, my hand 5, draw pile 38 (54 - 15 - 1) | PASS | cg-13-table3.png, cg-13-ui.xml, cg-23-table5.png, cg-23-ui.xml |
| 4 Host lobby line with defaults: "House rules: 5 cards each. Doubling, Stacking, 2 blocks, Jack blocks." With the custom rules it reads "House rules: 3 cards each. Stacking, 2 blocks, Jack blocks." (Doubling left out because it is off) | PASS | cg-20-ui.xml, cg-18-ui.xml |
| 5 DF-3: logcat `audio started, source=VOICE_RECOGNITION, profile=ULTRASONIC_ROBUST` when hosting with Ultrasonic, `profile=AUDIBLE_ROBUST` after switching to Audible and hosting. Ultrasonic restored afterwards. After Home: `audio stopped` within 4 s of the key press (11:23:27, `rec stop` in `dumpsys audio`); on return `audio started ... profile=AUDIBLE_ROBUST` | PASS | audio.log, cg-18-ui.xml |
| 6 DF-2: practice table dump shows cards as "4 of diamonds", "Jack of spades", "Joker", "10 of clubs" (top card) and "10 of diamonds, selected 1". With one of two cards selected, the CHECK toggle node is `checkable=true clickable=true bounds=[608,1466][699,1506]` and its child has content-desc "Announce CHECK" (screenshot shows the switch with the label CHECK). The inner "CHECK" text child still reports bounds [0,0][0,0]; harmless because the parent node carries the bounds | PASS | cg-13-ui.xml, cg-14-ui.xml, cg-16-ui.xml, cg-16-check-toggle.png |
| 7 DF-1: tap the name field (keyboard opens, `mInputShown=true`), scroll the settings list inside the visible area: "Save" is on screen at [331,818][391,858] above the keyboard. Save works (back on Home, values kept) | PASS | cg-08-keyboard.png, cg-09-keyboard-scrolled.png, cg-10-after-save.png |
| Crash buffer clean, no INTERNET | PASS | crash.log (empty), checkgames-app.log |
| D8 Two-phone multiplayer | NOT RUN (needs two phones) | |

Counts: 9 PASS, 0 FAIL, 1 NOT RUN.

Other observations (no item):
- The rules screen "Goal" text says "Each player gets 5 cards" as text. I only opened it with the default 5 cards, so I did not check whether it follows the "Cards dealt" setting. If it is fixed text, it will be wrong when the host picks another hand size.
- The first screenshot taken right after tapping "How to play" still showed Home (transition); a retake showed the rules screen. Not a defect.
- The SonoLink log in the lobby is clean in this run (no `header CRC failure` lines while hosting alone for about 1 minute).

### Open items
No new items. DF-1, DF-2 and DF-3 below were rechecked and verified in this run.

## Run 2026-12-03 07:14 UTC: Galaxy A21s, Android 12, release APKs (Check Games built 07:53 local, SonoClip built 08:13 local)
Rerun of the aborted 04:39 run (Part A, Check Games checks 1-8) plus the first SonoClip run (Part B). Phone unlocked,
media volume 15 of 15 (not touched). Audio source chosen by both apps: `VOICE_RECOGNITION`. No `INTERNET` in either
installed package (`dumpsys package`, count 0; SonoClip also `.kiro/device-runs/20261203-0714/sonoclip-apk-permissions.txt`).
Cold start: Check Games 2117 ms (first launch after install), SonoClip 895 ms. Crash buffer and `AndroidRuntime`: 0 lines
for both apps over the whole run. Run folder: `.kiro/device-runs/20261203-0714/`.

Note on method: someone tapped the system microphone dialog ("Mientras la app esta en uso") while I was still reading it,
on several attempts (Check Games denied-flow, SonoClip first launch twice). I repeated those checks with a poll-and-tap
loop in one command until the denial was recorded. This is not an app defect.

### Part A: Check Games

| Check | Result | Evidence |
|---|---|---|
| A1 Home shows Practice / Host / Join / Settings and "Playing as Player574"; practice deals (2 bots, 5 cards each, draw pile 38, one starter, "Your turn") and plays to a winner | PASS (plays: 6 of diamonds, Q of spades, 10 of hearts, 8 of clubs with CHECK, then draws; "Ghost wins" dialog with Home / Play again; hand 5+5+5+1 = 16, 54 - 16 = 38 matches) | cg-01-home.png, cg-03-table.png, cg-04-afterplay.png, cg-06-sel.png, cg-07-after.png, cg-09-end.png |
| A2 Permission denied: "Microphone needed" card shows, Practice still deals and plays | PASS | cg-27-denied.png, cg-29-practice-denied.png |
| A3 Host lobby: "Your table", "1 / 3 players", Start disabled, `audio started, source=VOICE_RECOGNITION`, mic indicator on | PASS | cg-11-host.png, cg-host-audio.log |
| A4 Home: `audio stopped` within 1 s, mic indicator off; return: `audio started`, same lobby and same session id 0xCD87 | PASS | cg-bg-audio.log, cg-13-return.png |
| A5 Leave lobby: `left session`, `audio stopped`, back on Home | PASS | cg-14-left.png |
| A6 Join: "Listening for tables nearby. A table is heard within about 10 s."; Back gives `audio stopped` | PASS | cg-15-join.png, cg-join-audio.log |
| A7 Settings: name and Audible saved ("Playing as Tester", Audible still selected on reopen), Ultrasonic and Player574 restored | PASS (UI only, see DF-3) | cg-20-home-saved.png, cg-21-settings-reopen.png, cg-23-verify-restore.png |
| A8 Hosting does not decode own beacons as foreign frames: every `tx start` is followed by `rx own frame dropped` ~1.5 s later (ultrasonic len=30, Audible len=27), no foreign frame, no CRC failure while alone | PASS | cg-host-audio.log, cg-host-audible.log |
| D3 No INTERNET | PASS | `dumpsys package` count 0 |
| D8 Two-phone multiplayer | NOT RUN (needs two phones) | |

### Part B: SonoClip (uninstalled, then installed from the release APK)

| Check | Result | Evidence |
|---|---|---|
| B1 First launch asks for the microphone. Deny: "Microphone needed" card with "Allow microphone", Share clipboard disabled, no audio started. "Allow microphone" after a denial opens the system App info page (the permission is then blocked for prompts); granting "Allow only while using the app" in Permissions > Microphone and pressing Back twice returns to SonoClip, which starts audio by itself | PASS | sc-03-denied.png, sc-04-after-allow-tap.png, sc-07-after-grant-1s.png |
| B2 After grant: `audio started, source=VOICE_RECOGNITION`; "Looking for phones nearby..." for 8.0 s (audio started 09:20:11.6, `session 0x6012 created` 09:20:19.7), then "No other phone yet. Open SonoClip on a phone nearby."; green mic indicator on; beacons `tx start len=29` each followed by `rx own frame dropped` | PASS | sc-08-alone.png, sc-sonolink.log |
| B3a Share clipboard with text in the clipboard (clipboard held "sonoclip", checked by pasting into a field): snackbar "No other phone in the group" | PASS | sc-13-share-text.png, sc-13b-ui.xml |
| B3b Share clipboard with an empty clipboard: "Nothing to share" | NOT RUN (Android 12 has no `cmd clipboard`, and the system clipboard cannot be emptied from adb; a copied single space still gave "No other phone in the group", see sc-14-share-blank.png, which is inconclusive) | |
| B4 Home: `audio stopped` about 1 s after the Home key (09:45:45 to 09:45:46.6), `rec stop` in `dumpsys audio`, no mic indicator on the launcher. Return: `audio started` within 4.5 s of the launch command, same group (`beacon for 0x6012`), status still alone, no crash | PASS | sc-bg-audio.log, sc-15-home-bg.png, sc-16-return-1.png |
| B5 Settings: name Tester, "Replace my clipboard" off, Audible, Save: `left session 0x6012`, `audio stopped`, `audio started` within 0.2 s, status "Looking for phones nearby." then alone in a new group (0x4770, beacon len=27 = shorter name), Back on Main. Restored Phone842, Replace on, Ultrasonic (new group again) | PASS | sc-17-settings-edit.png, sc-18-after-save-1s.png, sc-20-restore.png, sc-21-settings-verify.png |
| B6 No `AndroidRuntime` / FATAL / ANR in the crash buffer or the app log; no clipboard text in logcat (searched for the clipboard words in app and SonoLink logs) | PASS | sc-crash.log, sc-app.log, sc-sonolink.log |
| D3 No INTERNET | PASS | `dumpsys package` count 0, aapt2 dump |
| D8 Two-phone clip transfer | NOT RUN (needs two phones) | |

Counts: Part A 8 PASS, 0 FAIL. Part B 5 PASS, 0 FAIL, 1 split (B3a PASS, B3b NOT RUN). D8 NOT RUN for both apps.

Other observations (no item):
- While idle, SonoClip and the Check Games lobby logged `rx sync peak with header CRC failure` about 5 times in 4 minutes (09:00:45, 09:00:57, 09:01:49, 09:03:08, 09:03:34; Check Games 08:46:43). They are survivable noise syncs (no crash, no foreign frame delivered), but the rate on a quiet table may be worth a look if two-phone tests show lost frames.
- The status spinner keeps turning in "No other phone yet..." (still listening). Fine if intended.
- The Check Games permission prompt appears when tapping Host or Join, not at launch. SonoClip prompts at launch. Both consistent with their cards.
- The name field accepts at most 16 characters in SonoClip Settings (typed longer text was cut).
- Compose card nodes expose only the rank in `uiautomator` (suit glyph is not exposed), and the CHECK switch in Check Games has bounds [0,0][0,0] in the dump while it is visible (see DF-2).

### Open items
- [x] DF-1 (check-games, minor) FIXED 2026-12-03 (phase 5): both Settings screens now scroll and pad for the keyboard (`imePadding` + `verticalScroll`); Verified on device 2026-12-03 (run 10:01 UTC, see check 7) for Check Games. The SonoClip Settings screen shares the layout code but was not rechecked in this run (SonoClip not in scope). In Settings the soft keyboard covers the Save button and the screen does not scroll or resize, so after editing the name the user must press Back to close the keyboard before Save is reachable. Same layout in SonoClip Settings (DF-1 covers both). Repro: Settings, tap the name field, look for Save. Evidence: cg-18-after-save.png, sc-11-copied.png.
- [x] DF-2 (check-games, minor) FIXED 2026-12-03 (phase 6): cards carry a merged `contentDescription` ("7 of hearts", "…, selected 1") and the CHECK column is one `toggleable` node with role Switch and description "Announce CHECK"; Verified on device 2026-12-03 (run 10:01 UTC, see check 6). Accessibility: card suits and the CHECK switch have no `contentDescription` (TalkBack reads "7" instead of "7 of hearts"; the switch node reports empty bounds). Repro: practice game, run `uiautomator dump`. Evidence: cg-04-ui.xml, cg-06-ui.xml.
- [x] DF-3 (check-games, minor) FIXED 2026-12-03 (phase 6): `audio started, source=..., profile=ULTRASONIC_ROBUST|AUDIBLE_ROBUST`; Verified on device 2026-12-03 (run 10:01 UTC, see check 5). The `SonoLink` log does not print the active profile (ultrasonic or audible) at `audio started`, so a device log cannot show that the Audible choice reached the radio (only the shorter beacon length proves the name change). Repro: choose Audible, host, read logcat. Evidence: cg-host-audible.log.

Verification of items from the earlier run: it had none open. Its aborted-run section is kept below unchanged; all its NOT RUN checks (1-8) are now covered by Part A above.
## Run 2026-12-03 04:39 UTC: Galaxy A21s, Android 12, Check Games release APK (built 2026-12-03 05:38 local): ABORTED, phone locked
The phone (R58NB4DTY4L) is connected but has a secure lock screen (`deviceLocked=1`, `isKeyguardShowing=true`,
focus on `NotificationShade`). A wake-up key event turned the screen on, but it stays on the keyguard and the
screenshot is black. I cannot enter a PIN or pattern, so no app was installed or launched and no check was run.
Please unlock the phone, disable screen lock or set a long screen timeout for the session, then rerun.

| Check | Result | Evidence |
|---|---|---|
| Phone connected and unlocked | FAIL (locked) | .kiro/device-runs/20261203-0439/lock-state.txt, .kiro/device-runs/20261203-0439/lockscreen-black.png |
| D3 No INTERNET in release APK (host-side `aapt2 dump permissions`) | PASS | .kiro/device-runs/20261203-0439/apk-permissions.txt |
| (1) Home entries, "Playing as PlayerNNN", practice deals and plays | NOT RUN | |
| (2) Permission denied: "Microphone needed" card, practice still works | NOT RUN | |
| (3) Host lobby: "Your table", "1 / 3 players", Start disabled, `audio started, source=...`, mic indicator | NOT RUN | |
| (4) Home: `audio stopped`; return: `audio started`, lobby kept | NOT RUN | |
| (5) Leave lobby: audio stopped, back on Home | NOT RUN | |
| (6) Join a game: "Listening for tables nearby", Back releases mic | NOT RUN | |
| (7) Settings: name and Audible profile saved, restore Ultrasonic | NOT RUN | |
| (8) Hosting does not decode own beacons as foreign frames | NOT RUN | |
| D8 Two-phone multiplayer | NOT RUN (needs two phones) | |

Other observations:
- The release APK manifest requests only `android.permission.RECORD_AUDIO` (plus the AndroidX dynamic-receiver
  permission, which is a signature-level permission of the app itself). No `INTERNET`.
- Media volume index read from `dumpsys audio`: speaker 10 of 100 in the per-device table, `streamVolume:12`.
  This may be low for an acoustic test. I did not change it. Please confirm it is acceptable before the rerun.
- Both `dev.sonolink.checkgames` and `dev.sonolink.sonoclip` are already installed from an earlier build. Their
  versions and state were not inspected.

### Open items
None. This run found no app defects, since the app was never started.


