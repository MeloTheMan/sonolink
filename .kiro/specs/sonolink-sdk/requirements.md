# Requirements: SonoLink SDK

## Introduction

The SonoLink SDK lets Android apps on nearby phones exchange data through sound. It has two modules:
`sonolink-core` (pure Kotlin: signal processing, error coding, packets, channel access, reliable transport,
sessions, security, public API, simulated media) and `sonolink-android` (audio capture and playback, lifecycle,
factory). Check Games and SonoClip are its only clients in this submission.

The scope is deliberately small: one architecture (peer-to-peer with carrier sense), two acoustic profiles, sessions
of up to 8 members, messages up to 4 KB.

## Glossary

- **Profile**: a set of modem parameters (frequency band, tones, timing). `ULTRASONIC_ROBUST` (default) and
  `AUDIBLE_ROBUST` (fallback).
- **Frame**: one acoustic transmission: sync chirp, header, coded body. Carries one packet.
- **Packet**: the binary unit above the modem: header (type, flags, session, source, destination, sequence),
  payload, CRC-16.
- **Address**: a random 16-bit device identifier chosen at start-up. `0xFFFF` is broadcast, `0x0000` is invalid.
- **Session**: a named group of devices with a 16-bit id, an app tag and an optional passphrase.
- **App tag**: one byte that keeps apps apart (Check Games `0x20`, SonoClip `0x10`).
- **Advertiser**: the session member with the lowest address; it sends the session beacons and answers joins.
- **Simulated medium**: a JVM implementation of the acoustic channel, at waveform level (real samples) or at frame
  level (whole frames with airtime, latency, loss and collisions), driven by virtual time.
- **Virtual time**: the `kotlinx-coroutines-test` scheduler clock; delays complete instantly in wall time.

## Requirements

### Requirement 1: Project build

**User story:** As the developer, I want a Gradle build that compiles all modules and runs all JVM tests from the
command line, so that every task can be verified the same way.

1. THE build SHALL use the Gradle wrapper 9.3.1, a version catalog, and the five modules `sonolink-core`,
   `sonolink-android`, `check-engine`, `check-games`, `sonoclip`.
2. WHEN `gradlew :sonolink-core:test` runs THE build SHALL execute the core unit tests on the JVM without an Android
   device or emulator.
3. THE `sonolink-core` module SHALL NOT depend on any Android artifact.
4. THE `sonolink-android` module SHALL expose `sonolink-core` as an `api` dependency.

### Requirement 2: Signal processing primitives

**User story:** As the modem, I need FFT, tone energy measurement and chirp generation, so that frames can be
produced and detected.

1. THE core SHALL provide an in-place radix-2 complex FFT and its inverse for power-of-two sizes up to 16384.
2. WHEN the FFT of a pure tone at an exact bin frequency is computed THE result SHALL put at least 99 % of the
   energy in that bin and its mirror.
3. THE core SHALL compute the energy of a given frequency over a sample window (Goertzel) with a relative error
   below 1 % against the FFT bin energy.
4. THE core SHALL generate a linear chirp between two frequencies with raised-cosine edges, at 48 kHz.

### Requirement 3: Error detection and correction

**User story:** As the modem, I need error detection and forward error correction, so that frames survive noise and
corrupted frames are rejected.

1. THE core SHALL provide CRC-8 (polynomial 0x07) and CRC-16/CCITT-FALSE (polynomial 0x1021, init 0xFFFF) with
   standard check values (`"123456789"` gives 0xF4 and 0x29B1).
2. THE core SHALL provide a convolutional encoder (K=7, generators 171 and 133 octal, rate 1/2, zero tail) and a
   soft-decision Viterbi decoder.
3. WHEN up to 5 % of coded bits arrive with the wrong sign at random positions on a soft channel (Gaussian soft
   values, as produced by the demodulator) THE Viterbi decoder SHALL recover the original bytes in at least 99 % of
   200 seeded trials of 40-byte blocks; WITH hard (full-confidence) flips it SHALL do so up to 2 % of coded bits.
4. THE core SHALL provide a block interleaver whose de-interleaving is the exact inverse, and a scrambler (XOR with
   a fixed LFSR sequence) that is its own inverse.
5. WHEN a burst of up to 16 consecutive coded bits is erased (soft value 0) after interleaving THE decoder SHALL
   still recover the original bytes.

### Requirement 4: Modem (frame modulation and demodulation)

**User story:** As the SDK, I want to turn a packet of bytes into a sound and back, so that phones can exchange
packets acoustically.

1. THE modem SHALL modulate a byte array of 1 to 160 bytes into a 48 kHz mono float waveform made of a sync chirp,
   a coded header that carries the body length, and a coded body.
2. THE modem SHALL support the profiles `ULTRASONIC_ROBUST` (tones from 17,750 Hz to 19,687.5 Hz) and
   `AUDIBLE_ROBUST` (tones from 4,000 Hz to 5,937.5 Hz).
