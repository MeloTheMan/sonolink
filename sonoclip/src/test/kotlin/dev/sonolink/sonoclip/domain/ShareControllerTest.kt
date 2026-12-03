package dev.sonolink.sonoclip.domain

import dev.sonolink.core.api.JoinResult
import dev.sonolink.core.api.Session
import dev.sonolink.core.api.SessionOptions
import dev.sonolink.core.api.SonoLink
import dev.sonolink.core.sim.SimulatedRoom
import dev.sonolink.core.util.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(ExperimentalCoroutinesApi::class)
class ShareControllerTest {
    private class Phone(val link: SonoLink, val share: ShareController, val history: History)

    private fun TestScope.clock() = Clock { testScheduler.currentTime }

    private fun TestScope.phone(room: SimulatedRoom, name: String): Phone {
        val link = room.device(name, appTag = 0x10)
        val history = History()
        ClipReceiver(link, backgroundScope, history).start()
        return Phone(link, ShareController({ link.currentSession.value }, link, backgroundScope), history)
    }

    private suspend fun join(link: SonoLink, what: String, code: String? = null): Session {
        repeat(4) {
            val info = withTimeout(60_000) { link.discoveredSessions.first { it.isNotEmpty() }.first() }
            val result = link.joinSession(info, code)
            if (result is JoinResult.Joined) return result.session
        }
        fail("$what: ${link.config.deviceName} could not join")
    }

    /** Ana creates a group, the others join it. */
    private suspend fun TestScope.group(
        seed: Long,
        loss: Double,
        names: List<String> = NAMES,
        code: String? = null,
    ): List<Phone> {
        val room = SimulatedRoom(backgroundScope, clock(), seed = seed, loss = loss)
        val phones = names.map { phone(room, it) }
        phones.forEach { it.link.start() }
        phones[0].link.createSession(SessionOptions(names[0], passphrase = code))
        phones.drop(1).forEach { join(it.link, "seed $seed", code) }
        withTimeout(120_000) {
            phones.forEach { p -> p.link.currentSession.value?.members?.first { it.size == phones.size } }
        }
        rooms[phones[0]] = room
        return phones
    }

    private val rooms = HashMap<Phone, SimulatedRoom>()

    private fun randomText(length: Int, seed: Long): String {
        val random = Random(seed)
        val alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 .,"
        return String(CharArray(length) { alphabet[random.nextInt(alphabet.length)] })
    }

    private suspend fun awaitEnd(p: Phone, limitMs: Long = 600_000): ShareProgress =
        withTimeout(limitMs) { p.share.progress.first { it !is ShareProgress.Sending } }

    @Test
    fun refuseReasons() = runTest {
        val room = SimulatedRoom(backgroundScope, clock(), seed = 1)
        val ana = phone(room, "Ana")
        assertEquals(SharePlan.Refused(RefuseReason.Empty), ana.share.plan(null, false, false))
        assertEquals(SharePlan.Refused(RefuseReason.Empty), ana.share.plan("", false, false))
        assertEquals(SharePlan.Refused(RefuseReason.Alone), ana.share.plan("hi", false, false), "no group")
        ana.link.start()
        ana.link.createSession(SessionOptions("Ana"))
        assertEquals(SharePlan.Refused(RefuseReason.Alone), ana.share.plan("hi", false, false), "alone in group")

        val phones = group(seed = 2, loss = 0.0)
        val p = phones[0].share
        assertEquals(
            SharePlan.Refused(RefuseReason.TooLong(ClipCodec.Limit.CHARACTERS)),
            p.plan("x".repeat(10_001), false, false),
        )
        assertEquals(
            SharePlan.Refused(RefuseReason.TooLong(ClipCodec.Limit.ENCODED_BYTES)),
            p.plan(randomText(4_000, 3), false, false),
        )
        val ready = assertIs<SharePlan.Ready>(p.plan(randomText(600, 4), false, false))
        assertTrue(p.start(ready))
        assertEquals(SharePlan.Refused(RefuseReason.Busy), p.plan("hi", false, false))
        assertFalse(p.start(ready), "second start while busy")
        assertEquals(ShareProgress.Done(emptyList()), awaitEnd(phones[0]))
    }

