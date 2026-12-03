# Design: SonoLink SDK

## 1. Overview

```
 App (Check Games, SonoClip)
   │  SonoLink / Session  (api)                      coroutine API, events, config
   ▼
 SessionManager (session)                            discovery, beacons, join, members, heartbeats, leave
   ▼
 Transport (transport)                               fragments, bursts, bitmap ACKs, retries, dedup, reports
   ▼                    ▲
 SessionCipher (security, optional) ── seals payloads ─┘
   ▼
 PacketCodec (packet)                                10-byte header + payload + CRC-16
   ▼
 ChannelAccess (mac)                                 carrier sense, DIFS, backoff, ACK slots, reservations
   ▼
 Radio (radio) ───────────────┬──────────────────────────────┐
   ModemRadio                 │ SimRadio                      │
   ├ FrameModulator (phy)     │ (sim: SimulatedFrameMedium)   │
   ├ StreamingReceiver (phy)  │ frames, airtime, loss,        │
   └ AudioIo ───────┐         │ half-duplex, collisions       │
        ├ AndroidAudioIo (sonolink-android)                   │
        └ SimulatedAudioIo (sim: SimulatedAudioMedium, real waveforms)
```

Everything above `AudioIo` is in `sonolink-core` and runs on the JVM. One `SonoLink` instance holds at most one
session at a time (enough for both apps, and much simpler).

## 2. Time, randomness, threading

- `fun interface Clock { fun nowMs(): Long }`. Android: `SystemClock.elapsedRealtime()`. Tests:
  `{ testScheduler.currentTime }`.
- Every component takes `scope: CoroutineScope`, `clock: Clock`, `random: Random` through a small internal
  `Env(scope, clock, random, logger)` object built by `SonoLink`.
- Tests use `runTest` and put long-running loops in `backgroundScope` so the test ends cleanly.
- `SonoLogger` interface (`debug`, `warn`), no-op by default; Android bridges it to `android.util.Log`. Never log
  payload bytes.

## 3. Physical layer

### 3.1 Parameters (shared by both profiles)

| Parameter | Value |
|---|---|
| Sample rate | 48,000 Hz, mono, float samples in [-1, 1] |
| Symbol | 960 samples (20 ms): 768 tone samples (48-sample raised-cosine ramp at each edge) + 192 silent guard |
| Analysis window | the 768 tone samples; bin spacing 48000 / 768 = 62.5 Hz |
| Tones | 32 consecutive bins: group A = bins b0..b0+15, group B = b0+16..b0+31; one tone per group per symbol |
| Bits per symbol | 8 coded bits (4 per group, Gray-coded tone index); 400 coded bit/s, 200 bit/s after rate 1/2 |
| Sync | linear chirp over the 32-tone band, 2,048 samples, 10 % raised-cosine taper, then 384 silent samples |
| Header | `[length][CRC-8(length)]` → convolutional code → 44 bits, padded to 48 → interleaver (6 symbols) → 6 symbols |
| Body | `length` bytes (1..160) → scrambler → convolutional code with tail → `16·length + 12` bits, padded to a multiple of 8 → interleaver → symbols |
| Tail | 480 silent samples after the last symbol |
| Output level | default 0.5 of full scale; chirp at full level, each tone at level / 2 |

| Profile | First bin b0 | Band |
|---|---|---|
| `ULTRASONIC_ROBUST` (default) | 284 | 17,750 – 19,687.5 Hz |
| `AUDIBLE_ROBUST` | 64 | 4,000 – 5,937.5 Hz |

In-band, for energy and SNR measurements (modulator test, band-pass of the sync normalization, energy detector):
first tone − 125 Hz to last tone + 125 Hz (two bins of margin, so edge tones keep their main lobe).
Padding bits (header 44 → 48, body to a multiple of 8) are zeros; the receiver ignores them.

Airtime in samples: `2048 + 384 + 6·960 + ceil((16·L + 12) / 8)·960 + 480`.
Examples: 16-byte ACK packet 0.86 s, 32-byte game move 1.50 s, 87-byte full fragment 3.7 s.