3. THE modulated waveform SHALL keep at least 95 % of its energy inside the profile band, and its peak amplitude
   SHALL NOT exceed the configured output level.
4. THE modem SHALL report the exact airtime of a frame of a given length before modulating it.
5. WHEN a frame is placed at a random offset in a buffer with white noise at 10 dB in-band SNR THE demodulator SHALL
   return the original bytes.
6. WHEN the received frame is attenuated to 5 % amplitude, delayed by a fractional offset, convolved with an echo
   (reverberation taps up to 30 ms) or shifted by up to ±15 Hz THE demodulator SHALL return the original bytes.
7. IF the decoded header CRC-8 does not match THEN THE demodulator SHALL drop the frame and report a failed
   detection instead of a packet.
8. WHEN 60 s of noise without any frame are processed THE demodulator SHALL report no frame.

### Requirement 5: Streaming reception and channel activity

**User story:** As the radio, I want to decode frames from a continuous microphone stream and know when the channel
is busy, so that devices avoid talking over each other.

1. THE streaming receiver SHALL accept sample chunks of any size and emit each frame exactly once.
2. WHEN a frame header has been decoded THE receiver SHALL publish that the channel is busy until the computed end
   of that frame.
3. WHILE the in-band energy is more than 8 dB above the running noise floor THE receiver SHALL report the channel
   as busy.
4. WHEN 10 frames separated by random gaps of 0.2 s to 2 s are embedded in 30 s of noise THE receiver SHALL decode
   all 10 with no duplicates and no extra frames.

### Requirement 6: Radio and simulated media

**User story:** As a protocol developer, I want one `Radio` interface with a real modem implementation and
simulated implementations, so that the protocol is tested on the JVM in virtual time.

1. THE core SHALL define an `AudioIo` interface (a flow of input sample chunks, a suspending `play`) and a `Radio`
   interface (transmit a frame, flow of received frames, channel state, airtime).
2. THE core SHALL provide `ModemRadio`, which implements `Radio` on top of any `AudioIo` and ignores frames it
   hears while it is transmitting itself.
3. THE core SHALL provide a waveform-level `SimulatedAudioMedium` that mixes the outputs of several nodes with
   per-link delay and attenuation plus additive noise, and feeds each node's input, in virtual time.
4. THE core SHALL provide a frame-level `SimulatedFrameMedium` with realistic airtime (same formula as the modem),
   audio latency, per-link loss probability, half-duplex (a transmitting node hears nothing) and collisions
   (overlapping frames at a receiver are both lost).
5. WHEN the same seed is used THE simulated media SHALL produce the same losses and the same timing.

### Requirement 7: Packets

**User story:** As the protocol, I want a compact packet format with integrity checks, so that every layer above the
modem works with typed packets.

1. THE packet header SHALL contain version, type, flags, session id, source address, destination address and
   sequence number, in 10 bytes, followed by the payload and a CRC-16.
2. IF the CRC-16 of a received packet does not match THEN THE packet decoder SHALL discard it.
3. THE packet decoder SHALL NOT throw on any input byte array.
4. WHEN a packet is received from the device's own address THE stack SHALL ignore it.

### Requirement 8: Channel access

**User story:** As a device in a room with other devices, I want to wait for a free channel before transmitting,
so that frames rarely collide.

1. BEFORE transmitting a normal-priority frame THE device SHALL wait until the channel has been idle for 180 ms and
   then for a random backoff whose countdown freezes while the channel is busy.
2. THE backoff window SHALL double after each failed delivery attempt, up to a configured maximum, and return to
   its minimum after a success.
3. Acknowledgements SHALL be sent at their computed slot without backoff.
4. WHEN 3 devices of the frame-level simulator each start a broadcast at the same instant THE three messages SHALL
   all be delivered to all members.

### Requirement 9: Reliable transport

**User story:** As an app, I want to send a message to one member or to all members and know who received it, so
that I can rely on delivery.

1. THE transport SHALL split messages of up to 4,096 bytes into fragments of at most 56 bytes (at most 74
   fragments), send them in bursts of at most 8, and reassemble them in order on reception.
2. AFTER each burst THE recipients SHALL acknowledge with a bitmap of received fragments, each in a time slot given
   by its rank in the recipient list carried by the last fragment of the burst.
3. WHEN fragments are missing THE sender SHALL resend only the missing fragments, to the recipients that miss them,
   up to a configured number of rounds (default 6).
4. WHEN a sending attempt ends THE transport SHALL return a `DeliveryReport` listing the recipients that received
   the whole message and those that did not.
5. THE receiver SHALL deliver each message once, identified by (session, source, sequence), and SHALL acknowledge
   duplicates again without delivering them.
