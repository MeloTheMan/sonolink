# SonoLink

SonoLink is an Android SDK that lets nearby phones exchange data through sound: speaker to microphone, in the
near-ultrasonic band (17.75 to 19.7 kHz), with no Internet, Wi-Fi, Bluetooth, pairing or server. Two apps are built
on it:

- **Check Games**: the Cameroonian *Check* card game (54 cards, 7, Joker, Ace, Jack, 2 and the CHECK call). Play
  alone against bots, or with 2 to 3 phones on a table, each move travelling by sound.
- **SonoClip**: a shared clipboard. Phones that open SonoClip within earshot form a group on their own; "Share
  clipboard" sends the copied text to every phone of the group.

Built for Kiroween 2026, Skeleton Crew category: one skeleton (the SDK) and two different apps on top of it.

## Modules

| Module | Kind | Contents |
|---|---|---|
| `sonolink-core` | Kotlin/JVM | DSP, error correction, modem, packets, channel access, reliable transport, sessions, public API, simulated acoustic channels |
| `sonolink-android` | Android library | `AndroidAudioIo` (AudioRecord/AudioTrack at 48 kHz), `SonoLinkAndroid` factory, lifecycle pause/resume |
| `check-engine` | Kotlin/JVM | Check rules, bots, move log, replicated multiplayer game (`NetGame`) |
| `check-games` | Android app | `dev.sonolink.checkgames` |
| `sonoclip` | Android app | `dev.sonolink.sonoclip` |

```
check-games ──► check-engine ──► sonolink-core
     └────────► sonolink-android ──► sonolink-core
sonoclip ─────► sonolink-android ──► sonolink-core
```

## Build and test

Requirements: JDK 17 or newer (built with JDK 24), Android SDK with platform 36 (set `sdk.dir` in
`local.properties`). The Gradle wrapper downloads Gradle 9.3.1.

```powershell
.\gradlew.bat :sonolink-core:test          # modem, codecs, protocol on the simulated channel
.\gradlew.bat :check-engine:test           # Check rules, bots, multiplayer over the simulated channel
.\gradlew.bat check                        # every JVM and Android unit test
.\gradlew.bat assembleRelease              # both release APKs (R8, signed with the debug key)
```

APKs: `check-games/build/outputs/apk/release/check-games-release.apk` and
`sonoclip/build/outputs/apk/release/sonoclip-release.apk`. Both request `RECORD_AUDIO` only, never `INTERNET`.

Everything above the audio driver runs on the JVM in virtual time with fixed seeds: the protocol tests run on a
frame-level simulated room (loss, collisions, half duplex), and `SonoLinkE2eTest` runs three phones on real
waveforms with noise. On-device checks are listed in `docs/MANUAL_TESTS.md`.

## Using the SDK

```kotlin
// After the RECORD_AUDIO permission is granted.
val link = SonoLinkAndroid.create(context, SonoLinkConfig(deviceName = "Ana", appTag = 0x42))
link.start()                                     // throws SecurityException without RECORD_AUDIO

// Either create a session...
val session = link.createSession(SessionOptions(name = "Ana's table", capacity = 4))

// ...or join one that was heard nearby.
val info = link.discoveredSessions.first { it.isNotEmpty() }.first()
when (val result = link.joinSession(info)) {
    is JoinResult.Joined -> println("joined, members: ${result.session.members.value}")
    is JoinResult.Failed -> println("join failed: ${result.reason}")   // TIMEOUT, FULL, CLOSED, ...
}

// Reliable messages to everyone or to one member; the report lists who did not confirm.
val report = session.broadcast("hello".encodeToByteArray()) { progress -> println("sent $progress") }
if (!report.success) println("not delivered to ${report.failed}")

// Incoming messages (one collector).
scope.launch {
    session.incoming.collect { msg -> println("${msg.from.name}: ${msg.data.decodeToString()}") }
}

session.leave()
SonoLinkAndroid.dispose(link)                     // stops audio and releases the microphone
```

`link.events` reports members joining and leaving, a lost session and audio errors. The link pauses by itself when
the app goes to the background and resumes when it comes back. `link.estimateSendMs(bytes, recipients)` gives the
expected duration of a send, so apps can warn before long transfers.

A session can be protected with a group code: `SessionOptions(name, passphrase = "kitchen")` on the creator and
`link.joinSession(info, "kitchen")` on the others. Its messages, member lists and joins are then encrypted
(AES-128-CTR) and authenticated (truncated HMAC-SHA256); `info.protected` and `info.keyTag` tell a joiner whether
its code matches before it transmits. `SonoLinkAndroid.soundCheck(context)` plays one frame per profile and reports
which profiles the phone decodes from its own speaker (run it while no link is running).

Tests of code built on the SDK use `SimulatedRoom` (in `dev.sonolink.core.sim`) inside `runTest`:

```kotlin
val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 1, loss = 0.05)
val ana = room.device("Ana", appTag = 0x42)
val bruno = room.device("Bruno", appTag = 0x42)
```

The wire format (frame, packets, channel access, transport, sessions) is described in `docs/PROTOCOL.md`.

## Apps

**Check Games.** Practice against 1 to 5 bots, or host a table that 1 or 2 other phones join. The host's house rules
(doubling, stacking, 2 and Jack blocks, Jack on anything, 3 to 7 cards) are set in Settings and travel with the
deal. Every phone computes the deal from a shared seed and replays the same move log, so all tables are identical;
a move reaches the other phones in about 5 s (2 phones) to 7 s (3 phones). How to play is in the app.

**SonoClip.** Open the app on two or more phones; within about a minute they form one group. Copy a text, tap
"Share clipboard": the text goes to the clipboard of the other phones (or only into their history, if they choose
so). Long texts show an estimated duration and ask first; texts marked sensitive by Android ask first, unless the
group uses a code. A group code in Settings makes the group private and encrypted: only phones with the same code
join it. "Share every copy" sends each new text you copy while SonoClip is open (or copied elsewhere, when you come
back to SonoClip), except sensitive texts and texts that would take a minute or more. Clipboard contents are never
written to disk or to the log.

## Limits

- Sound is slow: about 200 bit/s on air, about 15 bytes/s of payload for long texts, about 1 s for a short frame.
- Range is a table, not a room; phones must hear each other directly (no relaying).
- The microphone runs only while an app is in the foreground.
- Without a group code, anyone in earshot with a compatible receiver can read the messages (Check Games tables have
  no code). With a code, headers and beacons stay in clear and weak codes can be guessed offline from the beacon key
  tag (`docs/PROTOCOL.md` §6).
- Check Games is not cheat-proof: hands are computed on every phone and only hidden by the UI.
- Some phones roll off above 19 kHz; switch both phones to the Audible profile (about 5 kHz) in Settings if frames
  do not get through.

## Project layout

Specs, task lists and the roadmap are in `.kiro/specs/`; the steering files that define conventions are in
`.kiro/steering/`. All code was written for this project.
