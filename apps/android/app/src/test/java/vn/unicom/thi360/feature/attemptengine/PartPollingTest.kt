package vn.unicom.thi360.feature.attemptengine

import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.UnhealthyReason
import vn.unicom.thi360.feature.prepare.PrepareTestFixtures

@OptIn(ExperimentalCoroutinesApi::class)
class PartPollingTest {

    private val partId = UUID.fromString("00000000-0000-7000-8000-000000000201")

    private fun TestScope.testEngineClock(): EngineClock = object : EngineClock {
        override fun elapsedRealtimeMs(): Long = testScheduler.currentTime
        override fun wallClockMs(): Long = testScheduler.currentTime
    }

    private fun attemptWithPart(part: AttemptPartStateView): AttemptStateResponse =
        PrepareTestFixtures.loadAttemptState("in-progress-per-part").copy(
            state = AttemptStateResponse.State.IN_PROGRESS,
            parts = listOf(part),
        )

    @Test
    fun generatingStretchesTo60sOnHealthyHubSignalsImmediatelyCoalescesAndFallsBackOnUnhealthy() = runTest {
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        val reloads = AtomicInteger(0)
        val firstGate = CompletableDeferred<Unit>()
        var blockFirst = false

        val poller = PartPolling(
            scope = this,
            serverClock = ServerClock(testEngineClock()),
            onReloadRequested = {
                val n = reloads.incrementAndGet()
                if (blockFirst && n == 1) {
                    firstGate.await()
                }
            },
            onChoiceDeadlineExpired = {},
            realtimeHub = hub,
        )

        val part = AttemptPartStateView(
            partId = partId,
            partCode = "P1",
            partName = "Phần 1",
            ord = 1,
            state = AttemptPartStateView.State.GENERATING,
        )
        val attempt = attemptWithPart(part)
        val attemptId = attempt.attemptId.toString()
        poller.sync(attempt, part, isForeground = true, isStopped = false)
        runCurrent()

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(0, reloads.get())

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = "other-attempt")
        runCurrent()
        assertEquals(0, reloads.get())

        blockFirst = true
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(1, reloads.get())

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(1, reloads.get())

        firstGate.complete(Unit)
        runCurrent()
        assertEquals("Coalesced signals during in-flight reload produce exactly 1 catch-up", 2, reloads.get())

        hub.setHealth(Health.Unhealthy(UnhealthyReason.EOF))
        runCurrent()
        assertEquals(3, reloads.get())

        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(4, reloads.get())

        hub.notifySessionLost()
        runCurrent()
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(4, reloads.get())

        poller.stop()
    }

    @Test
    fun awaitingChoiceKeepsInitial500msDelayAndOnlyStretchesRepeatIntervalWhenHealthy() = runTest {
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        val clock = ServerClock(testEngineClock())
        val serverNow = OffsetDateTime.parse("2026-12-15T10:00:00Z")
        clock.reanchor(serverNow)

        val reloads = AtomicInteger(0)
        var expiredNotified = false
        val poller = PartPolling(
            scope = this,
            serverClock = clock,
            onReloadRequested = { reloads.incrementAndGet() },
            onChoiceDeadlineExpired = { expiredNotified = true },
            realtimeHub = hub,
        )

        val part = AttemptPartStateView(
            partId = partId,
            partCode = "P2",
            partName = "Phần tự chọn",
            ord = 2,
            state = AttemptPartStateView.State.AWAITING_CHOICE,
            choiceDeadlineAt = serverNow.plusSeconds(1),
        )
        val attempt = attemptWithPart(part)
        val attemptId = attempt.attemptId.toString()
        poller.sync(attempt, part, isForeground = true, isStopped = false)

        advanceTimeBy(1_000L)
        runCurrent()
        assertTrue(expiredNotified)
        assertEquals(0, reloads.get())

        advanceTimeBy(499L)
        runCurrent()
        assertEquals(0, reloads.get())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Initial 500ms poll after choice expiry must NOT be stretched", 1, reloads.get())

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(1, reloads.get())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Safety-net repeat poll fires at 60s", 2, reloads.get())

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(3, reloads.get())

        poller.stop()
    }
}
