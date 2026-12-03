# Manual on-device tests

The JVM test suite covers the modem, the protocol and both apps' logic on a simulated channel. These checks cover
what only a real phone shows: the microphone, the speaker, the permission flow and the Android lifecycle.
Results of the runs on the test phone (Samsung Galaxy A21s, Android 12) are in `.kiro/specs/DEVICE_FEEDBACK.md`.

## Two-device run, 2026-12-03

The two-device checks below were first run on 2026-12-03 (21:31 to 22:19 CET) with the phase 7 release APKs on a
Galaxy A21s (Android 12) and a Lenovo Tab M8 TB-8505X (Android 10), Audible profile, 30 cm to 1 m apart, media
volume 15 of 15. Details and timings: `.kiro/specs/DEVICE_FEEDBACK.md`, run "first two-device run".

| Check | Result on 2026-12-03 |
|---|---|
| C6, C7 | PASS: table found in under 10 s, join about 10 s, deal reaches the guest in about 15 s, identical tables |
| C8 | PASS: about 30 moves, single moves 2 to 8 s (typically 3 to 4 s), doubles about 9 s; 7, Joker, Jack command, Ace skip, CHECK badge and winner dialog agree on both devices |
| C9, C10 | Not run |
| K2 | Not run as written (both devices used a group code, see K9) |
| K3 | PASS both ways: received about 9 s after the tap, receiver clipboard replaced |
| K9 | PASS with two devices: private group with the lock icon on both; the "C stays apart" part not run |
| K10 | Partial: plain texts shared both ways in the coded group; sensitive text and the phone without code not run |
| K11 | Partial: with "Share every copy" on, a copy made inside SonoClip reached B in 11 s; copy in another app and "returning again sends nothing" not run |
| K12 | Not run |

Open item from this run: DF-4 (the "about 4 s" estimate is shorter than the 9 s seen on the receiver).

## Setup

- Build: `.\gradlew.bat assembleRelease`, then install
  `check-games/build/outputs/apk/release/check-games-release.apk` and
  `sonoclip/build/outputs/apk/release/sonoclip-release.apk` (`adb install -r <apk>`).
- Phones unlocked, screen timeout long, media volume high (the apps never change it), Wi-Fi and mobile data may be
  off. Put the phones on a table 20 cm to 1 m apart, speakers not covered.
- Logs: `adb logcat -s SonoLink` shows `audio started, source=..., profile=...`, `tx start`, sync peaks and CRC
  results. It never shows payload bytes or clipboard text.

## Both apps

| # | Check | Expected |
|---|---|---|
| D1 | Install from the release APK and open with no network | The app starts; no crash |
| D2 | Deny the microphone permission | An explanation card with a retry button; nothing records |
| D3 | `adb shell dumpsys package <app id> \| findstr INTERNET` | No output: only `RECORD_AUDIO` is requested |
| D4 | While the app listens, press Home | `audio stopped` within about 1 s, the microphone indicator goes off |
| D5 | Return to the app | `audio started`, same session (same id in the log), no crash |
| D6 | Settings: change the name and the sound profile, Save, reopen Settings | Values kept; the keyboard does not hide Save |
| D7 | Choose Audible and start listening | The log shows `profile=AUDIBLE_ROBUST`; the beacons are audible around 5 kHz |
| D8 | Alone, wait one minute while listening | Own beacons are followed by `rx own frame dropped`, never by a foreign frame |

## Check Games (two or three phones)

| # | Check | Expected |
|---|---|---|
| C1 | Home | Practice, Host, Join, How to play and Settings; "Playing as PlayerNNN" |
| C2 | How to play | Sections for the goal, turns, doubling, 7, Joker, Ace, Jack, CHECK, sound play and fair play; Back returns Home |
| C3 | Practice against 2 bots | 5 cards each (or the hand size from Settings), the bots play every 0.8 s, a winner dialog with Play again |
| C4 | Settings: hand size 3, Doubling off, then Practice | 3 cards each; selecting two cards of the same rank is refused |
| C5 | Phone A: Host a game | Lobby "Your table", "1 / 3 players", house rules line, Start disabled |
| C6 | Phone B: Join a game | A's table appears within about 10 s with "1 / 3 players"; Join succeeds within about 10 s |
| C7 | Phone A: Start | Every phone shows the same top card, the same counts and whose turn it is |
| C8 | Play a full game (draws, a 7, a Jack with a suit, CHECK) | Each move reaches the other phones within about 5 to 7 s; the tables stay identical; one winner dialog everywhere |
| C9 | During a game, put B in the background for 10 s, then return | B catches up from the log; the tables match again |
| C10 | Host leaves during the game | The guests see "left the table"; the next seat becomes host and the game goes on |
| C11 | TalkBack on the table | Cards read as "7 of hearts"; the CHECK toggle reads "Announce CHECK" |

## SonoClip (two or three phones)

| # | Check | Expected |
|---|---|---|
| K1 | Open SonoClip on one phone | "Looking for phones nearby..." for about 8 s, then "No other phone yet" |
| K2 | Open it on a second and third phone | Within about a minute all phones show one group with the other names |
| K3 | Copy a short text on phone A, tap Share clipboard | Progress bar, then the text in the clipboard of B and C (paste it) and in their history |
| K4 | "Replace my clipboard" off on B, share again | B shows the text in its history only; its clipboard is unchanged |
| K5 | Copy a text of about 1,500 characters and share | A confirmation dialog with the estimated duration; Cancel stops the transfer |
| K6 | Share with an empty clipboard, or alone | "Nothing to share" or "No other phone in the group" |
| K7 | Move B out of earshot (another room) and share from A | A reports that B did not receive the text; C still receives it |
| K8 | Copy a password from a password manager (sensitive flag) and share | A confirmation dialog warns that the text is sensitive; the history masks it |
| K9 | Settings: group code "kitchen" on A and B, none on C, Save | A and B form a group with the 🔒 and "In a private group with ..."; C stays in its own group |
| K10 | Share from A in the coded group, then a sensitive text | B receives both; no confirmation for the sensitive text; C receives nothing |
| K11 | Settings on A: "Share every copy" on. Copy a text in another app, return to SonoClip | "Sharing your new copy", B receives it; returning again without a new copy sends nothing |
| K12 | With "Share every copy" on, tap Copy on a history entry | Nothing is sent (own write) |
