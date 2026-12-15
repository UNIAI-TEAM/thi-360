package vn.unicom.thi360.feature.attemptengine

import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

@OptIn(ExperimentalCoroutinesApi::class)
class PartPollingTest {

    private val attemptId = UUID.fromString("00000000-0000-7000-8000-000000000101")
    private val partId = UUID.fromString("00000000-0000-7000-8000-000000000201")

    private fun attempt(part: AttemptPartStateView): AttemptStateResponse = AttemptStateResponse(
        attemptId = attemptId,
        examId = UUID.fromString("00000000-0000-7000-8000-000000000301"),
        examVersionNo = 1,
        examName = "HSA Test",
        examKindCode = "HSA",
        scope = AttemptStateResponse.Scope.FULL,
        attemptNo = 1,
        state = AttemptStateResponse.State.IN_PROGRESS,
        navigationMode = AttemptStateResponse.NavigationMode.LOCKED,
        timingMode = AttemptStateResponse.TimingMode.SHARED,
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
            serverClock = ServerClock { testScheduler.currentTime },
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
        poller.sync(attempt(part), part, isForeground = true, isStopped = false)
        runCurrent()

        // Healthy stretches 1.5s -> 60s
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(0, reloads.get())

        // Wrong key ignored
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = "other-attempt")
        runCurrent()
        assertEquals(0, reloads.get())

        // Matching signal triggers reload; multiple signals while in flight coalesce into ONE catch-up
        blockFirst = true
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId.toString())
        runCurrent()
        assertEquals(1, reloads.get())

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId.toString())
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId.toString())
        runCurrent()
        assertEquals(1, reloads.get())

        firstGate.complete(Unit)
        runCurrent()
        assertEquals("Coalesced signals during in-flight reload produce exactly 1 catch-up", 2, reloads.get())

        // Healthy -> Unhealthy triggers immediate fallback reload and reverts to 1.5s
        hub.setHealth(Health.Unhealthy(UnhealthyReason.EOF))
        runCurrent()
        assertEquals(3, reloads.get())

        advanceTimeBy(1_500L)
        runCurrent()
        assertEquals(4, reloads.get())

        // Logout / session loss stops polling completely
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
        val clock = ServerClock { testScheduler.currentTime }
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
        poller.sync(attempt(part), part, isForeground = true, isStopped = false)

        // Advance to deadline (1000ms): choice expires, initial 500ms delay NOT stretched!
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

        // Repeat loop IS stretched from 2s -> 60s when healthy
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(1, reloads.get())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Safety-net repeat poll fires at 60s", 2, reloads.get())

        // Signal triggers immediate reload during repeat loop
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId.toString())
        runCurrent()
        assertEquals(3, reloads.get())

        poller.stop()
    }
}
