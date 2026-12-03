---
inclusion: always
---

# Product: SonoLink

## What it is

SonoLink is an Android SDK that lets nearby phones exchange data **through sound**: speaker to microphone,
in the near-ultrasonic band (about 17.7 to 19.7 kHz), with no Internet, Wi-Fi, Bluetooth, pairing or server.
Two apps built on the SDK show what it can do:

| Deliverable | What the user gets |
|---|---|
| **SonoLink SDK** | A pure-Kotlin core (signal processing, protocol, sessions) plus a thin Android audio layer. An app joins a "session" of nearby phones and sends reliable messages to one member or to all. |
| **Check Games** | The Cameroonian *Check* shedding card game (54 cards, 7, Joker, Ace, Jack, 2 and the CHECK call). Play alone against bots, or with 2 to 4 phones on a table, each move travelling by sound. |
| **SonoClip** | A shared clipboard. Phones that open SonoClip within range form a group on their own; "Share clipboard" sends the copied text to every phone in the group. |

## Hackathon context

Kiroween 2026, **Skeleton Crew** category: one lean, reusable skeleton (the SDK) and two distinct apps built from it.
The submission deadline is **2026-12-04 14:00 PT**. A smaller feature set that works and is tested beats a larger
one that is broken.

## Users and situations

- Friends around a table who want to play cards on their phones without a network (travel, power cuts, no data plan).
- Someone who wants to move a link, an address or a paragraph to the phone next to them, without accounts or cables.
- Android developers who want a drop-in "talk to the phones next to me" building block.

## Product principles

1. **Offline by construction.** The apps never request the `INTERNET` permission. `RECORD_AUDIO` is the only
   runtime permission.
2. **Respect the device.** The SDK never changes the system volume; apps may suggest turning the media volume up.
   The microphone is used only while an app is in the foreground.
3. **Honest about speed.** Sound is slow: roughly 1 s for a short frame, about 5 s for a confirmed move to three
   phones, and about 15 bytes/s of payload for long texts. Apps show progress and estimated durations, and ask before long transfers.
4. **Apps never see the wire.** App code talks to a `Session`; it never deals with frames, tones or retries.
5. **Deterministic and testable.** Everything above the audio driver runs on the JVM against a simulated acoustic
   channel, in virtual time, with fixed random seeds.

## Non-goals (out of scope for this submission)

- Other demo apps (SonoShare, other games), a desktop node, a hardware bench.
- Coordinated (time-slotted) architecture, coordinator election, mesh routing, distance measurement.
- Background operation (foreground service), file transfer, resuming interrupted transfers.
- Publishing to an app store (release APKs are signed with the debug key).

## Definition of success for the demo

1. Two or more phones on a table play a full game of Check by sound, and every phone shows the same table.
2. A text copied on one phone appears in the clipboard of the other phones of the SonoClip group.
3. Both apps install from their release APKs and run without any network.
4. `gradlew` runs the full JVM test suite green: codecs, modem, protocol over the simulated channel, Check rules.
