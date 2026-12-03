# Device feedback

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
