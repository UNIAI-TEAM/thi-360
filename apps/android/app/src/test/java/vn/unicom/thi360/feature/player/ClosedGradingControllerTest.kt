package vn.unicom.thi360.feature.player

import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.feature.result.GradingPoller
import vn.unicom.thi360.feature.result.PollPhase

@OptIn(ExperimentalCoroutinesApi::class)
class ClosedGradingControllerTest {

    private fun resultResponse(
        state: AttemptResultResponse.State,
        displayScore: BigDecimal? = if (state == AttemptResultResponse.State.SCORED) BigDecimal("4.5") else null,
        scaleMax: BigDecimal? = BigDecimal("5"),
    ): AttemptResultResponse = AttemptResultResponse(
        attemptId = UUID.fromString("00000000-0000-7000-8000-000000000001"),
        examId = UUID.fromString("00000000-0000-7000-8000-000000000002"),
        examVersionNo = 1,
        examName = "HSA Toán",
        examKindCode = "HSA",
        scope = "PART",
        attemptNo = 1,
        state = state,
        regrading = false,
        startedAt = OffsetDateTime.parse("2026-12-07T08:10:00Z"),
        finishedAt = OffsetDateTime.parse("2026-12-07T08:17:00Z"),
        displayScore = displayScore,
        rawScore = displayScore,
        scaleMax = scaleMax,
        rawMaxScore = scaleMax,
        reviewAvailable = state == AttemptResultResponse.State.SCORED,
    )

