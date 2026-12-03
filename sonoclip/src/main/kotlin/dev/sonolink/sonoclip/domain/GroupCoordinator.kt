package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.security.PassphraseCipher
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the main screen shows about the group. */
sealed interface GroupStatus {
    /** Not in a group yet: listening for phones nearby. */
    data object Looking : GroupStatus

    /** In an own group with nobody else; [protected] when it uses a group code. */
    data class Alone(val groupName: String, val protected: Boolean = false) : GroupStatus

    /** In a group with [otherNames]. */
    data class InGroup(val otherNames: List<String>, val protected: Boolean) : GroupStatus
}

/**
 * Forms the automatic group (design §4, K-R1): listens, joins the best compatible group or creates one, and while
 * alone re-checks for a better group. Runs between [start] (app in the foreground) and [stop] (background);
 * the [link] must be started by the owner.
 *
 * @param passphrase group code (null or empty: none). With a code, the phone only joins groups whose key tag
 *   matches and creates protected groups; without one it ignores protected groups (K-R5.1-5.2).
 * @param policy group decisions, by default for the key tag of [passphrase].
 * @param groupName name of a group this phone creates (the device name).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class GroupCoordinator(
    private val link: SonoLink,
    private val scope: CoroutineScope,
    private val clock: Clock,
    passphrase: String? = null,
    private val policy: GroupPolicy = GroupPolicy(keyTagOf(passphrase, link.config.appTag)),
    private val groupName: String = link.config.deviceName,
) {
    private val passphrase: String? = passphrase?.takeIf { it.isNotEmpty() }

    private var job: Job? = null

    /** Sessions whose join failed, with the age of the beacon they were joined from (skipped until a newer one). */
    private val failedJoins = HashMap<SessionId, Int>()

    /** Group status, updated from the link's current session. */
    val status: StateFlow<GroupStatus> = link.currentSession
        .flatMapLatest { s ->
            if (s == null) {
                flowOf(GroupStatus.Looking)
            } else {
                combine(s.members, s.info) { members, info ->
                    val others = members.filter { it.address != s.self.address }.map { it.name }
                    if (others.isEmpty()) {
                        GroupStatus.Alone(info.name, info.protected)
                    } else {
                        GroupStatus.InGroup(others, info.protected)
                    }
                }
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, GroupStatus.Looking)

    /** True while the coordinator runs. */
    val running: Boolean get() = job?.isActive == true

    /** Starts (or keeps) the group check. */
    fun start() {
        if (running) return
        job = scope.launch { run() }
    }

    /** Stops the group check; the current group is kept. */
    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun run() = coroutineScope {
        if (link.currentSession.value == null) {
            delay(INITIAL_LISTEN_MS + link.address.value % ADDRESS_SPREAD)
            guarded {
                when (val d = policy.initialChoice(views())) {
                    is Decision.Join -> joinOrCreate(d.group.id)
                    else -> createIfNone()
                }
            }
        }
        var aloneSince: Long? = null
        while (isActive) {
            val s = link.currentSession.value
            if (s == null) {
                guarded { createIfNone() }
                delay(IN_GROUP_POLL_MS)
                continue
            }
            if (s.members.value.size > 1) {
                aloneSince = null
                delay(IN_GROUP_POLL_MS)
                continue
            }
            val since = aloneSince ?: clock.nowMs().also { aloneSince = it }
            delay(policy.recheckIntervalMs(clock.nowMs() - since))
            if (link.currentSession.value !== s || s.members.value.size != 1) continue
            val d = policy.recheck(viewOf(s), views())
            if (d is Decision.Join) {
                guarded {
                    s.leave()
                    joinOrCreate(d.group.id)
                }
            }
        }
    }

    private suspend fun joinOrCreate(id: SessionId) {
        val info = link.discoveredSessions.value.firstOrNull { it.id == id }
        if (info == null) {
            createIfNone()
            return
        }
        when (link.joinSession(info, passphrase)) {
            is JoinResult.Joined -> failedJoins.remove(id)
            is JoinResult.Failed -> {
                failedJoins[id] = info.ageSec
                createIfNone()
            }
        }
    }

    private suspend fun createIfNone() {
        if (link.currentSession.value != null) return
        link.createSession(SessionOptions(name = groupName, capacity = CAPACITY, passphrase = passphrase))
    }

    private fun views(): List<GroupView> = link.discoveredSessions.value
        .filter { it.open && it.members < it.capacity && failedJoins[it.id] != it.ageSec }
        .map { GroupView(it.id, it.members, it.ageSec, it.protected, it.keyTag) }

    private fun viewOf(s: Session): GroupView {
        val info = s.info.value
        return GroupView(s.id, s.members.value.size, info.ageSec, info.protected, info.keyTag)
    }

    /** Runs a step; a link that is not running (stopped meanwhile) only skips the step. */
    private suspend fun guarded(step: suspend () -> Unit) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            // The link was stopped or another join is in progress: try again at the next round.
        }
    }

    /** Constants of design §4. */
    companion object {
        /** Key tag of group code [code] in app [appTag], or null without a code. */
        fun keyTagOf(code: String?, appTag: Int): Int? =
            code?.takeIf { it.isNotEmpty() }?.let { PassphraseCipher(it, appTag).keyTag }

        /** Group capacity. */
        const val CAPACITY: Int = 8

        /** Listening time before the first decision. */
        const val INITIAL_LISTEN_MS: Long = 6_000

        /** The first decision is spread over 0..3 s by the device address. */
        const val ADDRESS_SPREAD: Int = 3_001

        private const val IN_GROUP_POLL_MS = 5_000L
    }
}