    @Test
    fun confirmReasonsAndEstimate() = runTest {
        val phones = group(seed = 5, loss = 0.0)
        val p = phones[0].share
        val short = assertIs<SharePlan.Ready>(p.plan("https://example.com", false, false))
        assertNull(short.confirm)
        assertEquals(2, short.recipients)
        assertEquals(phones[0].link.estimateSendMs(short.bytes.size, 2), short.estimateMs)
        assertTrue(short.estimateMs in 1..ShareController.CONFIRM_ABOVE_MS, "short estimate ${short.estimateMs}")

        val sensitive = assertIs<SharePlan.Ready>(p.plan("hunter2", sensitive = true, hasCode = false))
        assertEquals(ConfirmReason.SENSITIVE_WITHOUT_CODE, sensitive.confirm)
        assertNull(assertIs<SharePlan.Ready>(p.plan("hunter2", sensitive = true, hasCode = true)).confirm)

        val long = assertIs<SharePlan.Ready>(p.plan(randomText(1_900, 6), false, false))
        assertTrue(long.estimateMs > ShareController.CONFIRM_ABOVE_MS, "long estimate ${long.estimateMs}")
        assertEquals(ConfirmReason.LONG_TRANSFER, long.confirm)
    }

    @Test
    fun twoThousandByteTextReachesTwoPhonesAtFivePercentLoss() = runTest(timeout = TEST_TIMEOUT) {
        val seed = 7L
        val phones = group(seed, loss = 0.05)
        val text = randomText(2_000, seed)
        assertEquals(2_000, text.encodeToByteArray().size)
        val plan = assertIs<SharePlan.Ready>(phones[0].share.plan(text, false, false))
        val t0 = testScheduler.currentTime
        val fractions = mutableListOf<Float>()
        backgroundScope.launchCollect(phones[0].share) { p ->
            (p as? ShareProgress.Sending)?.let { fractions += it.fraction }
        }
        assertTrue(phones[0].share.start(plan))
        assertEquals(ShareProgress.Done(emptyList()), awaitEnd(phones[0]), "seed $seed")
        val took = testScheduler.currentTime - t0
        println(
            "ShareControllerTest: ${plan.bytes.size} B to 2 phones at 5 % loss in $took ms " +
                "(estimate ${plan.estimateMs} ms)",
        )
        assertTrue(fractions.isNotEmpty() && fractions.zipWithNext().all { (a, b) -> b >= a }, "progress $fractions")
        for (p in phones.drop(1)) {
            val entry = withTimeout(10_000) { p.history.entries.first { it.isNotEmpty() } }.first()
            assertEquals(text, entry.text, "seed $seed: ${p.link.config.deviceName}")
            assertEquals("Ana", entry.from)
            assertFalse(entry.sensitive)
        }
        assertTrue(phones[0].history.entries.value.isEmpty(), "the sender does not receive its own clip")
    }

    @Test
    fun cancelStopsTheSend() = runTest(timeout = TEST_TIMEOUT) {
        val phones = group(seed = 9, loss = 0.0)
        val plan = assertIs<SharePlan.Ready>(phones[0].share.plan(randomText(1_900, 9), false, false))
        assertTrue(phones[0].share.start(plan))
        delay(5_000)
        assertIs<ShareProgress.Sending>(phones[0].share.progress.value)
        phones[0].share.cancel()
        assertEquals(ShareProgress.Cancelled, phones[0].share.progress.value)
        delay(120_000)
        assertEquals(ShareProgress.Cancelled, phones[0].share.progress.value)
        phones.drop(1).forEach { assertTrue(it.history.entries.value.isEmpty(), "partial clip delivered") }
        // The next share works.
        phones[0].share.dismiss()
        assertEquals(ShareProgress.Idle, phones[0].share.progress.value)
        val next = assertIs<SharePlan.Ready>(phones[0].share.plan("after cancel", false, false))
        assertTrue(phones[0].share.start(next))
        assertEquals(ShareProgress.Done(emptyList()), awaitEnd(phones[0]))
        phones.drop(1).forEach { assertEquals("after cancel", it.history.entries.value.single().text) }
    }

