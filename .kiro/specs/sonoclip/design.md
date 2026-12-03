# Design: SonoClip

## 1. Overview

```
sonoclip (Android app)
  MainActivity ─ ClipViewModel ─ Screen (Main, Settings)
       │              │
       │              ├─ GroupCoordinator ──► GroupPolicy (pure decision function)
       │              ├─ ShareController  ──► ClipCodec (pure)
       │              └─ History (in-memory, 20 entries)
       │
  AndroidClipboard (clipboard/)  ── read primary clip + sensitive flag, write clip
  SonoLinkAndroid.create(...)    ── SonoLink with appTag 0x10
```

Everything in `domain/` is plain Kotlin without `android.*` imports: it runs in `testDebugUnitTest` against
`SimulatedRoom` from `sonolink-core` in virtual time.

## 2. Clip message (`domain/ClipCodec`)

```
[version = 1][flags: bit 0 compressed (raw Deflate), bit 1 sensitive][payload]
```

- `encode(text, sensitive)`: UTF-8; Deflate (`java.util.zip.Deflater`, `nowrap = true`, level 9) kept only if it is
  smaller. Result `Encoded(bytes)` or `TooLarge(limit)` when the text exceeds 10,000 characters or the encoded size
  exceeds 2,048 bytes.
- `decode(bytes)`: returns `ClipPayload(text, sensitive)` or `null` (unknown version, reserved flags set, inflate
  failure, output over 10,000 characters: a zip bomb guard stops inflating at 40,000 bytes).

## 3. Group policy (`domain/GroupPolicy`)

```kotlin
data class GroupView(val id: SessionId, val members: Int, val ageSec: Int, val protected: Boolean, val keyTag: Int?)

class GroupPolicy(private val myKeyTag: Int?) {        // null = no code
    fun compatible(g: GroupView): Boolean               // !protected when no code; protected && keyTag match otherwise
    fun initialChoice(discovered: List<GroupView>): Decision            // Join(best) or Create
    fun recheck(mine: GroupView, discovered: List<GroupView>): Decision // Stay or Join(better); only when mine.members == 1
    fun recheckIntervalMs(aloneSinceMs: Long): Long     // 5 s during the first minute alone, then 20 s
}
```

Ordering "better" (initial choice): more members; then older (`ageSec` larger); then lower session id. The move of a
lone phone (`recheck`) uses a ranking every phone knows exactly: more members, then lower session id. Beacon ages are
rounded down to the second and heard 1 to 4 s late (channel access plus airtime), so two lone phones created about a
second apart each saw the other as younger and both stayed forever (found by `GroupCoordinatorTest`); the id ranking
guarantees that exactly one of two lone phones moves. Groups with 2 or more members never move, which keeps the rule
stable (two established groups in the same room stay separate; documented limit). A session whose join failed is
skipped until a newer beacon of it is heard (its `ageSec` changes).

## 4. Group coordinator (`domain/GroupCoordinator`)

A coroutine started on foreground, stopped on background:

1. If not in a group: wait `6 s + (address mod 3001) ms`, then apply `initialChoice`.
2. Create: `createSession(SessionOptions(name = deviceName, capacity = 8, passphrase = code))`. The SDK sends the first
   beacon within 1 s of creation (SDK default for open sessions).
3. Join: leave the own singleton group first, then `joinSession`. On failure, create a new group and continue.
4. While alone: every `recheckIntervalMs`, apply `recheck`.
5. Exposes `status: StateFlow<GroupStatus>`: `Looking`, `Alone(groupName)`, `InGroup(otherNames, protected)`.

## 5. Share controller (`domain/ShareController`)

```kotlin
sealed interface SharePlan {
    data class Ready(val bytes: ByteArray, val recipients: Int, val estimateMs: Long, val confirm: ConfirmReason?)
    data class Refused(val reason: RefuseReason)        // EMPTY, ALONE, TOO_LONG(limit), BUSY
}
enum class ConfirmReason { LONG_TRANSFER, SENSITIVE_WITHOUT_CODE }

class ShareController(session: () -> Session?, link: SonoLink, scope: CoroutineScope) {
    fun plan(text: String?, sensitive: Boolean, hasCode: Boolean): SharePlan
    fun start(plan: SharePlan.Ready)                    // one send at a time
    fun cancel()
    val progress: StateFlow<ShareProgress>              // Idle, Sending(fraction, estimateMs), Done(failedNames), Cancelled
}
```

Receiving: a collector of `session.incoming` decodes with `ClipCodec`, appends to `History`, and emits a
`ReceivedClip(from, text, sensitive, atMs)` on a flow that the ViewModel turns into a clipboard write (when enabled)
and a snackbar. The collector is restarted when the group (session) changes.

## 6. Android adapters and UI

- `AndroidClipboard`: `readText(): ClipRead(text, sensitive)` (sensitive = `EXTRA_IS_SENSITIVE` on API 33+, else
  false); `write(text, sensitive)` sets the flag on API 33+ via `PersistableBundle` on the `ClipDescription`.
  Reads happen only on the button tap, while the activity has focus.
- `MainScreen`: status card (searching animation, member names, lock icon when a code is set), large
  "Share clipboard" button, estimate (in the confirmation dialog, and next to the progress bar), progress bar + Cancel, confirmation dialog, result snackbar, history
  list (sender, relative time, text or masked text, Copy button).
- `SettingsScreen`: device name, group code (password field, empty = none), "Replace my clipboard",
  "Share every copy" (optional task), sound profile. Changing name, code or profile stops the link, rebuilds it with
  the new config and restarts the coordinator.
- Lifecycle: the SDK pauses itself on background; the ViewModel restarts the coordinator check on `ON_START`.
- Permission: `RECORD_AUDIO` requested at first launch; denied → explanation card with "Allow microphone".
- Theme: Material 3, dark, a ghostly mint accent for Kiroween.
- Auto-share (optional): `ClipboardManager.OnPrimaryClipChangedListener` registered while resumed, plus a check
  when the window regains the focus (Android 10+ only lets the focused app read the clipboard); `AutoSharePolicy`
  ignores the first look (baseline), clips written by SonoClip itself (received texts, history copies), repeated
  events for the same clip, sensitive clips, and clips whose estimate is 60 s or more.

## 7. Testing strategy

| Test | What |
|---|---|
| `ClipCodecTest` | round trip short and long texts, compression chosen only when smaller, limits, sensitive flag, bad version, corrupt Deflate, inflate bomb guard |
| `GroupPolicyTest` | compatibility matrix (code / no code / tag mismatch), best-group ordering, recheck intervals, groups of 2+ never move |
| `GroupCoordinatorTest` | `SimulatedRoom`: 3 phones sequential → 1 group; 3 phones simultaneous → 1 group within 90 s; failed join recovers; codes "a", "a", "b" → 2 groups (optional task) |
| `ShareControllerTest` | refuse reasons, confirmation reasons, 2,000-byte text received by 2 phones at 5 % loss, cancel, failed recipients named |
| `HistoryTest` | 20-entry cap, masking |
