package vn.unicom.thi360.feature.prepare

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.assertIsDisplayed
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
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.attemptId
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.busyState
import vn.unicom.thi360.feature.prepare.AutoRetryFixtures.startingStart
import vn.unicom.thi360.feature.prepare.waiting.AttemptWaitingScreen
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryChain
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryDecision
import vn.unicom.thi360.feature.prepare.waiting.AutoRetryPolicy
import vn.unicom.thi360.feature.prepare.waiting.GENERATION_BUSY_ABORT_REASON

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AutoRetryChainTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var storeRoot: File
    private lateinit var store: StartContextStore

    @Before
    fun setUp() {
        val (root, created) = AutoRetryFixtures.tempStore("thi360-auto-retry-chain-")
        storeRoot = root
        store = created
    }

    @After
    fun tearDown() {
        storeRoot.deleteRecursively()
    }

    @Test
    fun policyCountsTheChainAndGivesUpAfterTheThirdRestart() {
        val policy = AutoRetryPolicy()
        val random = AutoRetryFixtures.fixedRandom(0.5)
        var chain = AutoRetryChain()
        val delays = mutableListOf<Long>()
        repeat(3) {
            val decision = policy.next(chain, GENERATION_BUSY_ABORT_REASON, random)
            check(decision is AutoRetryDecision.Retry) { "restart ${it + 1} expected, got $decision" }
            delays += decision.delayMs
            chain = decision.chain
        }
        assertEquals(listOf(2_000L, 4_000L, 8_000L), delays)
        assertEquals(AutoRetryChain(used = 3), chain)
        assertEquals(AutoRetryDecision.GiveUp, policy.next(chain, GENERATION_BUSY_ABORT_REASON, random))
        assertEquals(AutoRetryDecision.NotEligible, policy.next(AutoRetryChain(), "GENERATION_TIMEOUT", random))
        assertEquals(AutoRetryDecision.NotEligible, policy.next(AutoRetryChain(), null, random))
    }

    @Test
    fun chainSurvivesThreeAttemptIdsWhenTheWaitingScreenIsRebuiltForEachAndStopsAtTheThird() {
        val api = ScriptedPrepareApi()
        api.stateFor = { id -> ApiResult.Success(busyState(id)) }
        api.enqueueStart(
            ApiResult.Success(startingStart(attemptId(2))),
            ApiResult.Success(startingStart(attemptId(3))),
            ApiResult.Success(startingStart(attemptId(4))),
        )
        store.save(
            attemptId(1),
            StartContext(
                entitlementId = "00000000-0000-7000-8000-000000000001",
                examTitle = "HSA",
                examKindLabel = "HSA",
            ),
        )
        var currentAttemptId by mutableStateOf(attemptId(1).toString())
        var currentChain by mutableStateOf<AutoRetryChain?>(AutoRetryChain())
        val mounted = mutableListOf<String>()

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                key(currentAttemptId) {
                    mounted += currentAttemptId
                    AttemptWaitingScreen(
                        attemptId = currentAttemptId,
                        examTitle = "HSA",
                        context = null,
                        origin = WaitingOrigin.Player,
                        onReady = {},
                        onRestarted = { restart ->
                            currentChain = restart.chain
                            currentAttemptId = restart.attemptId
                        },
                        onOpenPrepare = {},
                        onMyExams = {},
                        autoRetryChain = currentChain,
                        random = AutoRetryFixtures.fixedRandom(0.5),
                        prepareApi = api,
                        startContextStore = store,
                        clockMillis = { composeRule.mainClock.currentTime },
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeBy(1_000L + 2_000L + 1_000L + 4_000L + 1_000L + 8_000L + 1_000L)
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()

        assertEquals(3, api.startKeys.size)
        assertEquals(
            listOf(attemptId(1), attemptId(2), attemptId(3), attemptId(4)).map { it.toString() },
            mounted.distinct(),
        )
        assertEquals(AutoRetryChain(used = 3), currentChain)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).assertIsDisplayed()
        assertTrue(api.stateCalls.contains(attemptId(4)))
    }

    @Test
    fun startedFromAnAlreadyAbortedRouteWithoutAChainShowsTheErrorScreen() {
        val api = ScriptedPrepareApi()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                AttemptWaitingScreen(
                    attemptId = attemptId(1).toString(),
                    examTitle = "HSA",
                    context = null,
                    origin = WaitingOrigin.Player,
                    onReady = {},
                    onRestarted = {},
                    onOpenPrepare = {},
                    onMyExams = {},
                    initialState = AttemptStateResponse.State.ABORTED,
                    initialAbortReason = GENERATION_BUSY_ABORT_REASON,
                    prepareApi = api,
                    startContextStore = store,
                    clockMillis = { composeRule.mainClock.currentTime },
                )
            }
        }
        composeRule.mainClock.advanceTimeBy(60_000L)
        composeRule.waitForIdle()
        assertEquals(0, api.startKeys.size)
        composeRule.onNodeWithTag(PrepareTestTags.WAITING_RETRY_BUTTON).assertIsDisplayed()
    }
}
