package vn.unicom.thi360.feature.prepare

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import vn.unicom.thi360.core.network.ApiError
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyStart
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.startingStart

@OptIn(ExperimentalCoroutinesApi::class)
class PrepareViewModelAutoRetryTest {

    private lateinit var storeRoot: File
    private lateinit var store: StartContextStore
    private val entitlementId = PrepareTestFixtures.loadPrepare("per-part").entitlementId.toString()

    @Before
    fun setUp() {
        val (root, created) = AutoRetryFixtures.tempStore("thi360-vm-auto-retry-")
        storeRoot = root
        store = created
    }

    @Test
    fun stalePreparationReloadsWithoutSpendingAnotherAttempt() = runTest {
        val first = PrepareTestFixtures.loadPrepare("per-part")
        val api = ScriptedPrepareApi(first)
        val vm = viewModel(api)
        val oldToken = requireNotNull(first.preparationToken)
        api.prepareResponse = first.copy(preparationToken = "fresh-proof")
        api.enqueueStart(ApiResult.HttpFailure(409, ApiError("PREPARATION_STALE", "Reload")))
        vm.startAttempt()
        runCurrent()
        assertEquals(listOf(oldToken), api.startRequests.map { it.preparationToken })
        assertEquals("fresh-proof", (vm.state.value.load as LoadState.Loaded).value.preparationToken)
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(1))))
        vm.startAttempt()
        runCurrent()
        assertEquals(listOf(oldToken, "fresh-proof"), api.startRequests.map { it.preparationToken })
        assertTrue(api.startKeys[0] != api.startKeys[1])
    }

    @After
    fun tearDown() {
        storeRoot.deleteRecursively()
    }

    private fun TestScope.viewModel(
        api: ScriptedPrepareApi,
        randomValue: Double = 0.5,
        opened: MutableList<String> = mutableListOf(),
    ): PrepareViewModel = PrepareViewModel(
        entitlementId = entitlementId,
        api = api,
        startContextStore = store,
        scope = backgroundScope,
        clockMillis = { testScheduler.currentTime },
        onOpenAttempt = { opened += it },
        random = AutoRetryFixtures.fixedRandom(randomValue),
    ).also {
        it.ensureLoaded()
        runCurrent()
    }

    private fun TestScope.recordWaiting(vm: PrepareViewModel): List<WaitingPhase?> {
        val seen = mutableListOf<WaitingPhase?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.state.collect { seen += it.waiting }
        }
        return seen
    }

    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun busyRestartsAutomaticallyAfter2Then4Then8SecondsWithoutShowingTheErrorScreen() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(busyStart(attemptId(1))),
            ApiResult.Success(busyStart(attemptId(2))),
            ApiResult.Success(busyStart(attemptId(3))),
            ApiResult.Success(startingStart(attemptId(4))),
        )
        val vm = viewModel(api)
        val seen = recordWaiting(vm)

        vm.startAttempt()
        runCurrent()
        assertEquals(1, api.startKeys.size)
        assertEquals(WaitingPhase.AutoRetrying(used = 1, showsBusy = false), vm.state.value.waiting)

        val expectedDelays = listOf(2_000L, 4_000L, 8_000L)
        expectedDelays.forEachIndexed { index, delayMs ->
            advance(delayMs - 1)
            assertEquals("no call before ${delayMs}ms", index + 1, api.startKeys.size)
            advance(1)
            assertEquals("call at ${delayMs}ms", index + 2, api.startKeys.size)
        }

        assertEquals(attemptId(4), vm.state.value.waitingAttemptId)
        assertTrue(vm.state.value.waiting is WaitingPhase.Polling)
        assertTrue("error screen never shown: $seen", seen.none { it is WaitingPhase.Failed })
    }

    @Test
    fun jitterStaysWithinTwentyPercentOfTheBaseDelay() = runTest {
        listOf(0.0 to 1_600L, 1.0 to 2_400L).forEach { (randomValue, expectedDelay) ->
            val api = ScriptedPrepareApi()
            api.enqueueStart(
                ApiResult.Success(busyStart(attemptId(1))),
                ApiResult.Success(startingStart(attemptId(2))),
            )
            val vm = viewModel(api, randomValue = randomValue)
            vm.startAttempt()
            runCurrent()
            advance(expectedDelay - 1)
            assertEquals(1, api.startKeys.size)
            advance(1)
            assertEquals(2, api.startKeys.size)
            vm.clear()
        }
    }

    @Test
    fun busyStartingAttemptDetectedByPollingKeepsTheBusyScreenAcrossTheRestart() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(startingStart(attemptId(1))),
            ApiResult.Success(startingStart(attemptId(2))),
        )
        var firstBusy = false
        api.stateFor = { id ->
            if (id == attemptId(1) && firstBusy) {
                ApiResult.Success(AutoRetryFixtures.busyState(id))
            } else {
                ApiResult.Success(AutoRetryFixtures.startingState(id))
            }
        }
        val vm = viewModel(api)

        vm.startAttempt()
        runCurrent()
        advance(91_000L)
        assertEquals(WaitingPhase.Busy, vm.state.value.waiting)

        firstBusy = true
        advance(5_000L)
        assertEquals(WaitingPhase.AutoRetrying(used = 1, showsBusy = true), vm.state.value.waiting)

        advance(2_000L)
        assertEquals(2, api.startKeys.size)
        assertEquals(attemptId(2), vm.state.value.waitingAttemptId)
        assertEquals(WaitingPhase.Busy, vm.state.value.waiting)
    }

    @Test
    fun afterTheThirdAutomaticRestartStaysBusyTheErrorScreenShowsAndRetryOpensANewChain() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(busyStart(attemptId(1))),
            ApiResult.Success(busyStart(attemptId(2))),
            ApiResult.Success(busyStart(attemptId(3))),
            ApiResult.Success(busyStart(attemptId(4))),
        )
        val vm = viewModel(api)

        vm.startAttempt()
        runCurrent()
        advance(2_000L + 4_000L + 8_000L)
        assertEquals(4, api.startKeys.size)
        assertEquals(WaitingPhase.Failed("GENERATION_BUSY"), vm.state.value.waiting)
        assertEquals(attemptId(4), vm.state.value.waitingAttemptId)

        advance(60_000L)
        assertEquals(4, api.startKeys.size)

        api.enqueueStart(
            ApiResult.Success(busyStart(attemptId(5))),
            ApiResult.Success(startingStart(attemptId(6))),
        )
        vm.retryFromWaiting()
        runCurrent()
        assertEquals(5, api.startKeys.size)
        assertEquals(WaitingPhase.AutoRetrying(used = 1, showsBusy = false), vm.state.value.waiting)
        advance(2_000L)
        assertEquals(6, api.startKeys.size)
        assertEquals(attemptId(6), vm.state.value.waitingAttemptId)
    }

    @Test
    fun otherAbortReasonsNeverRestartAutomatically() = runTest {
        val reasons = StartAttemptResponse.AbortReason.entries
            .filter { it != StartAttemptResponse.AbortReason.GENERATION_BUSY }
        val knownNonBusyReasons = reasons.filter { it != StartAttemptResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API }
        assertTrue("Expected known non-busy abort reasons", knownNonBusyReasons.isNotEmpty())
        assertTrue(
            "Expected UNKNOWN_DEFAULT_OPEN_API to be covered",
            StartAttemptResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API in reasons,
        )
        reasons.forEach { reason ->
            val api = ScriptedPrepareApi()
            api.enqueueStart(ApiResult.Success(AutoRetryFixtures.abortedStart(attemptId(1), reason)))
            val vm = viewModel(api)
            vm.startAttempt()
            runCurrent()
            advance(60_000L)
            assertEquals(reason.value, 1, api.startKeys.size)
            val expectedReason = reason
                .takeUnless { it == StartAttemptResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API }
                ?.value
            assertEquals(WaitingPhase.Failed(expectedReason), vm.state.value.waiting)
            vm.clear()
        }
    }

    @Test
    fun otherAbortReasonsSeenByPollingNeverRestartAutomatically() = runTest {
        val reasons = vn.unicom.thi360.core.network.generated.model.AttemptStateResponse.AbortReason.entries
            .filter { it != vn.unicom.thi360.core.network.generated.model.AttemptStateResponse.AbortReason.GENERATION_BUSY }
        assertTrue(
            vn.unicom.thi360.core.network.generated.model.AttemptStateResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API in reasons,
        )
        reasons.forEach { abortReason ->
            val api = ScriptedPrepareApi()
            api.enqueueStart(ApiResult.Success(startingStart(attemptId(1))))
            api.stateFor = { id ->
                ApiResult.Success(
                    AutoRetryFixtures.busyState(id).copy(abortReason = abortReason),
                )
            }
            val vm = viewModel(api)
            vm.startAttempt()
            runCurrent()
            advance(60_000L)
            assertEquals(abortReason.value, 1, api.startKeys.size)
            val expectedReason = abortReason
                .takeUnless {
                    it == vn.unicom.thi360.core.network.generated.model.AttemptStateResponse.AbortReason.UNKNOWN_DEFAULT_OPEN_API
                }
                ?.value
            assertEquals(WaitingPhase.Failed(expectedReason), vm.state.value.waiting)
            vm.clear()
        }
    }

    @Test
    fun failingRestartCallStopsTheChainAndShowsTheExistingStartError() = runTest {
        val failures = listOf<ApiResult<StartAttemptResponse>>(
            ApiResult.NetworkFailure(java.io.IOException("offline")),
            ApiResult.HttpFailure(409, ApiError("NO_ATTEMPTS_LEFT", "none left")),
            ApiResult.HttpFailure(500, ApiError("INTERNAL", "boom")),
        )
        failures.forEach { failure ->
            val api = ScriptedPrepareApi()
            api.enqueueStart(ApiResult.Success(busyStart(attemptId(1))), failure)
            val vm = viewModel(api)
            vm.startAttempt()
            runCurrent()
            advance(2_000L)
            assertEquals(2, api.startKeys.size)
            assertEquals(
                WaitingPhase.RetryRefused(StartErrorMessage.fromApiFailure(failure)),
                vm.state.value.waiting,
            )
            advance(60_000L)
            assertEquals(2, api.startKeys.size)
            vm.clear()
        }
    }

    @Test
    fun leavingTheFlowCancelsThePendingRestart() = runTest {
        listOf<(PrepareViewModel) -> Unit>({ it.clear() }, { it.stopWaiting() }).forEach { leave ->
            val api = ScriptedPrepareApi()
            api.enqueueStart(ApiResult.Success(busyStart(attemptId(1))))
            val vm = viewModel(api)
            vm.startAttempt()
            runCurrent()
            advance(1_000L)
            leave(vm)
            advance(60_000L)
            assertEquals(1, api.startKeys.size)
        }
    }

    @Test
    fun manualRetryDuringThePendingRestartSendsExactlyOneCall() = runTest {
        val api = ScriptedPrepareApi()
        api.enqueueStart(
            ApiResult.Success(busyStart(attemptId(1))),
            ApiResult.Success(startingStart(attemptId(2))),
        )
        val vm = viewModel(api)
        vm.startAttempt()
        runCurrent()
        advance(1_000L)

        vm.retryFromWaiting()
        vm.retryFromWaiting()
        runCurrent()
        advance(60_000L)
        assertEquals(2, api.startKeys.size)
        assertEquals(attemptId(2), vm.state.value.waitingAttemptId)
    }
}