6. IF a partially received message gets no new fragment for 60 s THEN THE receiver SHALL drop it.
7. WHEN the caller cancels a send THE transport SHALL stop transmitting it within one frame.
8. THE transport SHALL report progress (fragments confirmed by all recipients over the total) during a send and
   SHALL estimate the duration of a send from its size and number of recipients.
9. WHEN a 2,000-byte message is broadcast to 3 recipients over the frame-level simulator with 10 % loss per link
   THE report SHALL show all 3 recipients as delivered.

### Requirement 10: Discovery and sessions

**User story:** As an app, I want to see nearby sessions of my app, create one, join one and keep an up-to-date
member list, so that users can form a group.

1. WHILE a session is open THE advertiser SHALL broadcast a beacon every 10 s ± 2 s with the session id, app tag,
   name, member count, capacity, age, open and protected flags, and a key tag when protected.
2. THE SDK SHALL expose the discovered sessions of the configured app tag as a state flow, and SHALL remove a
   session that has not been heard for 35 s.
3. WHEN a device joins a session THE SDK SHALL send a join request to the advertiser and retry it up to 3 times;
   THE advertiser SHALL answer with the full member list delivered reliably to all members.
4. IF the session is full or closed THEN THE advertiser SHALL answer with a rejection reason; IF no answer arrives
   after the retries THEN THE join SHALL fail with `TIMEOUT`.
5. WHILE in a session THE device SHALL send a heartbeat carrying a hash of its member list when it has sent nothing
   for 20 s; WHEN hashes differ THE advertiser SHALL resend the member list.
6. WHEN a member has not been heard for 60 s THE other members SHALL remove it and emit a `MemberLeft` event.
7. WHEN a device leaves a session THE SDK SHALL broadcast a leave packet twice and the others SHALL remove it at once.
8. THE app SHALL be able to close a session to new members (stopping beacons) and reopen it.
9. WHEN two sessions with different ids share the same room THE members of one session SHALL NOT deliver the other
   session's messages.

### Requirement 11: Security (optional, first group of the cut list in `ROADMAP.md`)

**User story:** As a user with a group code, I want the messages of my session to be unreadable and unforgeable for
devices without the code.

1. WHERE a session has a passphrase THE SDK SHALL derive keys with PBKDF2-HMAC-SHA256 (10,000 iterations, salt
   derived from the app tag) and seal data, member lists, joins, leaves and heartbeats with AES-128-CTR and an
   HMAC-SHA256 tag truncated to 6 bytes over the header, nonce and ciphertext.
2. IF a sealed packet fails authentication THEN THE device SHALL drop it silently.
3. WHEN a device joins a protected session with a wrong passphrase THE join SHALL fail (`TIMEOUT` or
   `WRONG_PASSPHRASE` when detectable) and the device SHALL NOT receive any message of that session.
4. THE beacon of a protected session SHALL carry a 16-bit key tag derived from the key, so that a device can tell
   which discovered sessions match its passphrase without trying to join.

### Requirement 12: Public API

**User story:** As an app developer, I want a small coroutine-based API, so that I can integrate the SDK in a few
lines.

1. THE core SHALL expose `SonoLink` (start, stop, discovered sessions, create session, join session, events) and
   `Session` (id, info, self, members, incoming messages, `send`, `broadcast`, `broadcastUnreliable` for single-frame
   hints without acknowledgement, open/close, `leave`).
2. THE API SHALL be the same whether it runs on `ModemRadio` or on a simulated radio.
3. THE API SHALL emit events for member joined, member left, session lost and link errors.
4. `SonoLinkConfig` SHALL have defaults usable as-is, with the device name, profile, output level and timing
   constants configurable.

### Requirement 13: Android integration

**User story:** As an Android app, I want one call that builds a working `SonoLink` on the phone's speaker and
microphone and handles the app lifecycle.

1. `SonoLinkAndroid.create(context, config)` SHALL build the full stack on `AndroidAudioIo` at 48 kHz mono.
2. IF `RECORD_AUDIO` is not granted THEN starting the link SHALL throw a `SecurityException` with a clear message.
3. THE capture SHALL use the `UNPROCESSED` source when the device supports it and `VOICE_RECOGNITION` otherwise.
4. WHEN the process goes to the background THE SDK SHALL stop capture and playback, and WHEN it returns to the
   foreground THE SDK SHALL resume them, keeping the session state.
5. THE SDK SHALL NOT change the system volume; it SHALL expose the current media volume ratio so apps can warn.
6. (Optional, cut first) THE SDK SHALL offer a sound check that plays one frame per profile and reports which
   profiles the device decodes from its own speaker.

### Requirement 14: End-to-end confidence

**User story:** As the developer, I want one test that runs the whole stack over real waveforms, so that the layers
are known to fit together.

1. WHEN three nodes run `SonoLink` over `ModemRadio` and the `SimulatedAudioMedium` THE second and third nodes SHALL
   join the first one's session and receive a broadcast message from it.
