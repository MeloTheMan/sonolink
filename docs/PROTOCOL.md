# SonoLink protocol

This document describes what SonoLink sends over the air, from the waveform up to sessions. The authoritative
design, with the reasons behind each number, is `.kiro/specs/sonolink-sdk/design.md`; this file is the reference
for someone writing a compatible implementation or debugging a capture.

```
 App message (bytes)
   Session        discovery, join, member list, heartbeats, leave
   Transport      fragments of 56 bytes, windows of 8, bitmap ACKs, retries, dedup
   Packet         10-byte header + payload + CRC-16
   Channel access carrier sense, DIFS, random backoff, ACK slots, reservations
   Frame          chirp sync + coded header + coded body, two-tone FSK in a 2 kHz band
 Audio            48 kHz mono, speaker to microphone
```

## 1. Frame (physical layer)

| Parameter | Value |
|---|---|
| Sample rate | 48,000 Hz, mono |
| Symbol | 960 samples (20 ms): 768 tone samples with 48-sample raised-cosine ramps, then 192 silent guard samples |
| Tones | 32 bins of 62.5 Hz from bin b0. Group A = b0..b0+15, group B = b0+16..b0+31; one tone per group per symbol |
| Bits | 8 coded bits per symbol (4 per group, Gray-coded tone index): 400 coded bit/s, 200 bit/s after coding |
| Sync | linear chirp over the band, 2,048 samples, 10 % taper, then 384 silent samples |
| Header | `[length][CRC-8(length)]`, convolutional code, 44 bits padded to 48, interleaved over 6 symbols |
| Body | `length` bytes (1..160), PN9 scrambler, convolutional code with tail: `16·length + 12` bits, padded to a multiple of 8, interleaved |
| Tail | 480 silent samples |
| Level | chirp at the output level (default 0.5 of full scale), each tone at half of it |

| Profile | b0 | Band | Use |
|---|---|---|---|
| `ULTRASONIC_ROBUST` (default) | 284 | 17,750 to 19,687.5 Hz | inaudible to most adults |
| `AUDIBLE_ROBUST` | 64 | 4,000 to 5,937.5 Hz | phones whose speaker or microphone cuts the high band |

All phones of a session must use the same profile.

Coding chain:

- **Scrambler**: PN9 (x⁹ + x⁵ + 1, seed 0x1FF) XOR on body bytes.
- **Convolutional code**: K = 7, generators 171 and 133 (octal), rate 1/2, 6 zero tail bits; soft-decision Viterbi
  on the receiver (positive soft value means bit 1).
- **Interleaver**: coded bit `i` of `N = 8·S` goes to symbol `i mod S`, slot `i div S`, so one lost symbol costs
  isolated bits only.
- **Gray mapping** of the 4-bit tone index: a one-bin frequency error flips one bit.

Airtime in samples: `2048 + 384 + 6·960 + ceil((16·L + 12) / 8)·960 + 480`. Examples: a 16-byte ACK takes 0.86 s,
a 32-byte game move 1.50 s, an 87-byte full fragment 3.7 s.

Receiver: band-pass FIR, normalized correlation envelope against the analytic chirp (threshold 0.40), Goertzel
energies at the 32 bins per symbol, median noise estimate, soft bits clipped to ±8, header CRC-8 check, body
decode. The receiver also reports the channel busy from an in-band energy detector (8 dB over the median floor)
and, once a header is decoded, until the end of the announced frame.

## 2. Packet

```
 byte 0        byte 1   2..3         4..5     6..7    8..9       10..n-3     n-2..n-1
[ver:2|type:6][flags]  [session id] [source] [dest]  [sequence] [payload..] [CRC-16]
```

Big-endian. Version 1. `dest = 0xFFFF` is broadcast. Addresses are 16-bit, random in `0x0001..0xFFFE`.

Flags: bit 0 `ACK_REQUEST`, bit 1 `SEALED`, bit 2 `MORE` (another fragment of this burst follows), bits 4 to 6
`ackSlots` (0 to 7 ACK slots follow this frame), bits 3 and 7 reserved (zero; a packet with them set is dropped).

