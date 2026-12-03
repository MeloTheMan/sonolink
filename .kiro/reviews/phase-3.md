# Review: phase 3 (Protocol)
Verdict: PASS WITH FINDINGS

No blocking findings. Two non-blocking major findings: requirements that are implemented but have no test
(S-R9.3 selective repair, S-R10.5 heartbeat hash resend). The minor findings are robustness and clarity issues.

## Scope (tasks, requirements, files read)

- Tasks (ROADMAP phase 3): S8, S9, S10, S11, S12, S13, S16 in `.kiro/specs/sonolink-sdk/tasks.md`, all ticked, with
  notes. The phase demo is "sessions and reliable broadcast on the frame simulator; full stack on real waveforms
  (`SonoLinkE2eTest`)".
- Requirements: S-R6.4-6.5, S-R7.1-7.4, S-R8.1-8.4, S-R9.1-9.9, S-R10.1-10.9, S-R12.1-12.4, S-R14.1.
- Design: `git diff` of `.kiro/specs/sonolink-sdk/design.md` §5 (MEMBERS gains `flags(open) capacity`), §6
  (150 ms slot, extra backoff slots on resume or deferral, `hold`), §7.2 (repair rule, probe, early end of
  the ACK wait, estimate formula) and §8 (join goes to the latest beacon's advertiser; any addressed member answers;
  the wait is extended while MEMBERS is on the air). The code matches each of these changes.
- Main files read in full: `packet/Packet.kt`, `packet/Payloads.kt`, `packet/FragmentPayload.kt`,
  `mac/ChannelAccess.kt`, `transport/Transport.kt`, `session/SessionManager.kt`, `api/SonoLink.kt`,
  `api/Session.kt`, `api/Types.kt`, `api/Timing.kt`, `api/DeliveryReport.kt`, `sim/SimulatedFrameMedium.kt`,
  `sim/SimulatedRoom.kt`.
- Tests read: `TransportTest`, `ChannelAccessTest` and the start of `SonoLinkE2eTest` in full. For
  `SessionManagerTest`, `SonoLinkApiTest`, `SimulatedFrameMediumTest` and `PacketCodecTest`, only the test names
  and assertions.
- Convention greps over the new packages found no `Dispatchers`, `System.currentTimeMillis`, `nanoTime`,
  `Thread.sleep`, global `Random`, `!!`, `runBlocking`, `GlobalScope`, `@Suppress` or `println`. Every random draw
  uses an injected seeded `Random`.

## Tests run (command, result, duration)

| Command | Result | Duration |
|---|---|---|
| `.\gradlew.bat --offline :sonolink-core:test --rerun` | BUILD SUCCESSFUL. 110 tests, 0 failures, 0 errors, 0 skipped. | 28 s wall |

Phase 3 classes: PacketCodecTest 11/11 (0.14 s), SimulatedFrameMediumTest 10/10 (0.57 s), ChannelAccessTest 9/9
(0.27 s), TransportTest 12/12 (0.39 s), SessionManagerTest 12/12 (0.36 s), SonoLinkApiTest 5/5 (1.2 s),
SonoLinkE2eTest 1/1 (5.3 s, under the 60 s limit). All tests from earlier phases still pass.

## Findings

- [ ] R-3.1 [major] S-R9.3 `sonolink-core/src/main/kotlin/dev/sonolink/core/transport/Transport.kt:159`: the new
  repair rule (later rounds resend only the fragments that a recipient with a known bitmap misses, and a probe
  sends one fragment when only silent recipients remain) has no test. The 10 % loss tests show that delivery
  happens, but they would also pass if every round resent the whole window. Fix: add a `TransportTest` case with
  4 fragments to 2 recipients, where one fragment to B is lost (`setLoss` for one frame, or drop a chosen
  index). Assert from `medium.trace` that round 2 carries only that fragment. Add a second case with only ACK
  loss and assert that the rounds after the first are single-fragment probes.
- [ ] R-3.2 [major] S-R10.5 `sonolink-core/src/main/kotlin/dev/sonolink/core/session/SessionManager.kt:294-303`:
  the advertiser's resend of the member list when a heartbeat hash differs (rate-limited by
  `membersResendMinMs`) is not tested. No test of `SessionManagerTest` sends a stale or diverging list. Fix: add a
  `SessionManagerTest` case where C misses the MEMBERS update (set loss from A to C to 1.0 during the join of D,
  then restore it). Assert that C's member list converges within about `heartbeatIdleMs + membersResendMinMs` and
  that no MEMBERS resend happens without a hash mismatch.