    @Test
    fun sensitiveTextInAGroupWithCodeNeedsNoConfirmationAndArrives() = runTest(timeout = TEST_TIMEOUT) {
        val phones = group(seed = 23, loss = 0.05, code = "kitchen")
        assertTrue(phones.all { it.link.currentSession.value?.info?.value?.protected == true })
        val plan = assertIs<SharePlan.Ready>(phones[0].share.plan("hunter2", sensitive = true, hasCode = true))
        assertNull(plan.confirm)
        assertEquals(phones[0].link.estimateSendMs(plan.bytes.size, 2), plan.estimateMs)
        assertTrue(phones[0].share.start(plan))
        assertEquals(ShareProgress.Done(emptyList()), awaitEnd(phones[0]))
        phones.drop(1).forEach { p ->
            val entry = p.history.entries.value.single()
            assertEquals("hunter2", entry.text)
            assertTrue(entry.sensitive)
        }
    }

    @Test
    fun failedRecipientsAreNamed() = runTest(timeout = TEST_TIMEOUT) {
        val phones = group(seed = 13, loss = 0.0)
        val room = rooms.getValue(phones[0])
        val chloe = room.radioOf(phones[2].link)
        room.devices.filter { it !== phones[2].link }.forEach { room.medium.setAudible(room.radioOf(it), chloe, false) }
        val plan = assertIs<SharePlan.Ready>(phones[0].share.plan("for everyone", sensitive = true, hasCode = false))
        assertTrue(phones[0].share.start(plan))
        assertEquals(ShareProgress.Done(listOf("Chloe")), awaitEnd(phones[0]))
        val bruno = phones[1].history.entries.value.single()
        assertEquals("for everyone", bruno.text)
        assertTrue(bruno.sensitive)
        assertTrue(phones[2].history.entries.value.isEmpty())
    }

    @Test
    fun receiverIgnoresBadClipMessages() = runTest(timeout = TEST_TIMEOUT) {
        val phones = group(seed = 19, loss = 0.0, names = NAMES.take(2))
        val session = phones[0].link.currentSession.value ?: fail("no session")
        val good = assertIs<ClipCodec.EncodeResult.Encoded>(ClipCodec.encode("good", false)).bytes
        for (bad in listOf(byteArrayOf(2, 0, 65), byteArrayOf(1, 0x04, 65), byteArrayOf(1, 1, 0xFF.toByte()), good)) {
            assertTrue(session.broadcast(bad).success)
        }
        assertEquals(listOf("good"), phones[1].history.entries.value.map { it.text })
    }

    @Test
    fun receiverFollowsANewGroup() = runTest(timeout = TEST_TIMEOUT) {
        val phones = group(seed = 17, loss = 0.0, names = NAMES.take(2))
        val (ana, bruno) = phones
        ana.link.currentSession.value?.leave()
        bruno.link.currentSession.value?.leave()
        bruno.link.createSession(SessionOptions("Bruno"))
        val info = withTimeout(60_000) {
            ana.link.discoveredSessions.first { list -> list.any { it.name == "Bruno" } }.first { it.name == "Bruno" }
        }
        assertIs<JoinResult.Joined>(ana.link.joinSession(info))
        withTimeout(60_000) { bruno.link.currentSession.value?.members?.first { it.size == 2 } }
        val plan = assertIs<SharePlan.Ready>(ana.share.plan("new group", false, false))
        assertTrue(ana.share.start(plan))
        assertEquals(ShareProgress.Done(emptyList()), awaitEnd(ana))
        assertEquals("new group", bruno.history.entries.value.single().text)
    }

    private fun CoroutineScope.launchCollect(c: ShareController, action: (ShareProgress) -> Unit) =
        launch(start = CoroutineStart.UNDISPATCHED) { c.progress.collect(action) }

    private companion object {
        val NAMES = listOf("Ana", "Bruno", "Chloe")
        val TEST_TIMEOUT = kotlin.time.Duration.parse("60s")
    }
}
