# Requirements: SonoClip

## Introduction

SonoClip is a shared clipboard between nearby phones, built on the SonoLink SDK (app tag `0x10`). Phones that open
SonoClip within earshot form a group without any setup. "Share clipboard" sends the copied text to every phone of the
group, where it replaces the clipboard. It does nothing else.

## Glossary

- **Group**: a SonoLink session with app tag `0x10`, capacity 8, always open.
- **Compatible group**: a discovered group that this phone may join: unprotected when the phone has no group code,
  protected with a matching key tag when it has one.
- **Group code**: an optional passphrase that encrypts the group's traffic and keeps groups apart.
- **Sensitive text**: a clip that Android marks with `ClipDescription.EXTRA_IS_SENSITIVE` (API 33+), such as a
  password copied from a password manager.
- **Clip message**: `[version][flags][payload]`, payload optionally Deflate-compressed.

## Requirements

### Requirement 1: Automatic group

**User story:** As a user, I want phones that open SonoClip near each other to end up in one group by themselves, so
that sharing needs no setup.

1. WHEN the app comes to the foreground and is not in a group THE app SHALL listen for 6 s plus a delay of 0 to 3 s
   derived from the device address, then join the compatible group with the most members (ties: the oldest, then
   the lowest session id), or create its own group if none is found.
2. WHILE the phone is alone in its group THE app SHALL re-check the discovered groups every 5 s during the first
   minute and every 20 s after that, and SHALL move to a compatible group that has more members, or as many members
   and a lower session id (ages are too coarse to break ties between lone phones, see design §3).
3. IF joining a group fails THEN THE app SHALL create or keep its own group and try again at the next re-check.
4. THE app SHALL show the group status: looking for phones, alone, or the names of the other members.
5. WHEN 3 phones open the app one after another, or at the same instant, in the frame-level simulator THE three SHALL
   be in a single group within 90 s of simulated time.

### Requirement 2: Sharing

**User story:** As a user, I want one button that sends my clipboard to the group, so that the other phones get the
text.

1. WHEN the user taps "Share clipboard" THE app SHALL read the primary clip as text and broadcast it to the group.
2. IF the clipboard is empty or has no text THEN THE app SHALL show "Nothing to share" and send nothing.
3. IF the phone is alone THEN THE app SHALL show "No other phone in the group" and send nothing.
4. THE app SHALL refuse texts longer than 10,000 characters or larger than 2,048 bytes once encoded, with a message
   giving the limit.
5. THE app SHALL show the estimated duration given by the SDK for the size and number of recipients: IF the estimate
   exceeds 60 s THEN THE app SHALL show it and ask for confirmation before sending; otherwise THE app SHALL show it
   next to the progress bar as the sending starts (a clip is read only on the tap, so a short share needs no extra
   step).
6. WHILE sending THE app SHALL show a progress bar and a Cancel button; WHEN the user cancels THE sending SHALL stop.
7. WHEN the sending ends THE app SHALL report "Sent to all" or the names of the phones that did not receive it.
8. THE app SHALL compress the text with Deflate when this makes it smaller and mark the message as compressed.

### Requirement 3: Receiving

**User story:** As a user, I want received texts to land in my clipboard, so that I can paste them right away.

1. WHEN a clip message is received THE app SHALL add it to the history with the sender name and time.
2. WHERE the setting "Replace my clipboard" is on (default) THE app SHALL set the received text as the primary clip.
3. IF a received message has an unknown version or cannot be decompressed THEN THE app SHALL ignore it.

### Requirement 4: Sensitive content and privacy

**User story:** As a user, I want passwords to be handled carefully, so that they do not leak by accident.

1. IF the clip is sensitive and the group has no code THEN THE app SHALL ask for confirmation before sending it.
2. THE app SHALL send the sensitive flag with the text, and the receiving app SHALL set `EXTRA_IS_SENSITIVE` on the
   clip it writes (API 33+).
3. THE history SHALL mask sensitive texts (a row of dots and the length) while still allowing "Copy".
4. THE history SHALL keep at most the last 20 entries in memory and SHALL never be written to disk.
5. THE app SHALL never log clipboard contents.

### Requirement 5: Group code (optional, cut group 1)

**User story:** As a user in a busy room, I want a code that keeps my group private.

1. WHERE a group code is set THE app SHALL only join or merge with groups whose key tag matches the code, and SHALL
   create a protected group otherwise.
2. WHERE no group code is set THE app SHALL ignore protected groups.
3. WHEN the code, the name or the sound profile changes THE app SHALL leave its group and form a group again.
4. WHEN 3 phones with codes "a", "a" and "b" open the app in the simulator THE first two SHALL share one group and
   the third SHALL be alone.

### Requirement 6: Auto-share (optional, cut group 2)

1. WHERE "Share every copy" is on and the app is in the foreground THE app SHALL share each new non-sensitive clip
   automatically, without confirmation, if its estimate is under 60 s.

### Requirement 7: App behaviour and build

1. IF the microphone permission is denied THEN THE app SHALL show an explanation and a button to ask again.
2. WHEN the app goes to the background THE SDK SHALL pause; WHEN it returns THE app SHALL resume and re-run the
   group check.
3. THE settings SHALL hold the device name, the group code, "Replace my clipboard", "Share every copy" and the sound
   profile, in `SharedPreferences`.
4. THE app SHALL build as a release APK (`sonoclip-release.apk`) signed with the debug key, with R8 enabled.
5. THE app manifest SHALL request `RECORD_AUDIO` and SHALL NOT request `INTERNET`.