### 3.2 Coding chain

- **Scrambler**: PN9 (x⁹ + x⁵ + 1, seed 0x1FF), XOR on body bytes; avoids long runs of the same tone.
- **Convolutional code**: K = 7, generators 171/133 octal, rate 1/2, 6 zero tail bits. **Viterbi**: soft input
  (float, positive means bit 1), 64 states, full traceback per block (blocks are short).
- **Interleaver** ("symbol spread"): coded bit `i` of `N = 8·S` goes to symbol `i mod S`, slot `i div S`.
  Consecutive coded bits land in different symbols, so one lost symbol costs isolated bits only.
- **Gray mapping** of the 4-bit tone index, so a one-bin frequency error flips one bit.

### 3.3 Demodulation

1. **Sync**: normalized cross-correlation of the stream with the chirp template (FFT overlap-save, block 4,096,
   hop 1,024). Normalization by template energy × in-band energy of the segment (band-pass in the FFT domain), so
   out-of-band noise (speech, music) cannot create peaks. Threshold 0.40 (configurable). The peak is the maximum
   over the following 2,048 samples; frame start = peak position.
   Implementation: a 513-tap Blackman-windowed band-pass FIR over the in-band region (overlap-save, block 4,096),
   then the correlation envelope against the analytic chirp (overlap-save, block 4,096, hop 2,048), so the
   result is insensitive to the phase and polarity of the acoustic path.
2. **Tone energies**: Goertzel at the 32 bins on each 768-sample window.
3. **Noise estimate**: median of all non-maximum bin energies over the symbols decoded so far.
4. **Soft bits**: for each bit of a group, `(max E over tones with bit = 1 − max E over tones with bit = 0) / noise`,
   clipped to ±8.
5. **Header** decode → CRC-8 check → length → **body** decode → descramble.
6. Reverberation fallback (only if the echo test fails): subtract `α · E_previous_symbol(bin)` from each energy,
   with α measured from the guard interval.

### 3.4 Streaming receiver and channel activity

- Ring buffer of 2 s. States: `SEARCHING → HEADER → BODY → SEARCHING`. After a failed header, resume search 2,048
  samples after the false peak; after a frame, resume at its end.
- Emits `RxFrame(bytes, startMs, endMs)` and publishes `ChannelState(busy, busyUntilMs)`.
- **Energy detector**: in-band energy per 20 ms block; noise floor = median of the last 100 blocks; busy while the
  block energy exceeds floor × 6.3 (8 dB).
- **Length-based busy**: once a header is decoded, `busyUntil = frameStart + airtime(length)`.

## 4. Radio and audio abstraction

```kotlin
public interface AudioIo {
    public val sampleRate: Int                       // always 48_000 here
    public val input: Flow<FloatArray>               // microphone chunks, any size
    public suspend fun play(samples: FloatArray)     // returns when the samples have been played
    public suspend fun start(); public suspend fun stop()
}

public interface Radio {
    public val profile: Profile
    public val received: Flow<RxFrame>
    public val channel: StateFlow<ChannelState>
    public fun airtimeMs(length: Int): Long
    public suspend fun transmit(frame: ByteArray)    // suspends for the whole airtime
    public suspend fun start(); public suspend fun stop()
}
```

- `ModemRadio(audioIo, profile, outputLevel, env)`: modulates and plays; feeds the input stream into a
  `StreamingReceiver`. While transmitting (plus 150 ms) it suppresses the channel-busy signal caused by its own
  sound and drops frames whose start falls inside its own transmission.
- `SimulatedAudioMedium(clock, noiseRms, seed, outputLatencyMs = 40)` (48 kHz): `node(name)` returns a `SimulatedAudioIo`. `link(a, b, gain,
  delayMs)` sets the path (default gain 0.3, delay 2 ms, self-path gain 1.0). Output samples are scheduled at
  `now + outputLatencyMs`; every node's input loop emits 960-sample chunks every 20 ms of virtual time containing
  the sum of all scheduled samples times link gains plus Gaussian noise.