- [ ] R-3.3 [minor] S-R10.3 `SessionManager.kt:258` and `:355`: any addressed member may answer a join (design §8
  change), and a version tie is resolved as "the advertiser's list wins". Suppose a non-advertiser admits J at
  version v+1 while the advertiser admits K at v+1. J then holds a list that contains J, the others replace it
  with the advertiser's list without J, and J is never told. J's heartbeats are ignored because J is not a member
  (`:298`), so J believes it is in the session while the others do not list it. The race is narrow: it needs a
  recent advertiser change plus two concurrent joins. Fix: on a version tie with a different hash, let the
  advertiser merge the two lists (union in join order, capped at capacity), bump the version and publish. As an
  alternative, the advertiser could publish when it hears a session packet from a non-member; the stale device
  then gets `SessionLost(REMOVED)`.
- [ ] R-3.4 [minor] S-R7.3 / tech.md "never throws on untrusted bytes" `packet/Payloads.kt:205-206`, `SessionManager.kt:379`:
  `MembersPayload.decode` accepts up to 255 members and any capacity. A CRC-valid MEMBERS frame from a buggy
  device with more than 8 entries is adopted. After that, `Session.broadcast` throws `IllegalArgumentException`
  (`Transport.kt:116`, at most 7 recipients). If the device later becomes advertiser, the publisher coroutine
  (`SessionManager.kt:526`) dies with an uncaught exception, which crashes an Android app. Fix: reject in
  `onMembers` (or in `decode`) any list longer than `SessionOptions.MAX_CAPACITY` or with a capacity outside
  2..8, and add a malformed case to `PacketCodecTest`.
- [ ] R-3.5 [minor] S-R7.4 `SessionManager.kt:200`: packets from the device's own address are dropped, but no test
  covers this. The only coverage is the address redraw outside a session, which is also untested. Fix: add a
  `SessionManagerTest` case that injects a frame with `source == address` and asserts it is not delivered, then
  checks that a device outside any session draws a new address.
- [ ] R-3.6 [minor] S-R12.3 `SessionManager.kt:358-361`: `SonoEvent.SessionLost(REMOVED)` is never asserted. Fix:
  in `SonoLinkApiTest`, cut B off until the others remove it, restore the link, let B receive the next MEMBERS,
  and assert the event.
- [ ] R-3.7 [minor] S-R10.1 `SessionManager.kt:404-410`: the 10 s ± 2 s beacon interval and the beacon fields
  (age, open/protected flags) are only covered through "discovered within 15 s". Fix: assert the gaps between
  `BEACON` frames in `medium.trace`, which fall in 8-12 s once the frame airtime is allowed for.
- [ ] R-3.8 [minor] S-R9.1 `Transport.kt:111`: no transport test sends the 4,096-byte maximum (74 fragments, 10
  windows) or checks that 4,097 bytes are rejected. The windows-of-8 logic for the last partial window is only
  exercised at 2,000 bytes. Fix: in `TransportTest`, add a 4,096-byte unicast at 0 % loss and an
  `assertFailsWith<IllegalArgumentException>` for 4,097 bytes.
- [ ] R-3.9 [minor] S-R10.9 `SessionManager.kt:322`: `DATA` from a source that is not in the member list is still
  delivered, with the sender name `"?"`. Session-id filtering meets S-R10.9, but a stale ex-member (see R-3.3)
  keeps reaching the app. Fix: decide in design §8 whether non-member data is dropped. If it is, drop it there.
- [ ] R-3.10 [minor] S-R9.6 `Transport.kt:269`: expired partial messages are pruned only when the next fragment
  arrives, not on a timer. Memory is bounded in practice, and `partialMessageExpiresAfterSixtySeconds` tests the
  observable rule. Fix: also prune from the session `tick()`, or note the lazy expiry in design §7.
- [ ] R-3.11 [minor] tech.md concurrency `mac/ChannelAccess.kt:54-64`, `SessionManager.kt` (shared `random`):
  `ChannelAccess`, `Transport` and `SessionManager` share one `kotlin.random.Random`. They draw from it in
  coroutines that run in parallel on `Dispatchers.Default` on Android. `XorWowRandom` is not thread-safe, so
  determinism across threads is lost (tests are unaffected). The `@Volatile` read-modify-write in `reserve()` and
  `lastBusyEndMs` is also racy. Fix: give `ChannelAccess` its own `Random(random.nextLong())`, and confine the MAC
  state to one coroutine or guard it with the existing `txMutex`.
- [ ] R-3.12 [minor] clarity `.kiro/specs/sonolink-sdk/design.md:164` vs `ChannelAccess.kt:196`: the design still
  says "One transmitter coroutine owns the radio", but the code serialises transmissions with a `Mutex` across
  caller coroutines. Also, `private companion object` sits between methods. Fix: change the design sentence to
  "one transmission at a time (mutex)", and move the companion object to the end of the class.
