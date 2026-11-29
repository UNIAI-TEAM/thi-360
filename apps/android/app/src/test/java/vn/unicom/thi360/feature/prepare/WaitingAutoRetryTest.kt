package vn.unicom.thi360.feature.prepare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.ApiError
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.StartAttemptResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyStart
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyState
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.startingStart
import vn.unicom.thi360.feature.prepare.waiting.AttemptRestart
import vn.unicom.thi360.feature.prepare.waiting.AttemptWaitingScreen
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryChain

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class WaitingAutoRetryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var storeRoot: File
    private lateinit var store: StartContextStore
    private val restarts = mutableListOf<AttemptRestart>()

    @Before
    fun setUp() {
        val (root, created) = AutoRetryFixtures.tempStore("thi360-waiting-auto-retry-")
        storeRoot = root
        store = created
        store.save(
            attemptId(1),
            StartContext(
                entitlementId = "00000000-0000-7000-8000-000000000001",
                examTitle = "HSA",
                examKindLabel = "HSA",
            ),
        )
    }

    @After
    fun tearDown() {
        storeRoot.deleteRecursively()
    }

    private fun mount(
        api: ScriptedPrepareApi,
        chain: AutoRetryChain? = AutoRetryChain(),
        initialState: AttemptStateResponse.State = AttemptStateResponse.State.STARTING,
        initialAbortReason: String? = null,
        restorationTester: StateRestorationTester? = null,
        shown: () -> Boolean = { true },
    ) {
        composeRule.mainClock.autoAdvance = false
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                if (shown()) {
                    AttemptWaitingScreen(
                        attemptId = attemptId(1).toString(),
                        examTitle = "HSA",
                        context = null,
                        origin = WaitingOrigin.Player,
                        onReady = {},
                        onRestarted = { restarts += it },
                        onOpenPrepare = {},
                        onMyExams = {},
                        initialState = initialState,
                        initialAbortReason = initialAbortReason,
                        autoRetryChain = chain,
                        random = AutoRetryFixtures.fixedRandom(0.5),
                        prepareApi = api,
                        startContextStore = store,
                        clockMillis = { composeRule.mainClock.currentTime },
                    )
                }
            }
        }
        if (restorationTester != null) restorationTester.setContent(content) else composeRule.setContent(content)
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun advance(ms: Long) {
        composeRule.mainClock.advanceTimeBy(ms)
        composeRule.waitForIdle()
    }

    private fun failedShown(): Boolean =
        composeRule.onAllNodes(hasTestTag(PrepareTestTags.WAITING_FAILED_SECTION)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun busyAbortKeepsTheWaitingScreenAndRestartsAfterTwoSeconds() {
        val api = ScriptedPrepareApi()
        api.stateFor = { id -> ApiResult.Success(busyState(id)) }
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        mount(api)

        advance(1_000L)
        assertEquals(listOf(attemptId(1)), api.stateCalls.distinct())
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
        assertTrue(!failedShown())

        advance(1_900L)
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()

        advance(200L)
        assertEquals(1, api.startKeys.size)
        val restart = restarts.single()
        assertEquals(attemptId(2).toString(), restart.attemptId)
        assertEquals(1, restart.chain?.used)
        assertTrue("waited time includes the delay", (restart.chain?.waitedMs ?: 0L) >= 2_000L)
        // R1-1: the hand-off keeps the body that was showing; the error body never appears.
        assertTrue(!failedShown())
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
    }

    @Test
    fun busyBodyIsHandedToTheNextAttemptAndKeptWhileItWaits() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        mount(
            api,
            chain = AutoRetryChain(used = 1, waitedMs = 120_000L),
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
        )
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_BUSY_SECTION).assertIsDisplayed()
        advance(4_100L)
        assertEquals(AutoRetryChain(used = 2, waitedMs = 124_000L), restarts.single().chain)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_BUSY_SECTION).assertIsDisplayed()
        assertTrue(!failedShown())
    }

    @Test
    fun nextAttemptThatWaitedPastTheBusyThresholdOpensOnTheBusyBody() {
        val api = ScriptedPrepareApi()
        mount(api, chain = AutoRetryChain(used = 1, waitedMs = 95_000L))
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_BUSY_SECTION).assertIsDisplayed()
    }

    @Test
    fun routeEnteredAbortedByBusyRestartsWithTheNextCountOfTheChain() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        mount(
            api,
            chain = AutoRetryChain(used = 2),
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
        )
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
        advance(7_900L)
        assertEquals(0, api.startKeys.size)
        advance(200L)
        assertEquals(listOf(AttemptRestart(attemptId(2).toString(), AutoRetryChain(used = 3, waitedMs = 8_000L))), restarts)
    }

    @Test
    fun exhaustedChainShowsTheErrorScreenAndRetryOpensANewChain() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        mount(
            api,
            chain = AutoRetryChain(used = 3),
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
        )
        advance(60_000L)
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_REASON)
            .assertTextContains("Hệ thống đang có nhiều yêu cầu tạo đề", substring = true)

        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).performClick()
        advance(100L)
        assertEquals(1, api.startKeys.size)
        assertEquals(listOf(AttemptRestart(attemptId(2).toString(), AutoRetryChain(used = 0))), restarts)
    }

    @Test
    fun otherAbortReasonsShowTheErrorScreenWithoutRestarting() {
        val api = ScriptedPrepareApi()
        api.stateFor = { id ->
            ApiResult.Success(busyState(id).copy(abortReason = AttemptStateResponse.AbortReason.STALE_STARTING))
        }
        mount(api)
        advance(60_000L)
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).assertIsDisplayed()
    }

    private fun assertFailingRestartStopsTheChain(failure: ApiResult<StartAttemptResponse>) {
        val api = ScriptedPrepareApi()
        api.enqueueStart(failure)
        mount(
            api,
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
        )
        advance(2_100L)
        assertEquals(1, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_ERROR).assertIsDisplayed()
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).assertIsDisplayed()
        advance(60_000L)
        assertEquals(1, api.startKeys.size)
        assertTrue(restarts.isEmpty())
    }

    @Test
    fun networkFailureOfTheRestartCallShowsTheStartErrorAndStops() =
        assertFailingRestartStopsTheChain(ApiResult.NetworkFailure(java.io.IOException("offline")))

    @Test
    fun conflictOfTheRestartCallShowsTheStartErrorAndStops() =
        assertFailingRestartStopsTheChain(ApiResult.HttpFailure(409, ApiError("NO_ATTEMPTS_LEFT", "none")))

    @Test
    fun serverErrorOfTheRestartCallShowsTheStartErrorAndStops() =
        assertFailingRestartStopsTheChain(ApiResult.HttpFailure(500, ApiError("INTERNAL", "boom")))

    @Test
    fun leavingTheScreenDuringTheDelayCancelsTheRestart() {
        val api = ScriptedPrepareApi()
        api.enqueueStart(ApiResult.Success(startingStart(attemptId(2))))
        var shown by mutableStateOf(true)
        mount(
            api,
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
            shown = { shown },
        )
        advance(1_000L)
        composeRule.runOnIdle { shown = false }
        advance(60_000L)
        assertEquals(0, api.startKeys.size)
    }

    @Test
    fun stateSavedOutsideAConfigurationChangeRestoresTheErrorScreenWithoutRestarting() {
        // R1-4: on API 26-27 the state is saved before onStop, and a process can die in the
        // background. A save that is not a configuration change must not carry the chain.
        val api = ScriptedPrepareApi()
        val tester = StateRestorationTester(composeRule)
        mount(
            api,
            chain = AutoRetryChain(used = 1),
            initialState = AttemptStateResponse.State.ABORTED,
            initialAbortReason = "GENERATION_BUSY",
            restorationTester = tester,
        )
        advance(3_000L)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_POLLING_SECTION).assertIsDisplayed()
        // The tester disposes and re-adds the content in two idle steps; they need frames to run.
        composeRule.mainClock.autoAdvance = true
        tester.emulateSavedInstanceStateRestore()
        composeRule.mainClock.autoAdvance = false
        advance(60_000L)
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_FAILED_REASON)
            .assertTextContains("Hệ thống đang có nhiều yêu cầu tạo đề", substring = true)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).assertIsDisplayed()
    }
}