- `SimulatedFrameMedium(seed, defaultLoss, latencyMs = 120, airtime = profile formula)`: `radio(name)` returns a
  `SimRadio`. A transmission occupies `[t0 + latency, t0 + latency + airtime]`. A receiver gets the frame at its
  end unless: the link drops it (seeded random), the receiver transmitted during that interval, or another
  audible transmission overlapped it at that receiver. Channel state at a node is busy while any audible
  transmission is on air. `setLoss(a, b, p)` and `setAudible(a, b, false)` shape the room.

## 5. Packets

```
 byte 0        byte 1   2..3        4..5     6..7     8..9      10..n-3    n-2..n-1
[ver:2|type:6][flags]  [session id][source] [dest]   [sequence][payload…] [CRC-16]
```

- Version 1. `dest = 0xFFFF` for broadcast. Session id 0 means "no session" (not used by these types).
- Flags: bit 0 `ACK_REQUEST`, bit 1 `SEALED`, bit 2 `MORE` (another fragment of this burst follows),
  bits 4–6 `ackSlots` (number of ACK slots that follow this frame, 0–7), bits 3 and 7 reserved (zero).
- `ackSlots` is in the clear header so every device that hears the frame, from any session, can reserve the
  channel for the ACKs: `reservedUntil = frameEnd + sifs + ackSlots · ackSlotMs`.

| Type | Id | Reliable | Sealed if protected | Payload |
|---|---|---|---|---|
| `BEACON` | 1 | no | no | appTag(1) flags(1: open, protected) members(1) capacity(1) ageSec(2) keyTag(2) nameLen(1) name(≤16 UTF-8) |
| `JOIN_REQUEST` | 2 | no (retried) | yes | nameLen(1) name(≤16) |
| `JOIN_REJECT` | 3 | no | no | reason(1): 1 FULL, 2 CLOSED |
| `MEMBERS` | 4 | yes | yes | version(2) flags(1: open) capacity(1) count(1) then per member: address(2) nameLen(1) name — in join order |
| `HEARTBEAT` | 5 | no | yes | membersVersion(2) membersHash(2) |
| `LEAVE` | 6 | no (sent twice) | yes | empty |
| `DATA` | 7 | yes | yes | app message fragment (section 7) |
| `ACK` | 8 | no | no | sequence(2) windowStart(1) bitmap(1) |

## 6. Channel access (`ChannelAccess`)

One transmission at a time (a mutex in `ChannelAccess`). Requests carry a priority:

| Priority | Rule |
|---|---|
| `RESPONSE` (ACK) | Transmit at the requested instant; if the channel is busy, wait up to 300 ms for idle, else drop. |
| `BURST` (2nd and later fragment of a burst) | Transmit 60 ms after the previous frame, no carrier sense. |
| `NORMAL` | Wait for `idle ≥ difs (180 ms)` (own transmissions count as activity) and no reservation, then count down `backoff ∈ [0, cw)` slots of 150 ms, freezing while busy or reserved; each time the countdown is interrupted it resumes after a new DIFS with `[0, 2·cwMin)` extra slots, and a frame that had to defer to another device before counting gets the same extra slots; then transmit. |

- `cw` starts at 4 slots, doubles on each failed round (no complete ACK set), capped at 32, reset on success.
- `reserve(untilMs)` is called by the transport for every heard frame with `ackSlots > 0`. `hold(untilMs)` blocks
  the device's own NORMAL frames while it waits for its own ACKs (released early once every ACK is in).