- [ ] R-3.13 [minor] S-R8.1 test `mac/ChannelAccessTest.kt:161`: the S10 criterion "at least 80 % collision-free"
  is checked over 10 seeds together (240/300), not per run. The tasks.md note documents this and the measured
  result is 288/300. The test prints the per-seed figures but does not assert them. Fix (optional): also assert
  a per-seed floor (for example 20/30 or more) so that one bad seed cannot hide behind the total.

## Requirements coverage table

| Requirement | Status (met / partial / missing) | Evidence (test or file) |
|---|---|---|
| S-R6.4 frame medium: airtime, latency, loss, half-duplex, collisions | met | `SimulatedFrameMediumTest` (timing 1501 ms + 120 ms, loss 0.2 ± 0.03 over 2,000, collision, half-duplex, inaudible, stopped, cancelled) |
| S-R6.5 same seed gives the same trace | met | `SimulatedFrameMediumTest.sameSeedGivesTheSameTrace` (seeds 11 and 12) |
| S-R7.1 10-byte header + payload + CRC-16 | met | `PacketCodecTest.headerLayoutIsBigEndianWithVersionInTopBits`, `packetRoundTripForEveryTypeAndFlagCombination` |
| S-R7.2 CRC mismatch discarded | met | `PacketCodecTest.aFlippedBitAnywhereIsRejected` |
| S-R7.3 decoder never throws | met (see R-3.4 for the layer above) | `PacketCodecTest.randomByteArraysNeverThrow`, malformed cases per payload |
| S-R7.4 own-address packets ignored | partial (untested) | `SessionManager.kt:200`; R-3.5 |
| S-R8.1 DIFS 180 ms + frozen backoff | met | `ChannelAccessTest.normalFrameWaitsForIdlePlusDifs`, `backoffFreezesWhileBusy`, `reservationDelaysNormalButNotResponse` |
| S-R8.2 cw doubles, capped, resets | met | `ChannelAccessTest.contentionWindowDoublesAndResets` (4, 8, 32, 4) |
| S-R8.3 ACKs at their slot, no backoff | met | `ChannelAccessTest.reservationDelaysNormalButNotResponse`, `responseIsDroppedWhenTheChannelStaysBusy` |
| S-R8.4 3 simultaneous broadcasts all delivered | met | `TransportTest.threeNodesBroadcastingAtTheSameInstantAllDeliver` (seeds 1-3) |
| S-R9.1 fragments ≤ 56 B, ≤ 74, bursts of 8, in-order reassembly | met (4,096-byte case untested, R-3.8) | `FragmentPayload.kt`, `PacketCodecTest.fragmentRoundTripAndMalformed`, `TransportTest.twoThousandBytes…` |
| S-R9.2 ranked ACK slots from the list on the last fragment | met | `Transport.kt` `scheduleAck`; `TransportTest` broadcast tests |
| S-R9.3 resend only missing fragments, max 6 rounds | partial (untested) | `Transport.kt:155-170`; `duplicateIsReAcknowledged…` checks 6 rounds only; R-3.1 |
| S-R9.4 DeliveryReport delivered/failed | met | `TransportTest.unreachableRecipientIsReportedFailedWhileOthersSucceed` |
| S-R9.5 deliver once, re-ACK duplicates | met | `TransportTest.duplicateIsReAcknowledgedButNotDeliveredTwice` (6 ACKs, 1 delivery) |
| S-R9.6 partial dropped after 60 s | met (lazy pruning, R-3.10) | `TransportTest.partialMessageExpiresAfterSixtySeconds` |
| S-R9.7 cancel within one frame | met | `TransportTest.cancelStopsTransmissionWithinOneFrame` |
| S-R9.8 progress and estimate | met | `TransportTest.progressIsMonotonicAndEndsAtOne`, `estimateWithinFortyPercentOfMeasuredAtNoLoss`, `SonoLinkApiTest.estimateIsAvailableWithoutASession` |
| S-R9.9 2,000 B to 3 at 10 % loss, all delivered | met | `TransportTest.twoThousandBytesToThreeRecipientsAtTenPercentLoss` (seed 2; 207 s per the tasks.md note) |
| S-R10.1 beacon every 10 ± 2 s with fields | partial (interval untested) | `SessionManagerTest.discoveryWithinFifteenSeconds` (name, members, capacity, open, advertiser); R-3.7 |
| S-R10.2 discovered flow, app-tag filter, 35 s expiry | met | `discoveredSessionExpiresAfterThirtyFiveSeconds`, `differentAppTagIsNotDiscovered` |
| S-R10.3 join to advertiser, 3 retries, MEMBERS reliable to all | met (race R-3.3) | `twoDevicesJoinOneAfterTheOtherAndMemberListsAgree`, `noAnswerGivesTimeout` (16-22 s), `advertiserLeavesAndTheNextOneKeepsBeaconing` |
| S-R10.4 FULL / CLOSED / TIMEOUT | met | `capacityReachedGivesFull`, `closedSessionGivesClosed`, `noAnswerGivesTimeout` |
| S-R10.5 heartbeat with hash, advertiser resends | partial (untested) | `SessionManager.kt:294-303`, `tick()`; R-3.2 |
| S-R10.6 silent member removed after 60 s, MemberLeft | met | `silentMemberIsRemovedAfterSixtySeconds` (reason TIMEOUT) |
| S-R10.7 leave sent twice, removed at once | met | `leaveRemovesAtOnce` (reason LEFT) |
| S-R10.8 close stops beacons, reopen | met | `closedSessionGivesClosed` (gone after 40 s, rediscovered after reopen) |
| S-R10.9 sessions do not mix | met | `twoSessionsInTheSameRoomDoNotMix`, `TransportTest.otherSessionsAndOtherDestinationsAreIgnored` |
| S-R12.1 SonoLink / Session API | met | `SonoLinkApiTest.threeDevicesCreateJoinBroadcastSendAndLeave` (create, join, broadcast, send, unreliable, leave, stop) |
| S-R12.2 same API on modem and simulator | met | `SonoLinkE2eTest` (ModemRadio) and `SonoLinkApiTest` (SimRadio) use the same calls |
| S-R12.3 events joined / left / lost / link error | partial (SessionLost untested) | `SonoLinkApiTest` (MemberJoined, MemberLeft, LinkError); R-3.6 |
| S-R12.4 config defaults and configurable timing | met | `Types.kt` `SonoLinkConfig`, `Timing.kt`; `misuseIsReportedAsProgrammerError` |
| S-R14.1 3 nodes over ModemRadio + SimulatedAudioMedium join and receive a broadcast | met | `SonoLinkE2eTest.threeNodesJoinBroadcastAndSendOnRealWaveforms` (noise, per-link gains 0.3/0.15/0.08, 5.3 s wall) |

