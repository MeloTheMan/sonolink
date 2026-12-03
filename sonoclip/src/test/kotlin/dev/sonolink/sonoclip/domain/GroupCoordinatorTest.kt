package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Clock
import dev.sonolink.core.util.SessionId
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class GroupCoordinatorTest {
    private class Phone(val link: SonoLink, val coordinator: GroupCoordinator)

    private fun TestScope.clock() = Clock { testScheduler.currentTime }

    private fun TestScope.phones(room: SimulatedRoom, names: List<String>): List<Phone> = names.map { name ->
        val link = room.device(name, appTag = APP_TAG)
        Phone(link, GroupCoordinator(link, backgroundScope, clock()))
    }

    private suspend fun Phone.open() {
        link.start()
        coordinator.start()
    }

    private fun oneGroup(phones: List<Phone>): Boolean {
        val sessions = phones.map { it.link.currentSession.value ?: return false }
        return sessions.map { it.id }.distinct().size == 1 && sessions.all { it.members.value.size == phones.size }
    }

    /** Waits until [phones] form one group, failing after [limitMs] of simulated time from now. */
    private suspend fun TestScope.awaitOneGroup(phones: List<Phone>, limitMs: Long, what: String): Long {
        val t0 = testScheduler.currentTime
        withTimeoutOrNull(limitMs) {
            while (!oneGroup(phones)) delay(250)
        } ?: fail(
            "$what: no single group after $limitMs ms: " +
                phones.map { p -> p.link.currentSession.value?.let { "${it.id}/${it.members.value.size}" } },
        )
        return testScheduler.currentTime - t0
    }

    @Test
    fun threePhonesOpenedOneAfterAnotherFormOneGroup() {
        for (seed in SEEDS) runTest {
            val room = SimulatedRoom(backgroundScope, clock(), seed = seed)
            val phones = phones(room, NAMES)
            backgroundScope.launch {
                phones.forEach { p ->
                    p.open()
                    delay(10_000)
                }
            }
            val ms = awaitOneGroup(phones, 90_000, "seed $seed sequential")
            println("GroupCoordinatorTest: seed $seed sequential, one group after $ms ms")
            val status = phones[0].coordinator.status.value
            assertTrue(status is GroupStatus.InGroup, "seed $seed: $status")
            assertEquals(NAMES.drop(1).toSet(), status.otherNames.toSet(), "seed $seed")
        }
    }

    @Test
    fun threePhonesOpenedTogetherFormOneGroup() {
        for (seed in SEEDS) runTest {
            val room = SimulatedRoom(backgroundScope, clock(), seed = seed)
            val phones = phones(room, NAMES)
            phones.forEach { it.open() }
            val ms = awaitOneGroup(phones, 90_000, "seed $seed simultaneous")
            println("GroupCoordinatorTest: seed $seed simultaneous, one group after $ms ms")
        }
    }

    @Test
    fun twoPhonesOpenedTogetherFormOneGroup() {
        for (seed in SEEDS) runTest {
            val room = SimulatedRoom(backgroundScope, clock(), seed = seed)
            val phones = phones(room, NAMES.take(2))
            phones.forEach { it.open() }
            awaitOneGroup(phones, 90_000, "seed $seed two phones")
        }
    }

    @Test
    fun failedJoinCreatesOwnGroupThenMergesLater() = runTest {
        val seed = 11L
        val room = SimulatedRoom(backgroundScope, clock(), seed = seed)
        val (ana, bruno) = phones(room, NAMES.take(2))
        val brunoGroups = mutableSetOf<SessionId>()
        backgroundScope.launch { bruno.link.currentSession.collect { s -> s?.let { brunoGroups += it.id } } }
        ana.open()
        bruno.link.start()
        delay(15_000)
        val anaGroup = ana.link.currentSession.value?.id ?: fail("seed $seed: Ana has no group")
        assertTrue(bruno.link.discoveredSessions.value.any { it.id == anaGroup }, "seed $seed: Bruno never heard Ana")
        // Bruno decides while he can no longer hear Ana: the join times out.
        room.medium.setAudible(room.radioOf(ana.link), room.radioOf(bruno.link), audible = false)
        bruno.coordinator.start()
        delay(35_000)
        assertEquals(GroupStatus.Alone("Bruno"), bruno.coordinator.status.value, "seed $seed: Bruno kept no group")
        room.medium.setAudible(room.radioOf(ana.link), room.radioOf(bruno.link), audible = true)
        awaitOneGroup(listOf(ana, bruno), 90_000, "seed $seed after the cut")
        assertTrue(brunoGroups.any { it != anaGroup }, "seed $seed: Bruno never created an own group: $brunoGroups")
    }

    @Test
    fun stoppedCoordinatorKeepsItsGroupAndRestarts() = runTest {
        val room = SimulatedRoom(backgroundScope, clock(), seed = 21)
        val (ana, bruno) = phones(room, NAMES.take(2))
        ana.open()
        delay(12_000)
        ana.coordinator.stop()
        assertTrue(!ana.coordinator.running)
        val group = ana.link.currentSession.value?.id
        bruno.open()
        awaitOneGroup(listOf(ana, bruno), 90_000, "restart")
        ana.coordinator.start()
        delay(30_000)
        assertEquals(group, ana.link.currentSession.value?.id)
        assertTrue(oneGroup(listOf(ana, bruno)))
    }

    private companion object {
        const val APP_TAG = 0x10
        val NAMES = listOf("Ana", "Bruno", "Chloe")
        val SEEDS = 1L..6L
    }
}