- Why a 150 ms slot: a frame becomes audible to the others only after the audio latency plus detection delay
  (120 ms in the frame simulator), so two nodes whose countdowns end less than that apart collide; the slot must be
  longer than this delay. Why the extra slots on resume: nodes deferred by the same frame keep their difference
  of counters, and two equal counters collide for sure. Measured on `SimulatedFrameMedium` (3 saturated nodes ×
  10 frames, 40 seeds): plain freeze with cw 4 gives 51 % collision-free frames, cw 32 gives 91 % but 2.3 s of
  mean backoff, freeze + extra slots with cw 4 gives 97 %. The extra slots are bounded by `cwMin`, not `cw`:
  scaled with a doubled window they added up to 9.6 s per interruption, and a member-list send to one silent
  recipient took 139 s.

## 7. Transport

### 7.1 DATA and MEMBERS fragment payload

```
[fragIndex(1)][fragCount(1)] [if ACK_REQUEST: recipientCount(1) recipient addresses(2 each)] [chunk ≤ 56 bytes]
```

Maximum message size 4,096 bytes (74 fragments). The whole payload is sealed when the session is protected.

### 7.2 Sending (`send(type, recipients, data, onProgress)`)

- One send at a time per device (a `Mutex`), ACK handling runs concurrently.
- Fragments are processed in windows of 8 consecutive indices. For each window, up to `maxRounds` (6) rounds:
  1. Send, as one burst, the fragments of the window: in the first round every fragment; in later rounds the
     fragments that a recipient whose bitmap is known (it answered at least once in this window) still misses.
     When only recipients without a known bitmap remain, send a **probe**: only the last missing fragment, to
     collect bitmaps cheaply instead of resending the whole window. The last frame has `ACK_REQUEST`,
     `ackSlots = n` and lists the `n` recipients that still miss something in this window.
  2. Wait up to `latencyMargin (500 ms) + n · ackSlotMs` after the burst, where `ackSlotMs = airtime(ACK) + 350 ms`;
     stop waiting as soon as all `n` ACKs are in. The device holds its own NORMAL frames during the wait.
  3. Merge the ACK bitmaps.
- After `maxRounds`, recipients still missing fragments of the window are marked failed and dropped from later
  windows. The result is `DeliveryReport(delivered: Set<Address>, failed: Set<Address>)`.
- Progress = fragments confirmed by every remaining recipient / fragCount, reported after each round.
- Cancellation (coroutine cancel) stops after the current frame; the report is not produced.
- `estimateMs(bytes, recipients)` = Σ windows (difs + mean backoff + Σ (airtime + 100 ms latency) + gaps +
  sifs + n · ackSlot − ackGuard + 100 ms), × 1.15 for expected repairs (the last term is when the last ACK is in).

### 7.3 Receiving

- Reassembly keyed by (session, source, sequence); fragments stored by index; delivered when complete, in order.
  Expiry is checked when a fragment arrives (no timer), which bounds memory by the traffic actually heard.
- `DATA` from a source not (yet) in the local member list is still delivered (sender name `"?"`): a new member's
  first message can arrive before its `MEMBERS` update.
- A completed key goes into an LRU set of 256 entries; duplicates are re-acknowledged with a full bitmap and not
  delivered again. Incomplete entries expire after 60 s without a new fragment.
- On a frame with `ACK_REQUEST` that lists this device at rank `r`: send `ACK` at
  `frameEnd + sifs (120 ms) + r · ackSlotMs` with `RESPONSE` priority.
- Unreliable packets (beacon, join, heartbeat, leave) are sent once with `NORMAL` priority, no ACK.

## 8. Sessions (`SessionManager`)

- **Address**: random in `0x0001..0xFFFE` at start-up, re-drawn if heard in use by another device.
- **Session id**: random 16-bit, not equal to any discovered session id.
- **Advertiser** = member with the lowest address. It sends beacons (the first one 0.5–1 s after the session is
  created or reopened, then every 10 s ± 2 s while open) and answers joins.
  When it leaves or times out, the next lowest address takes over automatically, because every member computes the
  same rule from its own list.
- **Discovery**: beacons of the configured app tag update `discoveredSessions` (expiry 35 s). Always on while the
  link runs, including while in a session.
