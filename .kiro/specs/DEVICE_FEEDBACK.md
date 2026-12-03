# Device feedback

## Run 2026-12-03 20:31 UTC (21:31 to 22:19 CET): first two-device run, Galaxy A21s + Lenovo Tab M8, both apps
Run by the owner, with Claude Code driving the UIs over adb (uiautomator taps); the owner played the end of the game by
hand. Release APKs built 2026-12-03 13:23 local (phase 7). Devices: phone A = Samsung Galaxy A21s (Android 12), tablet B =
Lenovo Tab M8 TB-8505X (Android 10). Media volume 15 of 15 on the speaker on both, 30 cm to 1 m apart, profile
`AUDIBLE_ROBUST` on both (ultrasonic had been checked on one phone in the earlier runs). Run folder:
`.kiro/device-runs/20261203-2131-two-devices/` (cg-check-badge-phoneA.png, cg-settings-audible-tabletB.png,
cg-win-phoneA.png, cg-win-tabletB.png). Timings below were read from the screens and logcat by the owner.

No crash of `dev.sonolink.*` on either device. The crash buffers hold about 45 "UiAutomationService already registered"
crashes of the uiautomator tool itself (overlapping dumps), unrelated to the apps.

### Check Games (A hosts, B joins), default house rules, 5 cards

| Check | Result | Evidence |
|---|---|---|
| C6 B lists "Player574's table" in under 10 s; Join succeeds in about 10 s; both show "2 / 3 players" | PASS | owner notes |
| C7 Start: the deal reaches B in about 15 s; both screens identical (draw pile 43, top card Q of spades) | PASS | owner notes |
| C8a Single plays and draws reach the other device in 2 to 8 s (typically 3 to 4 s); doubles (4h+4d, 4c+4s, 5s+5h) in about 9 s | PASS | owner notes |
| C8b 7 of spades: the other side shows "+2" and "stack, block or draw 2" (5 s). Joker: "stack, block or draw 4" | PASS | owner notes |
| C8c Jack of spades blocks the +2 and commands hearts; B shows "Commanded" (3 s) | PASS | owner notes |
| C8d Ace skips: A-h then A-d, the player keeps the turn, both screens agree | PASS | owner notes |
| C8e CHECK announced on either side shows the "CHECK!" badge on the other device | PASS | cg-check-badge-phoneA.png |
| C8f Win: A "You win! Your hand is empty. Well played!", B "Player574 wins / Better luck next round." about 4 s later | PASS | cg-win-phoneA.png, cg-win-tabletB.png |
| C8g Game state identical on both devices for the whole game (about 30 moves) | PASS | owner notes, screenshots |
| D8 Two-phone multiplayer (NOT RUN in every earlier run) | PASS, now covered by C6 to C8 | |
| C9 Guest in the background during a game, catch-up | NOT RUN | |
| C10 Host leaves during the game | NOT RUN | |

### SonoClip (same 6-character group code on both, Audible)

| Check | Result | Evidence |
|---|---|---|
| K9 Private encrypted group forms on its own: A "In a private group with <B>", B "In a private group with <A>", lock icon on both | PASS (two devices; the "third phone without code stays apart" part not run) | owner notes |
| K3/K10a A to B, Share clipboard with "bonsoir": A shows "Sending to 1 phone, about 4 s"; B lists it under Received after 9 s; B's system clipboard replaced (pasting gives "bonsoir"). A logcat: `tx` len=36, airtime 1661 ms, ACK (`rx` len=16) about 3 s later | PASS | owner notes, logcat on A |
| K3/K10b B to A with "merci": received on A after 9 s; A's clipboard replaced (keyboard clipboard suggestion shows "merci") | PASS | owner notes |
| K10 sensitive text in the coded group, phone without code receives nothing | NOT RUN (no sensitive text, no third device) | |
| K11 "Share every copy" on A: Save rejoins the group in 7 s; copying "demain" inside the app sends it automatically, received on B after 11 s. Option turned off again afterwards | PASS (partial: the copy was made inside SonoClip, not in another app; "returning again sends nothing" not checked) | owner notes |
| K12 Copy on a history entry with "Share every copy" on sends nothing | NOT RUN | |
| D8 Two-phone clip transfer (NOT RUN in every earlier run) | PASS, now covered by K3, K9, K10a/b, K11 | |
| Noise: about 5 `rx sync peak with header CRC failure` in 25 min on A, all rejected, no effect on delivery | PASS | logcat on A |

Counts: Check Games 10 PASS, 2 NOT RUN (C9, C10). SonoClip 6 PASS (K9 and K11 partial), 2 NOT RUN (K10 sensitive/third
phone, K12).