    @Test
    fun pollsGradingToScoredEveryThreeSecondsAndStops() = runTest {
        val responses = ArrayDeque(
            listOf(
                ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING)),
                ApiResult.Success(resultResponse(AttemptResultResponse.State.SCORED)),
            ),
        )
        var calls = 0
        val controller = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                calls += 1
                responses.removeFirst()
            },
            scope = this,
            poller = GradingPoller(clockMillis = { testScheduler.currentTime }),
        )

        controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        runCurrent()
        assertTrue(controller.state.value.pollPhase is PollPhase.Polling)
        assertEquals(0, calls)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, calls)
        assertEquals(AttemptResultResponse.State.GRADING, controller.state.value.result?.state)
        assertTrue(controller.state.value.pollPhase is PollPhase.Polling)

        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(AttemptResultResponse.State.SCORED, controller.state.value.result?.state)
        assertEquals(BigDecimal("4.5"), controller.state.value.result?.displayScore)
        assertEquals(PollPhase.Idle, controller.state.value.pollPhase)

        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(2, calls)
        controller.close()
    }

    @Test
    fun stopsOnPendingReviewAndGradingErrorAndDoesNotPollWhenAlreadyScored() = runTest {
        var scoredCalls = 0
        val alreadyScored = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                scoredCalls += 1
                ApiResult.Success(resultResponse(AttemptResultResponse.State.SCORED))
            },
            scope = this,
            poller = GradingPoller(clockMillis = { testScheduler.currentTime }),
        )
        alreadyScored.onClosedAttemptState(AttemptStateResponse.State.SCORED)
        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(0, scoredCalls)
        assertNull(alreadyScored.state.value.result)
        alreadyScored.close()

        var pendingCalls = 0
        val pendingController = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                pendingCalls += 1
                ApiResult.Success(resultResponse(AttemptResultResponse.State.PENDING_REVIEW))
            },
            scope = this,
            poller = GradingPoller(clockMillis = { testScheduler.currentTime }),
        )
        pendingController.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, pendingCalls)
        assertEquals(AttemptResultResponse.State.PENDING_REVIEW, pendingController.state.value.result?.state)
        assertEquals(PollPhase.Idle, pendingController.state.value.pollPhase)
        pendingController.close()

        var errorCalls = 0
        val errorController = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                errorCalls += 1
                ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING_ERROR))
            },
            scope = this,
            poller = GradingPoller(clockMillis = { testScheduler.currentTime }),
        )
        errorController.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, errorCalls)
        assertEquals(AttemptResultResponse.State.GRADING_ERROR, errorController.state.value.result?.state)
        assertEquals(PollPhase.Idle, errorController.state.value.pollPhase)
        errorController.close()
    }

    @Test
    fun timesOutAfterTwoMinutesAndReloadRecoversOrRestartsWindow() = runTest {
        var calls = 0
        var returnScored = false
        val controller = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                calls += 1
                if (returnScored) {
                    ApiResult.Success(resultResponse(AttemptResultResponse.State.SCORED))
                } else {
                    ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING))
                }
            },
            scope = this,
            poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                intervalMillis = 3_000L,
                windowMillis = 120_000L,
            ),
        )

        controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        advanceTimeBy(120_000L)
        runCurrent()
        assertTrue(controller.state.value.isTimedOut)
        val callsAtTimeout = calls
        assertTrue(callsAtTimeout >= 39)

        advanceTimeBy(15_000L)
        runCurrent()
        assertEquals(callsAtTimeout, calls)

        // Reload while still GRADING restarts a fresh 2-minute window
        controller.reloadFromTimeout()
        runCurrent()
        assertEquals(callsAtTimeout + 1, calls)
        assertFalse(controller.state.value.isTimedOut)
        assertTrue(controller.state.value.pollPhase is PollPhase.Polling)

        // Next scheduled poll returns SCORED and stops
        returnScored = true
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(callsAtTimeout + 2, calls)
        assertEquals(AttemptResultResponse.State.SCORED, controller.state.value.result?.state)
        assertEquals(PollPhase.Idle, controller.state.value.pollPhase)
        controller.close()
    }

    @Test
    fun pausesInBackgroundAndResumesInForegroundWithinWindowOrTimesOutAfterWindow() = runTest {
        var calls = 0
        val controller = ClosedGradingController(
            attemptId = "00000000-0000-7000-8000-000000000001",
            fetchResult = {
                calls += 1
                ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING))
            },
            scope = this,
            poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                intervalMillis = 3_000L,
                windowMillis = 120_000L,
            ),
        )

        controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        advanceTimeBy(3_000L)
        runCurrent()
        assertEquals(1, calls)

        // Background pauses polling completely
        controller.onBackground()
        runCurrent()
        assertTrue(controller.state.value.pollPhase is PollPhase.Paused)
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(1, calls)

        // Foreground within window polls immediately and resumes 3s schedule
        controller.onForeground()
        runCurrent()
        assertEquals(2, calls)
        assertTrue(controller.state.value.pollPhase is PollPhase.Polling)

        // Background past original deadline -> foreground marks TimedOut without polling
        controller.onBackground()
        advanceTimeBy(100_000L)
        runCurrent()
        assertEquals(2, calls)

        controller.onForeground()
        runCurrent()
        assertEquals(2, calls)
        assertTrue(controller.state.value.isTimedOut)
        controller.close()
    }

    @Test
    fun healthyHubSignalUpdatesClosedGradingResultAndWrongKeyOrLogoutStopsCalls() = runTest {
        val attemptId = "00000000-0000-7000-8000-000000000001"
        val hub = FakeRealtimeHub(initialHealth = Health.Connecting)
        var calls = 0
        var scored = false

        val controller = ClosedGradingController(
            attemptId = attemptId,
            fetchResult = {
                calls += 1
                if (scored) {
                    ApiResult.Success(resultResponse(AttemptResultResponse.State.SCORED))
                } else {
                    ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING))
                }
            },
            scope = this,
            poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                realtimeHub = hub,
            ),
        )

        controller.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        runCurrent()
        hub.emitReady(0L)
        runCurrent()
        assertEquals(1, calls)

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = "00000000-0000-7000-8000-000000009999")
        runCurrent()
        assertEquals(1, calls)

        scored = true
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(AttemptResultResponse.State.SCORED, controller.state.value.result?.state)
        assertEquals(PollPhase.Idle, controller.state.value.pollPhase)

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(2, calls)
        controller.close()

        // Logout while GRADING must stop polling and ignore further signals/time advance.
        val logoutHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var logoutCalls = 0
        val logoutController = ClosedGradingController(
            attemptId = attemptId,
            fetchResult = {
                logoutCalls += 1
                ApiResult.Success(resultResponse(AttemptResultResponse.State.GRADING))
            },
            scope = this,
            poller = GradingPoller(
                clockMillis = { testScheduler.currentTime },
                realtimeHub = logoutHub,
            ),
        )
        logoutController.onClosedAttemptState(AttemptStateResponse.State.GRADING)
        runCurrent()
        val callsBeforeLogout = logoutCalls
        assertTrue(callsBeforeLogout >= 1)

        logoutHub.notifySessionLost()
        runCurrent()
        assertEquals(PollPhase.Idle, logoutController.state.value.pollPhase)
        logoutHub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        advanceTimeBy(180_000L)
        runCurrent()
        assertEquals("Logout must stop ClosedGradingController polling", callsBeforeLogout, logoutCalls)
        logoutController.close()
    }
}
