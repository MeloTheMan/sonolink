package dev.sonolink.core.sim

import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.api.SonoLinkConfig
import dev.sonolink.core.api.Timing
import dev.sonolink.core.phy.Profile
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SonoLogger
import kotlinx.coroutines.CoroutineScope
import kotlin.random.Random

/**
 * A room of [SonoLink] devices on one [SimulatedFrameMedium], for tests of apps and libraries built on the SDK.
 *
 * ```
 * runTest {
 *     val room = SimulatedRoom(backgroundScope, Clock { testScheduler.currentTime }, seed = 1)
 *     val host = room.device("Ana", appTag = 0x20)
 *     val guest = room.device("Bruno", appTag = 0x20)
 *     host.start(); guest.start()
 *     ...
 * }
 * ```
 *
 * Each device gets its own seeded random generator derived from [seed] and its creation index, so a room built
 * the same way behaves the same way.
 *
 * @property medium the shared frame-level medium; shape the room with its `setLoss` and `setAudible`.
 * @property timing protocol timing given to every device.
 */
public class SimulatedRoom(
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val seed: Long = 1L,
    loss: Double = 0.0,
    latencyMs: Long = 120L,
    profile: Profile = Profile.ULTRASONIC_ROBUST,
    public val timing: Timing = Timing(),
    private val logger: SonoLogger = SonoLogger.NONE,
) {
    public val medium: SimulatedFrameMedium = SimulatedFrameMedium(clock, seed, loss, latencyMs, profile)

    private val radios = LinkedHashMap<SonoLink, SimRadio>()

    /** Devices created so far, in creation order. */
    public val devices: List<SonoLink> get() = radios.keys.toList()

    /** Creates a stopped device named [name] with app tag [appTag]. */
    public fun device(name: String, appTag: Int): SonoLink {
        val radio = medium.radio(name)
        val random = Random(seed * 1_000_003L + radios.size)
        val config = SonoLinkConfig(deviceName = name, appTag = appTag, profile = medium.profile, timing = timing)
        return SonoLink(radio, config, scope, clock, random, logger).also { radios[it] = radio }
    }

    /** The simulated radio of [device], to cut or degrade its links. */
    public fun radioOf(device: SonoLink): SimRadio = radios[device] ?: error("not a device of this room")
}