## Resolution (builder, before the phase 3 commit)

- R-3.1: `TransportTest.laterRoundsResendOnlyWhatKnownRecipientsMiss` (one lost fragment to B: round 2 carries
  only fragment 1) and `aSilentRecipientIsProbedWithOneFragment` (B's first ACK lost: round 2 is a one-fragment
  probe). `SimulatedFrameMedium.setDropRule` added to lose or observe chosen frames.
- R-3.2: `SessionManagerTest.heartbeatHashMismatchMakesTheAdvertiserResendMembers`. The test exposed a real bug:
  the extra backoff slots scaled with the doubled contention window (up to 9.6 s per interruption), so a send to
  one silent member took about 139 s and blocked the resend. Extra slots are now `[0, 2·cwMin)` (design §6);
  the list converges 6.5 s after the link returns, and no MEMBERS is resent over 60 s of matching heartbeats.
- R-3.3: the advertiser treats a heartbeat from a non-member as stale and republishes the list, so a device
  admitted in the race receives `SessionLost(REMOVED)` (design §8). No list merge.
- R-3.4: `MembersPayload.decode` rejects more than 8 members and capacities outside 2..8; `encode` requires the
  same; malformed cases added to `PacketCodecTest`.
- R-3.5: `SessionManagerTest.ownAddressPacketsAreIgnoredAndAClashOutsideASessionRedrawsTheAddress`.
- R-3.6: `SonoLinkApiTest.aMuteMemberIsRemovedAndLearnsItFromTheNextMemberList` asserts `SessionLost(REMOVED)`.
- R-3.7: `SessionManagerTest.beaconsComeEveryTenSecondsPlusOrMinusTwo` (gaps 7.5–12.8 s allowing for the tick and
  the MAC delay; no beacon after close).
- R-3.8: `TransportTest.maximumMessageSizeIsDeliveredAndLargerIsRejected` (4,096 B delivered, 4,097 B rejected).
- R-3.9, R-3.10: kept as is, documented in design §7.3 (non-member DATA delivered with name "?", lazy expiry).
- R-3.11: `ChannelAccess` and `Transport` get their own `Random(random.nextLong())`. MAC volatile fields left as
  is (worst case one stale reservation or busy end; noted).
- R-3.12: design §6 sentence fixed; companion object moved to the end of `ChannelAccess`.
- R-3.13: per-seed floor 18/30 asserted besides the 240/300 aggregate. Seed 2 measures 20/30 (67 %), below 80 %
  for that single run; the aggregate (288/300, 96 %) is the S10 criterion as noted in tasks.md.