| Type | Id | Reliable | Payload |
|---|---|---|---|
| `BEACON` | 1 | no | appTag(1) flags(1: open, protected) members(1) capacity(1) ageSec(2) keyTag(2) nameLen(1) name(≤ 16 UTF-8 bytes) |
| `JOIN_REQUEST` | 2 | retried | nameLen(1) name(≤ 16) |
| `JOIN_REJECT` | 3 | no | reason(1): 1 FULL, 2 CLOSED |
| `MEMBERS` | 4 | yes | version(2) flags(1: open) capacity(1) count(1), then per member address(2) nameLen(1) name, in join order |
| `HEARTBEAT` | 5 | no | membersVersion(2) membersHash(2) |
| `LEAVE` | 6 | sent twice | empty |
| `DATA` | 7 | yes | app message fragment (section 4) |
| `ACK` | 8 | no | sequence(2) windowStart(1) bitmap(1) |

A malformed packet (bad CRC, unknown version or type, short payload) is dropped without an exception.

## 3. Channel access

One transmission at a time per device. Three priorities:

| Priority | Rule |
|---|---|
| `RESPONSE` (ACK) | Sent at its slot; if the channel is busy, wait up to 300 ms for idle, else drop. |
| `BURST` (2nd and later fragment of a burst) | 60 ms after the previous frame, no carrier sense. |
| `NORMAL` | Wait for 180 ms of idle (DIFS) and no reservation, then count down a random backoff of `[0, cw)` slots of 150 ms, frozen while busy; an interrupted countdown resumes after a new DIFS with `[0, 2·cwMin)` extra slots. |

The contention window starts at 4 slots, doubles after each round without a complete ACK set (cap 32) and resets
on success. Any device that hears a frame with `ackSlots > 0`, in any session, reserves the channel until
`frameEnd + SIFS + ackSlots · ackSlotMs`, so third parties do not talk over the ACKs.

## 4. Transport

`DATA` and `MEMBERS` payload:

```
[fragIndex(1)][fragCount(1)] [if ACK_REQUEST: recipientCount(1) recipient addresses(2 each)] [chunk ≤ 56 bytes]
```

Messages of up to 4,096 bytes (74 fragments).

Sending: fragments go out in windows of 8. For each window, up to 6 rounds:

1. Send the window as one burst (first round), or only what known recipients still miss (later rounds). When only
   silent recipients remain, send one probe fragment to collect their bitmaps. The last frame of the burst carries
   `ACK_REQUEST`, `ackSlots = n` and the `n` recipients that still miss something.
2. Recipient at rank `r` answers with `ACK(sequence, windowStart, bitmap)` at `frameEnd + SIFS (120 ms) + r ·
   ackSlotMs`, where `ackSlotMs = airtime(ACK) + 350 ms`.
3. The sender waits until every ACK is in or the last slot has passed, then merges the bitmaps.

Recipients still missing fragments after 6 rounds are reported in `DeliveryReport.failed` and dropped from later
windows. Receivers reassemble by (session, source, sequence), deliver once, remember 256 completed keys (a duplicate
is re-acknowledged but not delivered again) and drop incomplete messages after 60 s of silence.
`broadcastUnreliable` sends a single `DATA` frame (≤ 56 bytes) with no ACK.

## 5. Sessions

- **Session id**: random 16-bit, distinct from the sessions heard.
- **Advertiser**: the member with the lowest address. It beacons 0.5 to 1 s after the session opens, then every
  10 s ± 2 s while open, and answers joins. When it leaves, the next lowest address takes over.
- **Discovery**: beacons with the configured app tag fill `discoveredSessions` (entries expire after 35 s).
- **Join**: `JOIN_REQUEST` to the advertiser of the latest beacon, every 4 s, 3 retries. The member that receives it
  checks capacity and the open flag, appends the joiner, bumps the members version and sends `MEMBERS` reliably to
  everyone. The joiner is in when it receives a `MEMBERS` list containing its address. Failures: `TIMEOUT`, `FULL`,
  `CLOSED`, `WRONG_PASSPHRASE`.
