package vn.unicom.thi360.feature.result

import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.UnhealthyReason

@OptIn(ExperimentalCoroutinesApi::class)
class GradingPollerTest {

    @Test
    fun pollsEveryThreeSecondsAndStopsWhenScoredOrPendingReview() = runTest {
        val poller = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            intervalMillis = 3_000L,
            windowMillis = 120_000L,
        )
        val states = ArrayDeque(
            listOf(
                AttemptResultResponse.State.GRADING,
                AttemptResultResponse.State.GRADING,
                AttemptResultResponse.State.SCORED,
            ),
        )
        var polls = 0

        poller.onResultState(AttemptResultResponse.State.GRADING, this) {
            polls++
            states.removeFirst()
        }
        assertTrue(poller.phase.value is PollPhase.Polling)
        assertEquals(0, polls)

        advanceTimeBy(2_999L)
        runCurrent()
        assertEquals(0, polls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, polls)
        assertTrue(poller.phase.value is PollPhase.Polling)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(2, polls)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(3, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)

        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(3, polls)
    }

    @Test
    fun stopsWhenTransitioningToPendingReviewAndOnLeave() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        var polls = 0
        poller.onResultState(AttemptResultResponse.State.GRADING, this) {
            polls++
            AttemptResultResponse.State.PENDING_REVIEW
        }
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)

        var leavePolls = 0
        poller.onResultState(AttemptResultResponse.State.GRADING, this) {
            leavePolls++
            AttemptResultResponse.State.GRADING
        }
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, leavePolls)

        poller.stop()
        assertEquals(PollPhase.Idle, poller.phase.value)
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(1, leavePolls)
    }

    @Test
    fun pausesInBackgroundAndResumesImmediatelyWithinOriginalDeadline() = runTest {
        val poller = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            intervalMillis = 3_000L,
            windowMillis = 120_000L,
        )
        var polls = 0
        val fetcher: suspend () -> AttemptResultResponse.State? = {
            polls++
            AttemptResultResponse.State.GRADING
        }

        poller.onResultState(AttemptResultResponse.State.GRADING, this, fetcher)
        val initialDeadline = (poller.phase.value as PollPhase.Polling).deadlineMillis
        assertEquals(120_000L, initialDeadline)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, polls)

        poller.onBackground()
        assertTrue(poller.phase.value is PollPhase.Paused)
        assertEquals(initialDeadline, (poller.phase.value as PollPhase.Paused).deadlineMillis)

        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(1, polls)

        poller.onForeground(this, fetcher)
        runCurrent()
        assertEquals(2, polls)
        val resumedPhase = poller.phase.value as PollPhase.Polling
        assertEquals(initialDeadline, resumedPhase.deadlineMillis)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(3, polls)

        advanceTimeBy(90_000L)
        runCurrent()
        assertEquals(PollPhase.TimedOut, poller.phase.value)
        val countAtTimeout = polls
        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(countAtTimeout, polls)
    }

    @Test
    fun timeoutAndReload() = runTest {
        val poller = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            intervalMillis = 3_000L,
            windowMillis = 120_000L,
        )
        var polls = 0
        poller.onResultState(AttemptResultResponse.State.GRADING, this) {
            polls++
            AttemptResultResponse.State.GRADING
        }

        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(PollPhase.TimedOut, poller.phase.value)
        val pollsBeforeTimeout = polls
        assertTrue(pollsBeforeTimeout > 0)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(pollsBeforeTimeout, polls)

        val gate = CompletableDeferred<AttemptResultResponse.State?>()
        var reloadCalls = 0
        poller.reloadFromTimeout(this) {
            reloadCalls++
            gate.await()
        }
        runCurrent()
        assertEquals(1, reloadCalls)
        assertTrue(poller.isReloading.value)

        poller.reloadFromTimeout(this) {
            reloadCalls++
            AttemptResultResponse.State.GRADING
        }
        runCurrent()
        assertEquals(1, reloadCalls)

        val nowAtReload = testScheduler.currentTime
        gate.complete(AttemptResultResponse.State.GRADING)
        runCurrent()
        assertFalse(poller.isReloading.value)

        val renewed = poller.phase.value as PollPhase.Polling
        assertEquals(nowAtReload + 120_000L, renewed.deadlineMillis)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(2, reloadCalls)

        poller.stop()
    }

    @Test
    fun pendingReviewPollsEvery60SecondsUntilScoredThenStops() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        val pending = AttemptResultResponse(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = false,
        )
        val scored = AttemptResultResponse(
            state = AttemptResultResponse.State.SCORED,
            regrading = false,
            essayAiPending = false,
        )
        var polls = 0
        poller.onResult(pending, this) {
            polls++
            scored
        }
        assertTrue(poller.phase.value is PollPhase.Polling)

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(0, polls)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(1, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)

        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals(1, polls)
    }

    @Test
    fun pendingReviewBackground10MinutesMakesZeroCallsAndForegroundPollsImmediately() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        val pending = AttemptResultResponse(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = false,
        )
        val scored = AttemptResultResponse(
            state = AttemptResultResponse.State.SCORED,
            regrading = false,
            essayAiPending = false,
        )
        var polls = 0
        val fetcher: suspend () -> AttemptResultResponse? = {
            polls++
            scored
        }

        poller.onResult(pending, this, fetcher)
        assertTrue(poller.phase.value is PollPhase.Polling)

        poller.onBackground()
        assertTrue(poller.phase.value is PollPhase.Paused)

        advanceTimeBy(600_000L)
        runCurrent()
        assertEquals(0, polls)

        poller.onForegroundResult(this, fetcher)
        runCurrent()
        assertEquals(1, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)

        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(1, polls)
    }

    @Test
    fun essayAiPendingPollsEvery5SecondsAndFallsBackTo60SecondsAfter2Minutes() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        val aiPending = AttemptResultResponse(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = true,
        )
        val pollTimes = mutableListOf<Long>()
        lateinit var fetcher: suspend () -> AttemptResultResponse?
        fetcher = {
            pollTimes.add(testScheduler.currentTime)
            poller.onResult(aiPending, this, fetcher)
            aiPending
        }
        poller.onResult(aiPending, this, fetcher)

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(listOf(5_000L), pollTimes)

        advanceTimeBy(5_000L)
        runCurrent()
        assertEquals(listOf(5_000L, 10_000L), pollTimes)

        advanceTimeBy(390_000L)
        runCurrent()
        assertTrue(poller.phase.value is PollPhase.Polling)

        val fastWindowPolls = pollTimes.filter { it < 120_000L }
        val slowWindowPolls = pollTimes.filter { it >= 120_000L }
        assertEquals((1..23).map { it * 5_000L }, fastWindowPolls)
        assertEquals(listOf(180_000L, 240_000L, 300_000L, 360_000L), slowWindowPolls)
        assertEquals(27, pollTimes.size)

        poller.stop()
    }

    @Test
    fun essayAiPendingForegroundAfter2MinutesStaysOn60SecondCadence() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        val aiPending = AttemptResultResponse(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = true,
        )
        val pollTimes = mutableListOf<Long>()
        lateinit var fetcher: suspend () -> AttemptResultResponse?
        fetcher = {
            pollTimes.add(testScheduler.currentTime)
            poller.onResult(aiPending, this, fetcher)
            aiPending
        }
        poller.onResult(aiPending, this, fetcher)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(listOf(5_000L, 10_000L), pollTimes)

        poller.onBackground()
        advanceTimeBy(130_000L)
        runCurrent()
        assertEquals(listOf(5_000L, 10_000L), pollTimes)

        poller.onForegroundResult(this, fetcher)
        runCurrent()
        assertEquals(listOf(5_000L, 10_000L, 140_000L), pollTimes)

        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals(
            listOf(5_000L, 10_000L, 140_000L, 200_000L, 260_000L, 320_000L),
            pollTimes,
        )

        poller.stop()
    }

    @Test
    fun scoredWithOpenAppealPollsEvery60SecondsUntilAppealCloses() = runTest {
        val poller = GradingPoller(clockMillis = { testScheduler.currentTime })
        val withOpenAppeal = AttemptResultResponse(
            state = AttemptResultResponse.State.SCORED,
            appeal = vn.unicom.thi360.core.network.generated.model.AttemptAppealStatus(
                canSubmit = false,
                openCase = vn.unicom.thi360.core.network.generated.model.AttemptOpenAppeal(state = "SUBMITTED"),
            ),
        )
        val appealClosed = AttemptResultResponse(
            state = AttemptResultResponse.State.SCORED,
            appeal = vn.unicom.thi360.core.network.generated.model.AttemptAppealStatus(
                canSubmit = true,
                openCase = null,
            ),
        )
        var polls = 0
        poller.onResult(withOpenAppeal, this) {
            polls++
            if (polls == 1) withOpenAppeal else appealClosed
        }

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(1, polls)
        assertTrue(poller.phase.value is PollPhase.Polling)

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(2, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)

        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(2, polls)
    }

    @Test
    fun deadlineDebtRunsCatchUpAt120sWhenStretchedAndGetStartedAt119sReturningAt121sDoesNotReplaceIt() = runTest {
        val attemptId = UUID.fromString("00000000-0000-7000-8000-000000000091")
        val hub = FakeRealtimeHub(initialHealth = Health.Connecting)
        val pollStartTimes = mutableListOf<Long>()
        val poller = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            realtimeHub = hub,
            defaultAttemptId = attemptId.toString(),
        )

        val gradingResp = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.GRADING,
        )
        val scoredResp = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.SCORED,
        )

        poller.onResult(gradingResp, this) {
            val startedAt = testScheduler.currentTime
            pollStartTimes += startedAt
            when {
                startedAt == 119_000L -> {
                    delay(2_000L)
                    gradingResp
                }
                startedAt >= 120_000L -> scoredResp
                else -> gradingResp
            }
        }
        runCurrent()

        advanceTimeBy(1_000L)
        runCurrent()
        hub.emitReady(atMillis = testScheduler.currentTime)
        runCurrent()
        assertEquals(listOf(1_000L), pollStartTimes)

        advanceTimeBy(118_000L)
        runCurrent()
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId.toString())
        runCurrent()

        advanceTimeBy(3_000L)
        runCurrent()

        assertTrue(
            "Must execute a catch-up GET starting >= 120_000ms after 119s GET finished at 121s; starts=$pollStartTimes",
            pollStartTimes.any { it >= 120_000L },
        )
        assertEquals("Catch-up returning SCORED must settle Idle, not TimedOut", PollPhase.Idle, poller.phase.value)
        poller.stop()
    }

    @Test
    fun deadlineDebtPingOnlyPast120sAndBackgroundAt119sForegroundAt125sWhenReadySlow() = runTest {
        val attemptId = "00000000-0000-7000-8000-000000000092"
        val hubA = FakeRealtimeHub(initialHealth = Health.Connecting)
        val startsA = mutableListOf<Long>()
        val pollerA = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            realtimeHub = hubA,
            defaultAttemptId = attemptId,
        )
        pollerA.onResultState(AttemptResultResponse.State.GRADING, this) {
            startsA += testScheduler.currentTime
            AttemptResultResponse.State.GRADING
        }
        advanceTimeBy(1_000L)
        hubA.emitReady(1_000L)
        runCurrent()

        advanceTimeBy(119_000L)
        runCurrent()
        assertTrue("Ping-only stretched window must run a catch-up GET at >= 120s; starts=$startsA", startsA.any { it >= 120_000L })
        assertEquals(PollPhase.TimedOut, pollerA.phase.value)
        pollerA.stop()

        val baseTime = testScheduler.currentTime
        val hubB = FakeRealtimeHub(initialHealth = Health.Connecting)
        val startsB = mutableListOf<Long>()
        val pollerB = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            realtimeHub = hubB,
            defaultAttemptId = attemptId,
        )
        pollerB.onResultState(AttemptResultResponse.State.GRADING, this) {
            val rel = testScheduler.currentTime - baseTime
            startsB += rel
            if (rel >= 120_000L) AttemptResultResponse.State.SCORED else AttemptResultResponse.State.GRADING
        }
        advanceTimeBy(1_000L)
        hubB.emitReady(testScheduler.currentTime)
        runCurrent()

        advanceTimeBy(118_000L)
        runCurrent()
        pollerB.onBackground()
        hubB.setHealth(Health.Connecting)
        advanceTimeBy(6_000L)
        runCurrent()

        pollerB.onForeground(this) {
            val rel = testScheduler.currentTime - baseTime
            startsB += rel
            AttemptResultResponse.State.SCORED
        }
        runCurrent()
        assertTrue("Foreground after 120s with slow ready must execute one catch-up GET; starts=$startsB", startsB.any { it >= 120_000L })
        assertEquals("Catch-up GET returning SCORED must not time out", PollPhase.Idle, pollerB.phase.value)
        pollerB.stop()
    }

    @Test
    fun aiDraft35SlowsTo60sPast120sWithoutTimedOutAndFallbackKeepsOriginalWindowAndCacheAttachDoesOneGet() = runTest {
        val attemptId = UUID.fromString("00000000-0000-7000-8000-000000000093")
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var polls = 0
        val aiDraft = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = true,
        )
        val poller = GradingPoller(
            clockMillis = { testScheduler.currentTime },
            realtimeHub = hub,
        )

        poller.onResult(aiDraft, this) {
            polls++
            aiDraft
        }
        runCurrent()
        assertEquals("Cache before subscribing to already-healthy hub must run exactly 1 GET", 1, polls)
        val originalDeadline = (poller.phase.value as PollPhase.Polling).deadlineMillis
        assertEquals(120_000L, originalDeadline)

        advanceTimeBy(40_000L)
        runCurrent()
        assertEquals(1, polls)
        hub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        runCurrent()
        assertEquals(2, polls)
        assertEquals(originalDeadline, (poller.phase.value as PollPhase.Polling).deadlineMillis)

        advanceTimeBy(80_000L)
        runCurrent()
        assertTrue("AI draft past 120s must remain Polling (slow 60s), not TimedOut", poller.phase.value is PollPhase.Polling)
        assertEquals(Long.MAX_VALUE, (poller.phase.value as PollPhase.Polling).deadlineMillis)

        val pollsAt120 = polls
        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(pollsAt120, polls)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(pollsAt120 + 1, polls)

        hub.notifySessionLost()
        runCurrent()
        val pollsAtLogout = polls
        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals(pollsAtLogout, polls)
        assertEquals(PollPhase.Idle, poller.phase.value)
    }

    @Test
    fun foregroundPolicyTransitionFromReentrantOnResultDoesNotLeakHubSubscriber() = runTest {
        val attemptId = UUID.fromString("00000000-0000-7000-8000-000000000099")
        val grading = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.GRADING,
            regrading = false,
            essayAiPending = false,
        )
        val aiDraftPending = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = true,
        )
        val slowWatch = AttemptResultResponse(
            attemptId = attemptId,
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            essayAiPending = false,
        )

        // Case 1: GRADING -> AI_DRAFT_PENDING on foreground BEFORE 120s deadline.
        run {
            val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
            val poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                realtimeHub = hub,
            )
            var nextResponse = grading
            lateinit var fetcher: suspend () -> AttemptResultResponse?
            fetcher = {
                val res = nextResponse
                poller.onResult(res, this, fetcher)
                res
            }

            poller.onResult(grading, this, fetcher)
            runCurrent()
            assertEquals(1, hub.subscriberCount)

            poller.onBackground()
            runCurrent()
            assertEquals(0, hub.subscriberCount)

            advanceTimeBy(10_000L)
            nextResponse = aiDraftPending
            poller.onForegroundResult(this, fetcher)
            runCurrent()

            assertEquals(
                "Reentrant onResult inside onForegroundResult (before 120s) must keep exactly 1 hub subscriber",
                1,
                hub.subscriberCount,
            )
            poller.stop()
            runCurrent()
            assertEquals("stop() must leave 0 hub subscribers", 0, hub.subscriberCount)
        }

        // Case 2: GRADING -> SLOW_WATCH on foreground AFTER 120s deadline (stretched window).
        run {
            val hub = FakeRealtimeHub(initialHealth = Health.Healthy(testScheduler.currentTime))
            val poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                realtimeHub = hub,
            )
            var nextResponse = grading
            lateinit var fetcher: suspend () -> AttemptResultResponse?
            fetcher = {
                val res = nextResponse
                poller.onResult(res, this, fetcher)
                res
            }

            poller.onResult(grading, this, fetcher)
            runCurrent()
            assertEquals(1, hub.subscriberCount)

            advanceTimeBy(119_000L)
            runCurrent()
            poller.onBackground()
            runCurrent()
            assertEquals(0, hub.subscriberCount)

            advanceTimeBy(6_000L)
            nextResponse = slowWatch
            poller.onForegroundResult(this, fetcher)
            runCurrent()

            assertEquals(
                "Reentrant onResult inside onForegroundResult (after 120s) must keep exactly 1 hub subscriber",
                1,
                hub.subscriberCount,
            )
            poller.stop()
            runCurrent()
            assertEquals("stop() after post-120s transition must leave 0 hub subscribers", 0, hub.subscriberCount)
        }
    }

    @Test
    fun onBackgroundOnUnconfinedDispatcherStopsCleanlyWithoutSpinningClosedWakeChannel() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        try {
            val poller = GradingPoller(
                clockMillis = { 0L },
                realtimeHub = hub,
                defaultAttemptId = UUID.randomUUID().toString(),
            )
            poller.onResultState(AttemptResultResponse.State.GRADING, scope) {
                AttemptResultResponse.State.GRADING
            }
            assertTrue(poller.phase.value is PollPhase.Polling)
            assertEquals(1, hub.subscriberCount)

            poller.onBackground()
            assertTrue(poller.phase.value is PollPhase.Paused)
            assertEquals(0, hub.subscriberCount)

            poller.onForeground(scope) { AttemptResultResponse.State.SCORED }
            assertEquals(PollPhase.Idle, poller.phase.value)
            assertEquals(0, hub.subscriberCount)
        } finally {
            scope.cancel()
            hub.close()
        }
    }
}