- **Join**: `JOIN_REQUEST` to the advertiser of the latest beacon heard (sealed if protected), retried every 4 s,
  3 retries; the wait is extended while `MEMBERS` fragments of that session are on the air. The member the request
  is addressed to (normally the advertiser; any member answers, because the joiner's beacon may predate an
  advertiser change) checks capacity and open flag, appends the joiner, increments the members version and sends `MEMBERS` reliably to
  all members including the joiner. The joiner is in when it receives `MEMBERS` that contain its address.
  Result: `JoinResult.Joined(session)` or `JoinResult.Failed(reason: TIMEOUT | FULL | CLOSED | WRONG_PASSPHRASE)`.
  `WRONG_PASSPHRASE` is returned without any transmission when the beacon key tag does not match the local key.
- **Members**: a list in join order with a version. A received `MEMBERS` with a higher version (or equal version
  and different hash, from the advertiser) replaces the local list. Members hash = CRC-16 of the encoded list.
- **Heartbeat**: when the device has sent nothing for 20 s (± 3 s), send `HEARTBEAT(version, hash)`. If the
  advertiser hears a different hash, a lower version, or a heartbeat from a device that is not in its list, it
  resends `MEMBERS` (at most once per 10 s); a device that is not in that list then emits `SessionLost(REMOVED)`.
  This also resolves the rare race where two members admit two joiners at the same version.
- **Liveness**: any packet of the session from a member refreshes its `lastHeard`. After 60 s of silence the member
  is removed locally (`MemberLeft(TIMEOUT)`); the advertiser also sends the new `MEMBERS`. A device that receives a
  newer `MEMBERS` without its own address emits `SessionLost(REMOVED)`.
- **Leave**: `LEAVE` sent twice, 300 ms apart; receivers remove the member at once (`MemberLeft(LEFT)`).
- **Open/close**: closing stops beacons and makes the advertiser reject joins with `CLOSED`.

## 9. Security (`security`)

- `PassphraseCipher(passphrase, appTag)`: PBKDF2WithHmacSHA256, 10,000 iterations, salt
  `"SonoLink/v1/" + appTag`, 256-bit output → `encKey` (16 bytes), `macKey` (16 bytes).
- Seal: `nonce` = 4 random bytes; IV = `nonce ‖ source(2) ‖ 0…0` (16 bytes); `ciphertext = AES-128-CTR(payload)`;
  `tag = HMAC-SHA256(macKey, header ‖ nonce ‖ ciphertext)[0..6)`. Sealed payload = `nonce ‖ ciphertext ‖ tag`
  (10 bytes overhead). The header has `SEALED` set before the tag is computed.
- `keyTag` = first 2 bytes of `HMAC-SHA256(macKey, "key-tag")`, carried in beacons of protected sessions.
- Known limits (documented in `docs/PROTOCOL.md`): shared key for all members, metadata in clear, the key tag
  allows offline guessing of weak codes.

## 10. Public API (`api`)

```kotlin
public class SonoLink(radio: Radio, config: SonoLinkConfig, scope: CoroutineScope, clock: Clock, random: Random) {
    public val address: Address
    public val state: StateFlow<LinkState>                     // STOPPED, RUNNING, PAUSED
    public val discoveredSessions: StateFlow<List<SessionInfo>>
    public val currentSession: StateFlow<Session?>
    public val events: SharedFlow<SonoEvent>
    public suspend fun start(); public suspend fun stop()
    public suspend fun pause(); public suspend fun resume()
    public suspend fun createSession(options: SessionOptions): Session
    public suspend fun joinSession(info: SessionInfo, passphrase: String? = null): JoinResult
    public fun estimateSendMs(bytes: Int, recipients: Int): Long
}

public interface Session {
    public val id: SessionId
    public val info: StateFlow<SessionInfo>
    public val self: Member
    public val members: StateFlow<List<Member>>               // join order, self included
    public val incoming: Flow<IncomingMessage>                // single collector; buffered, never drops
    public suspend fun broadcast(data: ByteArray, onProgress: ((Float) -> Unit)? = null): DeliveryReport
    public suspend fun send(to: Address, data: ByteArray, onProgress: ((Float) -> Unit)? = null): DeliveryReport
    public suspend fun broadcastUnreliable(data: ByteArray) // one DATA frame (≤ 56 bytes), no ACK, no retry
    public suspend fun setOpen(open: Boolean)
    public suspend fun leave()
}

public data class SonoLinkConfig(
    val deviceName: String,
    val appTag: Int,
    val profile: Profile = Profile.ULTRASONIC_ROBUST,
    val outputLevel: Float = 0.5f,
    val timing: Timing = Timing(),           // difs, slots, ack guard, heartbeat, timeouts, retries
)
public data class SessionOptions(val name: String, val capacity: Int = 8, val passphrase: String? = null)
public sealed interface SonoEvent { MemberJoined, MemberLeft(reason), SessionLost(reason), LinkError(message) }
```