Other observations (no item):
- Only the host gets "Play again" on the end dialog; the guest has only "Home". This is by design: the `NetGame` API in
  `check-games/design.md` declares `playAgain()` as host only, and the C10 note in `check-games/tasks.md` says "Guests see the winner dialog
  without 'Play again'; the host's new `START` replaces it." Not checked in this run: that a guest still on the end dialog
  is pulled into the new game when the host taps Play again. A line such as "Waiting for the host to start again" on the
  guest dialog would make the design visible; not filed as an item.
- The header CRC failure rate (about 1 per 5 min with Audible, two devices beaconing) matches the idle rate seen on one
  phone in the 07:14 and 12:47 runs. No lost frame was traced to it.

### Open items
- [ ] DF-4 (sonoclip, minor) The send-time estimate is optimistic. A shows "Sending to 1 phone, about 4 s" for a 7-character
  text, but B shows the text about 9 s after the tap (9 s for "bonsoir" and "merci", 11 s for "demain" with Share every
  copy). The frame itself is 1661 ms of airtime (len=36) and the ACK arrives about 3 s after the send on A; the rest is
  channel access, ACK and UI. The estimate should include channel access and the ACK round trip, or the text should say
  "about 4 to 10 s". Repro: two phones, same code, Audible, share a short text, time the receiver. Evidence: owner notes,
  logcat on A.
- DF-5 not filed: "Play again" only on the host is the intended design (see observations above).

Verification of earlier items: DF-1, DF-2 and DF-3 stay closed; nothing in this run contradicts them. The D8 / K9 to K12
NOT RUN rows of the 07:14, 10:01 and 12:47 runs are covered by this run as listed above (K10 sensitive part and K12
still open as checks, not as defects).

## Run 2026-12-03 12:47 UTC: Galaxy A21s, Android 12, SonoClip release APK (phase 7: group code, "Share every copy")
Check Games not tested (not changed in a user-visible way). Phone unlocked, installed with `-r -g` from
`sonoclip/build/outputs/apk/release/sonoclip-release.apk` (1,317,783 bytes, versionName 1.0, copy in the run folder). The file's
timestamp is 2026-12-03 13:24:31 local, not 12:46 as in the request, and the package's `lastUpdateTime` was already 13:27 before
my install, so the build on the phone and the APK on disk match the newer file. Cold start 892 ms. Audio source
`VOICE_RECOGNITION`, profile `ULTRASONIC_ROBUST`. Media volume not touched. Run folder: `.kiro/device-runs/20261203-1247/`.

Setup note: when I first opened Settings, "Share every copy" was already ON (leftover from an earlier session on this phone,
`sc-02b-settings-before-clear.png`). To test the default I ran `pm clear dev.sonolink.sonoclip` and re-granted the microphone.
The fresh install shows the switch OFF (`sc-03-settings-fresh.png`). The name was reset to a random one (Phone815) and set back
to Phone842 at the end.

