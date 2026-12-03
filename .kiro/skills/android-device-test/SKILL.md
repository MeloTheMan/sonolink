---
name: android-device-test
description: adb recipes to install, launch, screenshot, drive and collect logcat for the SonoLink apps (Check Games, SonoClip) on the Samsung Galaxy A21s test phone (serial R58NB4DTY4L), plus the device check list and the DEVICE_FEEDBACK.md format. Use for any test on a real Android phone.
---

# Android device testing for SonoLink

Phone: Samsung Galaxy A21s, Android 12, 720 x 1600, adb serial `R58NB4DTY4L`. `adb` is
`E:/Android/Sdk/platform-tools/adb.exe` (on PATH). Always pass `-s R58NB4DTY4L`. Commands below are Git Bash.

| App | Package | Release APK | Debug APK |
|---|---|---|---|
| Check Games | `dev.sonolink.checkgames` | `check-games/build/outputs/apk/release/check-games-release.apk` | `check-games/build/outputs/apk/debug/check-games-debug.apk` |
| SonoClip | `dev.sonolink.sonoclip` | `sonoclip/build/outputs/apk/release/sonoclip-release.apk` | `sonoclip/build/outputs/apk/debug/sonoclip-debug.apk` |

Release and debug are both signed with the debug key, so one can replace the other without uninstalling.

## Setup

```bash
A="adb -s R58NB4DTY4L"
RUN=.kiro/device-runs/$(date -u +%Y%m%d-%H%M); mkdir -p "$RUN"
$A get-state                                   # must print "device"
$A shell dumpsys power | grep -m1 mWakefulness  # Awake? if Asleep: $A shell input keyevent KEYCODE_WAKEUP
$A shell dumpsys window | grep -m1 mDreamingLockscreen   # true = locked: ask for the phone to be unlocked
$A shell dumpsys audio | grep -A3 'STREAM_MUSIC' | head -5  # media volume index, read only
```

Never change settings or volume. If the volume index is low, report it.

## Install and launch

```bash
APP=dev.sonolink.checkgames; APK=check-games/build/outputs/apk/release/check-games-release.apk
$A install -r -g "$APK"            # -g grants RECORD_AUDIO; omit -g to test the permission flow
$A shell pm revoke $APP android.permission.RECORD_AUDIO   # reset the permission flow
$A shell am force-stop $APP
$A logcat -c
$A shell am start -W -n $APP/.MainActivity                # prints TotalTime (cold start ms)
# If the activity name differs: $A shell cmd package resolve-activity --brief $APP | tail -1
$A shell dumpsys package $APP | grep -E 'versionName|lastUpdateTime|RECORD_AUDIO'
```

## Screenshots and the UI tree

```bash
$A exec-out screencap -p > "$RUN/checkgames-01-home.png"     # exec-out: binary-safe on Windows
$A shell uiautomator dump /sdcard/sonolink_ui.xml >/dev/null && $A exec-out cat /sdcard/sonolink_ui.xml > "$RUN/ui.xml"
grep -oE 'text="[^"]+"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' "$RUN/ui.xml"   # buttons and bounds
$A shell input tap X Y              # centre of the bounds
$A shell input swipe 600 1200 100 1200 300    # horizontal scroll of the hand
$A shell input keyevent KEYCODE_BACK
$A shell input text 'hello%sworld'  # %s = space
```

Compose exposes `text` and `content-desc` in the dump. Read every PNG you capture before judging a check.

## Logcat

```bash
PID=$($A shell pidof $APP | tr -d '\r')
$A logcat -d -v time --pid=$PID > "$RUN/checkgames-app.log"
$A logcat -d -b crash -v time > "$RUN/crash.log"              # FATAL EXCEPTION, ANR
$A logcat -d -v time -s SonoLink AudioRecord AudioTrack AudioFlinger > "$RUN/audio.log"
grep -E 'FATAL|AndroidRuntime|ANR in' "$RUN"/*.log
```

## Microphone and lifecycle

```bash
$A shell dumpsys audio | grep -A8 'Recording activity' | head -20   # active recorders + package + source
$A shell dumpsys media.audio_flinger | grep -iE 'input|record' | head
$A shell input keyevent KEYCODE_HOME; sleep 3   # then the app must have no active recording
$A shell am start -n $APP/.MainActivity          # capture must resume
```

Audio source 9 = `UNPROCESSED`, 6 = `VOICE_RECOGNITION`. The A21s reports
`PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED` per build; record which one the app chose.

## Offline check

```bash
$A shell dumpsys package $APP | grep -c 'android.permission.INTERNET'   # must print 0
"E:/Android/Sdk/build-tools/36.0.0/aapt2" dump permissions "$APK"         # only RECORD_AUDIO (+ normal ones)
```

## Device check list

| Id | App | Check | One phone? |
|---|---|---|---|
| D1 | both | Installs from the release APK, launches, no crash in 60 s of use | yes |
| D2 | both | Permission flow: denial shows the explanation card, grant starts the link | yes |
| D3 | both | No `INTERNET` permission in the installed package | yes |
| D4 | both | Microphone active only in foreground; stops within 2 s after Home, resumes on return | yes |
| D5 | Check Games | Practice mode: game against 1-3 bots plays to a winner; table matches the rules (skill `check-rules`) | yes |
| D6 | Check Games | Host lobby opens and advertises (tones audible in Audible profile, link status shown) | yes |
| D7 | SonoClip | Opens, shows group state, "Share clipboard" asks before long texts, shows progress | yes |
| D8 | both | Two phones: join, move / clip arrives, same table on both | **no: NOT RUN** |
| D9 | SDK | Sound check (if built): own frame decoded through own microphone for each profile | yes |

## DEVICE_FEEDBACK.md format

New runs go on top, under the title. Never delete earlier runs; tick fixed items instead.

```markdown
# Device feedback

## Run 2026-12-03 14:05 UTC: Galaxy A21s, Android 12, release APKs built 2026-12-03 13:50
| Check | Result | Evidence |
|---|---|---|
| D1 Check Games install + launch | PASS | .kiro/device-runs/20261203-1405/checkgames-01-home.png |
| D4 Mic stops in background | FAIL | .kiro/device-runs/20261203-1405/audio.log |

### Open items
- [ ] DF-3 (check-games, major) Microphone stays on after Home. Repro: open Practice, press Home, run dumpsys audio. Evidence: audio.log line 42.
- [x] DF-1 (sonoclip, blocker) Crash on launch without permission. Fixed by the builder, verified on device 2026-12-03.
```

Severity: blocker = crash, data loss, or a demo goal impossible; major = a requirement not met; minor = polish.
The builder reads every `- [ ]` line at session start and marks fixed items, so keep one problem per line.
