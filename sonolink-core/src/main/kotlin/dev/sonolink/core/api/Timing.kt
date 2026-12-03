package dev.sonolink.core.api

/**
 * Timing constants of the protocol (design §6–8). The defaults are tuned for the acoustic modem; tests may
 * shorten some of them but every layer reads its values from here.
 *
 * @property difsMs idle time required before a normal-priority frame.
 * @property slotMs backoff slot; at least the carrier-sense delay of the medium (audio latency plus detection).
 * @property cwMin initial contention window, in slots.
 * @property cwMax largest contention window, in slots.
 * @property burstGapMs gap between two frames of a burst (shorter than [difsMs], so nobody else starts).
 * @property sifsMs gap between the end of an ACK-requesting frame and the first ACK slot.
 * @property ackGuardMs margin added to the ACK airtime to form one ACK slot.
 * @property latencyMarginMs extra wait of a sender after the ACK slots of a burst.
 * @property responseMaxWaitMs how long an ACK waits for a busy channel to clear before it is dropped.
 * @property maxRounds transmission rounds per window of fragments before recipients are marked failed.
 * @property reassemblyExpiryMs a partial message with no new fragment for this long is dropped.
 * @property firstBeaconMinMs earliest first beacon after a session is created, reopened or taken over.
 * @property firstBeaconMaxMs latest first beacon after a session is created, reopened or taken over.
 * @property beaconIntervalMs mean interval between beacons.
 * @property beaconJitterMs maximum deviation from [beaconIntervalMs].
 * @property discoveryExpiryMs a discovered session not heard for this long disappears.
 * @property joinRetryMs interval between join requests.
 * @property joinRetries join requests sent after the first one.
 * @property heartbeatIdleMs a member that has sent nothing for this long sends a heartbeat.
 * @property heartbeatJitterMs maximum random deviation from [heartbeatIdleMs].
 * @property memberTimeoutMs a member not heard for this long is removed.
 * @property membersResendMinMs the advertiser resends the member list at most this often after a heartbeat.
 * @property leaveGapMs gap between the two `LEAVE` packets.
 * @property tickMs period of the session housekeeping (expiry, liveness, heartbeats).
 */
public data class Timing(
    val difsMs: Long = 180,
    val slotMs: Long = 150,
    val cwMin: Int = 4,
    val cwMax: Int = 32,
    val burstGapMs: Long = 60,
    val sifsMs: Long = 120,
    val ackGuardMs: Long = 350,
    val latencyMarginMs: Long = 500,
    val responseMaxWaitMs: Long = 300,
    val maxRounds: Int = 6,
    val reassemblyExpiryMs: Long = 60_000,
    val firstBeaconMinMs: Long = 500,
    val firstBeaconMaxMs: Long = 1_000,
    val beaconIntervalMs: Long = 10_000,
    val beaconJitterMs: Long = 2_000,
    val discoveryExpiryMs: Long = 35_000,
    val joinRetryMs: Long = 4_000,
    val joinRetries: Int = 3,
    val heartbeatIdleMs: Long = 20_000,
    val heartbeatJitterMs: Long = 3_000,
    val memberTimeoutMs: Long = 60_000,
    val membersResendMinMs: Long = 10_000,
    val leaveGapMs: Long = 300,
    val tickMs: Long = 250,
) {
    init {
        require(cwMin >= 1 && cwMax >= cwMin) { "bad contention window $cwMin..$cwMax" }
        require(maxRounds >= 1) { "maxRounds must be >= 1" }
        require(burstGapMs < difsMs) { "the burst gap must be shorter than DIFS" }
        require(firstBeaconMaxMs >= firstBeaconMinMs && beaconJitterMs < beaconIntervalMs)
    }
}