| Check | Result | Evidence |
|---|---|---|
| 1 Settings order: name ("Name of this phone"), "Group code (optional)" (EditText `password=true`, typed characters show as dots), supporting text "Phones with the same code form a private, encrypted group. Leave empty for an open group.", "Replace my clipboard" (on) with "Received texts are ready to paste.", "Share every copy" (off by default) with its description "While SonoClip is open, each new text you copy is sent to the group without asking. Sensitive texts and texts that take a minute or more are not.", "Sound" (Ultrasonic / Audible), explanatory paragraph, Save | PASS | sc-03-settings-fresh.png, sc-02-ui.xml |
| 1b Keyboard open (`mInputShown=true`): the screen scrolls and Save is on screen above the keyboard at [138,656][583,726] after two swipes; tapping it saves | PASS | sc-04-code-typed-keyboard.png, sc-05-keyboard-scrolled.png, sc-05-ui.xml |
| 2a Code "kitchen" typed, Save: logcat `left session 0x2F4C`, `audio stopped` (+0.11 s), `audio started` (+0.44 s), then `session 0xF132 created` 8.8 s after the start. After 2 s the status is "Looking for phones nearby…"; after 11 s it reads "No other phone with your group code yet. Open SonoClip with the same code on a phone nearby." with a lock glyph, node content-desc "Group code set" | PASS | sc-save-code.log, sc-06-after-save-2s.png, sc-07-after-save-11s.png, sc-07-ui.xml |
| 2b Reopen Settings: Group code field shows seven dots (`password=true`, text empty in the dump) | PASS | sc-08-settings-reopen.png, sc-08-ui.xml |
| 2c "kitchen" does not appear in logcat: 0 hits in the full logcat snapshot taken after Save (11,860 lines), the app-pid log and the SonoLink/Audio log. Limit: my own `logcat -c` before tapping Save removed the lines from the typing phase (13:50 to 13:53), so those were not searched. The Save and session creation lines were | PASS (partial coverage, see left) | sc-logcat-all.log was deleted after the grep (large); sc-app.log, sc-audio.log, sc-save-code.log |
| 3 Code cleared (field empty), Save: `left session 0xF132`, `audio stopped`, `audio started`, `session 0x4B98 created`; status "No other phone yet. Open SonoClip on a phone nearby." with no lock node and no "Group code set" description | PASS | sc-09-code-cleared.png, sc-10-code-cleared-main.png, sc-10-ui.xml, sc-clear-code.log |
| 4a "Share every copy" on, Save: no `left session`, no `audio stopped/started`, same session 0x4B98 keeps beaconing (`beacon for 0x4B98`, `tx start`, `rx own frame dropped`); status unchanged | PASS | sc-11-share-every-on.png, sc-12-after-save-share-on.png, sc-share-on.log |
| 4b Text copied in another app (Settings search field: typed `copytestzzz`, long-press, Copiar), then SonoClip brought to front: no send attempt, no new log line besides beacons, no crash, status unchanged. Tap "Share clipboard": snackbar "No other phone in the group" | PASS (see limit below) | sc-14-selected-copied.png (first try failed, the key combination typed a letter instead of selecting), sc-17-select.png, sc-18-back-after-copy.png, sc-share-on-return2.log, sc-19-share-tap.png, sc-19-ui.xml |
| 5 Home: `audio stopped` 0.9 s after the key (14:11:52.8), `rec stop ... pack:dev.sonolink.sonoclip` in `dumpsys audio` at 14:11:52.798. Return by launch command: `audio started, source=VOICE_RECOGNITION, profile=ULTRASONIC_ROBUST` 0.15 s later (14:11:57.335), same session 0x4B98 | PASS | sc-bg.log, sc-fg.log, sc-audio-bg.txt, sc-20-home.png |
| 6 Crash buffer 0 bytes, 0 `FATAL EXCEPTION` / `AndroidRuntime` / `ANR in` lines for the app. `dumpsys package` INTERNET count 0; aapt2: only RECORD_AUDIO plus the AndroidX dynamic-receiver permission | PASS | sc-crash.log, sc-app.log, apk-permissions.txt |
| Restore: no code, Share every copy off, Replace on, Ultrasonic, name Phone842. Save triggered one more `left session 0x4B98` / new session 0x9D2C (name change) | PASS | sc-24-switch-off.png, sc-25-final-settings.png, sc-restore.log |
| K9 Two phones, same code form a private group, third phone without code stays apart | NOT RUN (needs two or three phones) | |
| K10 Share in the coded group; sensitive text sent without confirmation; phone without code receives nothing | NOT RUN (needs two or three phones) | |
| K11 "Share every copy" on: copy in another app and return, other phone receives it; returning again sends nothing | NOT RUN (needs another phone) | |
| K12 With "Share every copy" on, tap Copy on a history entry: nothing sent (own write) | NOT RUN (needs another phone and a received history entry) | |

Counts: 11 PASS, 0 FAIL, 4 NOT RUN.

Limits and observations (no item):
- 4b: I could not confirm that the system clipboard held `copytestzzz` when SonoClip came back. The toolbar showed "Copiar" and I tapped it, but I did not paste the result anywhere. A phone alone sends nothing either way, so this run shows "no crash and no send", not "a new copy was detected and skipped". The real test is K11 on two phones.
- Beacon size is the same with and without a group code (`tx start len=29` in all three states, name Phone815 or Phone842). The code adds no bytes to the beacon. Fine if beacons are not encrypted by design; I note it because the settings text says the group is "encrypted".
- `dumpsys audio` right after the return did not list a new `rec start` line (the last entry was the `rec stop` from Home). The log line `audio started` appears 0.15 s after the return, so I take it that the dump was cached. In the earlier test at 14:02 the recorder showed `rec start` at 14:02:32.626 after the same return. No action.
- Two `rx sync peak with header CRC failure` lines in about 90 s of idle at the end (14:22:25, 14:22:40), the same background noise seen in the 07:14 run. No foreign frame delivered.
- The "Looking for phones nearby…" state shows for about 8.8 s after every Save that rebuilds the link (matches the "about 8 s" in the request).

### Open items
No new items. DF-1 below was rechecked for SonoClip in this run.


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
- [x] DF-1 (check-games, minor) FIXED 2026-12-03 (phase 5): both Settings screens now scroll and pad for the keyboard (`imePadding` + `verticalScroll`); Verified on device 2026-12-03 (run 10:01 UTC, see check 7) for Check Games. The SonoClip Settings screen shares the layout code but was not rechecked in this run (SonoClip not in scope). Verified on device 2026-12-03 for SonoClip (run 12:47 UTC, check 1b): with the keyboard open the screen scrolls and Save stays reachable. In Settings the soft keyboard covers the Save button and the screen does not scroll or resize, so after editing the name the user must press Back to close the keyboard before Save is reachable. Same layout in SonoClip Settings (DF-1 covers both). Repro: Settings, tap the name field, look for Save. Evidence: cg-18-after-save.png, sc-11-copied.png.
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