- **Member list**: join order plus a version; a higher version replaces the local list. Hash = CRC-16 of the
  encoded list.
- **Heartbeat**: after 20 s ± 3 s without sending, a device sends `HEARTBEAT(version, hash)`. The advertiser resends
  `MEMBERS` (at most every 10 s) when a heartbeat disagrees with its list.
- **Liveness**: a member silent for 60 s is removed (`MemberLeft(TIMEOUT)`). A device that receives a newer list
  without its own address gets `SessionLost(REMOVED)`.
- **Leave**: `LEAVE` twice, 300 ms apart; receivers remove the member at once.

## 6. Security

Optional, per session: `SessionOptions(passphrase = "...")` creates a protected session, and
`joinSession(info, passphrase)` joins one (package `dev.sonolink.core.security`).

- PBKDF2-HMAC-SHA256, 10,000 iterations, salt `"SonoLink/v1/" + appTag`, giving a 16-byte AES key and a 16-byte MAC
  key (`PassphraseCipher`, derived once per session).
- Sealed types: `JOIN_REQUEST`, `MEMBERS`, `HEARTBEAT`, `LEAVE`, `DATA`. `BEACON`, `JOIN_REJECT` and `ACK` stay in
  clear. A sealed packet has the `SEALED` flag set.
- Sealed payload = `nonce(4) ‖ AES-128-CTR(payload) ‖ HMAC-SHA256(header ‖ nonce ‖ ciphertext)[0..6)`, IV =
  `nonce ‖ source ‖ 0…0`; the header is taken with `SEALED` already set, so flags, addresses and sequence are
  authenticated. 10 bytes of overhead per packet (the send estimate counts them).
- A sealed packet that does not authenticate, or a clear packet of a sealed type in a protected session, is dropped
  silently (its ACK slots are still reserved).
- Beacons of protected sessions carry a 2-byte key tag (`HMAC-SHA256(macKey, "key-tag")[0..2)`). A joiner whose key
  tag differs gets `WRONG_PASSPHRASE` without transmitting; a wrong code with a colliding tag ends in `TIMEOUT`.
- Known limits: one shared key per session; headers and beacons in clear (session name, member count, addresses);
  no replay window (a recorded frame replayed later is deduplicated only while its key is in the 256-entry LRU);
  nonces are random 32-bit values, so after tens of thousands of packets from one sender a repeated nonce reuses
  an AES-CTR keystream (far beyond a card game or a few clips, but not suited to long-lived sessions); and the key
  tag allows offline guessing of weak codes.

Without a passphrase, anyone in earshot with a compatible receiver can read every message. Do not send secrets in
unprotected sessions.

## 7. Limits

- Throughput: about 200 bit/s on air, roughly 15 bytes/s of payload for long messages once ACKs and gaps are
  counted. A short frame takes about 1 s; a confirmed 2,000-byte text to three phones took 207 s at 10 % loss in
  simulation.
- Range: a table (tens of centimetres to about 2 m), depending on the speaker, the volume and the room.
- Half duplex: a phone does not hear while it plays.
- Session size: 8 members (7 ACK slots). Check Games caps tables at 3 phones because a move to 3 others takes about
  10 s.
- One session per `SonoLink` instance. No routing: every member must hear every other member.
- Foreground only: the Android layer releases the microphone when the app goes to the background.
- Two established groups in the same room stay separate (SonoClip only merges lone phones).

## 8. App payloads

Apps define their own messages inside `DATA`; the SDK never looks at them.

- **Check Games** (app tag `0x20`): `START` (game id, seed, house rules, seat order), `ENTRY` (one move, 9 bytes for
  a single card), `SYNC_REQUEST`, `LOG`, `STATUS`. Every phone replays the same log from the same seed, so the
  table is identical everywhere. Spec: `.kiro/specs/check-games/design.md` §7.
- **SonoClip** (app tag `0x10`): `[version = 1][flags: compressed, sensitive][text]`, raw Deflate kept only when it
  is smaller, at most 10,000 characters and 2,048 encoded bytes. Spec: `.kiro/specs/sonoclip/design.md` §2.