`IncomingMessage(from: Member, data: ByteArray, broadcast: Boolean, receivedAtMs: Long)`.
`DeliveryReport(delivered, failed) { val success get() = failed.isEmpty() }`.

## 11. Android layer (`sonolink-android`)

- `AndroidAudioIo(context)`: `AudioRecord` 48 kHz mono PCM 16-bit, source `UNPROCESSED` if
  `AudioManager.getProperty(PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"`, else `VOICE_RECOGNITION`. A
  dedicated capture thread reads 960-sample chunks into a `callbackFlow` (converted to float). `AudioTrack` in
  `MODE_STREAM`, `USAGE_MEDIA`, PCM 16-bit, kept open while running; `play` writes on `Dispatchers.IO` then waits
  until the playback head passes the last sample.
- `SonoLinkAndroid.create(context, config, scope = ProcessLifecycleOwner scope)`: builds `AndroidAudioIo`,
  `ModemRadio`, `SonoLink` with `SystemClock` and `SecureRandom`-seeded `Random`, runs demodulation on
  `Dispatchers.Default`, and observes `ProcessLifecycleOwner` (`ON_STOP` → `pause()`, `ON_START` → `resume()`).
- `start()` checks `RECORD_AUDIO` and throws `SecurityException("RECORD_AUDIO permission required")` if missing.
- `SonoLinkAndroid.mediaVolumeRatio(context): Float` for "turn the volume up" hints.
- `SonoLinkAndroid.soundCheck(context): SoundCheckReport` (optional task): while the link is stopped, plays one
  known frame per profile and reports which ones were decoded from the device's own microphone.
- Pure helpers (PCM conversion, source choice from a property string) are unit-tested on the JVM.

## 12. Error handling

| Situation | Behaviour |
|---|---|
| Malformed frame or packet | Dropped, counted in a debug counter; never throws. |
| No ACK after all rounds | `DeliveryReport.failed` contains the recipients. |
| Join without answer | `JoinResult.Failed(TIMEOUT)`. |
| Audio device error on Android | `SonoEvent.LinkError`, link goes to `STOPPED`; the app may call `start()` again. |
| Missing permission | `SecurityException` from `start()`. |

## 13. Testing strategy

| Level | Medium | Examples |
|---|---|---|
| Unit | none | FFT, Goertzel, CRCs, Viterbi with errors and erasures, interleaver, scrambler, packet codec |
| Modem | in-memory buffers | clean, noise at 10 dB SNR, attenuation, fractional delay, echo, ±15 Hz shift, noise only |
| Streaming | long synthetic stream | 10 frames in 30 s of noise, random chunk sizes |
| Protocol | `SimulatedFrameMedium`, virtual time | MAC contention, transport with 0/10/20 % loss, fragments, cancel, dedup, discovery, join, reject, timeout, leave, advertiser hand-over, two sessions in one room, passphrase |
| End-to-end | `SimulatedAudioMedium`, virtual time | 3 nodes, join and broadcast on real waveforms (`SonoLinkE2eTest`) |
| Android | JVM unit tests | PCM conversion, audio source choice |
