package vn.unicom.thi360.feature.result

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.onNodeWithText
import androidx.navigation.compose.rememberNavController
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.feature.player.PlayerTestTags
import vn.unicom.thi360.feature.result.review.ReviewTestTags
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.LocalResultDependenciesOverride
import vn.unicom.thi360.shell.routes.ResultRouteDependencies
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
class ResultNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var server: ContractFakeServer
    private lateinit var connectivity: MutableConnectivityMonitor

    @Before
    fun setUp() {
        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        connectivity = MutableConnectivityMonitor(initialOnline = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    @Config(qualifiers = "vi-rVN")
    fun resultScreenDoesNotShowSupportShortcut() {
        val attempt = ResultTestFixtures.ATTEMPT_UUID_1
        val revision = java.util.UUID.randomUUID().toString()
        val response = org.json.JSONObject(ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"))
            .put("officialRevisionId", revision)
        server.respondJson("GET", "/api/v1/me/attempts/$attempt/result", 200, response.toString())
        val deps = createDeps()
        lateinit var nav: AppNavigator
        composeRule.setContent {
            val controller = rememberNavController()
            nav = AppNavigator(controller)
            CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                Thi360App(preferences = AppPreferences(locale = AppLocale.VI), navController = controller, navigator = nav)
            }
        }
        composeRule.runOnIdle { nav.openResult(attempt) }
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Báo vấn đề").assertDoesNotExist()
    }

    private fun createDeps(
        clockMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    ): ResultRouteDependencies {
        val stack = ResultTestFixtures.createSignedInStack(server = server, clockMillis = clockMillis)
        val repository = ResultRepository.fromSessionStack(stack, clockMillis = clockMillis)
        return ResultRouteDependencies(
            repository = repository,
            connectivityMonitor = connectivity,
            assetSourceFactory = { _, _ -> null },
            formulaEngineFactory = { SourceBoxFormulaEngine() },
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun resultFromAttemptReplacesAttemptAndTabButtonsTriggerReload() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )
        val deps = createDeps()
        var navigator: AppNavigator? = null

        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }
        val nav = checkNotNull(navigator)

        composeRule.waitForIdle()
        composeRule.runOnIdle { nav.openAttempt(attemptId) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(PlayerTestTags.SCREEN).assertIsDisplayed()
        assertEquals(
            attemptId,
            nav.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID),
        )

        composeRule.runOnIdle { nav.openResultFromAttempt(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.screenFor(attemptId)).assertIsDisplayed()

        composeRule.onNodeWithTag(ResultTestTags.BACK_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.MyExams)).assertIsDisplayed()

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        composeRule.waitForIdle()
        composeRule.runOnIdle { nav.openResult(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.CONTENT_LIST))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.MY_EXAMS_BUTTON))

        val beforeMyExamsReload = nav.reloadCounters.value[Destination.MyExams] ?: 0L
        composeRule.onNodeWithTag(ResultTestTags.MY_EXAMS_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.MyExams)).assertIsSelected()
        assertEquals(beforeMyExamsReload + 1L, nav.reloadCounters.value[Destination.MyExams])

        composeRule.runOnIdle { nav.openResult(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.CONTENT_LIST))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.HISTORY_BUTTON))
        val beforeHistoryReload = nav.reloadCounters.value[Destination.History] ?: 0L
        composeRule.onNodeWithTag(ResultTestTags.HISTORY_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        assertEquals(beforeHistoryReload + 1L, nav.reloadCounters.value[Destination.History])
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun reviewOpensOnce() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/review",
            200,
            ResultTestFixtures.readIndexedRaw("getReview", 200, "full-solution"),
        )
        var clickClock = 1_000L
        val deps = createDeps().copy(
            clickGuardFactory = { ResultClickGuard(debounceMillis = 500L, clockMillis = { clickClock }) },
        )
        var navigator: AppNavigator? = null

        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }
        val nav = checkNotNull(navigator)
        composeRule.runOnIdle { nav.openResult(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.CONTENT_LIST))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.REVIEW_BUTTON))

        composeRule.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).performClick()
        clickClock += 50L
        composeRule.runOnIdle {
            val entries = nav.navController.currentBackStack.value
            val reviewCount = entries.count { it.destination.route?.contains("review/") == true }
            assertEquals(1, reviewCount)
        }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(ReviewTestTags.SCREEN))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ReviewTestTags.screenFor(attemptId)).assertIsDisplayed()

        clickClock += 1_000L
        composeRule.onNodeWithTag(ReviewTestTags.BACK_BUTTON).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.screenFor(attemptId)).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun backFromReview() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val initialResult = ResultTestFixtures.loadResult("scored")
        val updatedResult = initialResult.copy(displayScore = java.math.BigDecimal("4.5"))

        server.respondSequence(
            "GET",
            "/api/v1/me/attempts/$attemptId/result",
            { ContractFakeServer.jsonResponse(200, ResultTestFixtures.encodeResult(initialResult)) },
            { ContractFakeServer.jsonResponse(200, ResultTestFixtures.encodeResult(updatedResult)) },
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/review",
            200,
            ResultTestFixtures.readIndexedRaw("getReview", 200, "full-solution"),
        )
        val deps = createDeps()
        var navigator: AppNavigator? = null

        composeRule.setContent {
            val navController = rememberNavController()
            val appNav = AppNavigator(navController)
            navigator = appNav
            CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = appNav,
                )
            }
        }
        val nav = checkNotNull(navigator)
        composeRule.runOnIdle { nav.openResult(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("1/5")
        assertEquals(1, server.requestCount("GET", "/api/v1/me/attempts/$attemptId/result"))

        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.REVIEW_BUTTON))
        composeRule.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(ReviewTestTags.HEADER_SUBTITLE))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, server.requestCount("GET", "/api/v1/me/attempts/$attemptId/result"))

        composeRule.onNodeWithTag(ReviewTestTags.BACK_BUTTON).performClick()
        composeRule.waitUntil(5_000L) {
            server.requestCount("GET", "/api/v1/me/attempts/$attemptId/result") >= 2
        }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ResultTestTags.CONTENT_LIST))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE) and
                    androidx.compose.ui.test.hasText("4,5/5", substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("4,5/5")
    }

    private fun waitUntilWithManualClock(
        timeoutMillis: Long = 5_000L,
        message: () -> String = { "Condition not met within ${timeoutMillis}ms" },
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + timeoutMillis * 1_000_000L
        while (!condition()) {
            if (System.nanoTime() >= deadline) {
                throw AssertionError(message())
            }
            ShadowLooper.idleMainLooper()
            composeRule.mainClock.advanceTimeByFrame()
            Thread.sleep(20L)
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun returningFromReviewKeepsGradingPollerAndAttemptSseActive() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val pendingReview = ResultTestFixtures.loadResult("pending-review").copy(
            reviewAvailable = true,
            regrading = false,
            essayAiPending = false,
        )
        val scored = ResultTestFixtures.loadResult("scored").copy(
            displayScore = java.math.BigDecimal("4.5"),
        )
        val returnScored = AtomicBoolean(false)
        val resultCalls = AtomicInteger(0)

        server.respondDynamic("GET", "/api/v1/me/attempts/$attemptId/result") {
            resultCalls.incrementAndGet()
            val body = if (returnScored.get()) scored else pendingReview
            ContractFakeServer.jsonResponse(200, ResultTestFixtures.encodeResult(body))
        }
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/review",
            200,
            ResultTestFixtures.readIndexedRaw("getReview", 200, "full-solution"),
        )

        val fakeHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        val pollerRef = AtomicReference<GradingPoller?>(null)
        val deps = createDeps().copy(
            pollerFactory = {
                GradingPoller(
                    clockMillis = { composeRule.mainClock.currentTime },
                    realtimeHub = fakeHub,
                ).also(pollerRef::set)
            },
        )
        var navigator: AppNavigator? = null

        try {
            composeRule.setContent {
                val navController = rememberNavController()
                val appNav = AppNavigator(navController)
                navigator = appNav
                CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                    Thi360App(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        navController = navController,
                        navigator = appNav,
                    )
                }
            }
            val nav = checkNotNull(navigator)
            composeRule.runOnIdle { nav.openResult(attemptId) }
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(ResultTestTags.CONTENT_LIST))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    pollerRef.get()?.phase?.value is PollPhase.Polling &&
                    fakeHub.subscriberCount >= 1
            }

            composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
                .performScrollToNode(hasTestTag(ResultTestTags.REVIEW_BUTTON))
            composeRule.onNodeWithTag(ResultTestTags.REVIEW_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(ReviewTestTags.HEADER_SUBTITLE))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    fakeHub.subscriberCount == 0
            }

            val callsBeforeBack = resultCalls.get()
            composeRule.onNodeWithTag(ReviewTestTags.BACK_BUTTON).performClick()
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(ResultTestTags.screenFor(attemptId)))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    resultCalls.get() > callsBeforeBack &&
                    pollerRef.get()?.phase?.value != PollPhase.Idle
            }

            assertTrue(
                "Returning from Review must keep GradingPoller in Polling, was ${pollerRef.get()?.phase?.value}",
                pollerRef.get()?.phase?.value is PollPhase.Polling,
            )
            assertTrue(
                "Returning from Review must keep ATTEMPT SSE subscribed",
                fakeHub.subscriberCount >= 1,
            )

            val callsBeforeSignal = resultCalls.get()
            returnScored.set(true)
            fakeHub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)

            composeRule.waitUntil(5_000L) {
                ShadowLooper.idleMainLooper()
                resultCalls.get() > callsBeforeSignal &&
                    pollerRef.get()?.phase?.value is PollPhase.Idle
            }
            composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
                .performScrollToNode(hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE))
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(
                    hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE) and
                        hasText("4,5/5", substring = true),
                ).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("4,5/5")
        } finally {
            pollerRef.get()?.stop()
            fakeHub.close()
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun rapidTabSwitchBackDuringExitAnimationKeepsGradingPollerAndAttemptSseActive() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val grading = ResultTestFixtures.loadResult("grading")
        val scored = ResultTestFixtures.loadResult("scored").copy(
            displayScore = java.math.BigDecimal("4.5"),
        )
        val returnScored = AtomicBoolean(false)
        val resultCalls = AtomicInteger(0)

        server.respondDynamic("GET", "/api/v1/me/attempts/$attemptId/result") {
            resultCalls.incrementAndGet()
            val body = if (returnScored.get()) scored else grading
            ContractFakeServer.jsonResponse(200, ResultTestFixtures.encodeResult(body))
        }

        val fakeHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        val pollerRef = AtomicReference<GradingPoller?>(null)
        val deps = createDeps().copy(
            pollerFactory = {
                GradingPoller(
                    clockMillis = { composeRule.mainClock.currentTime },
                    realtimeHub = fakeHub,
                ).also(pollerRef::set)
            },
        )
        var navigator: AppNavigator? = null

        composeRule.mainClock.autoAdvance = false
        try {
            composeRule.setContent {
                val navController = rememberNavController()
                val appNav = AppNavigator(navController)
                navigator = appNav
                CompositionLocalProvider(LocalResultDependenciesOverride provides deps) {
                    Thi360App(
                        preferences = AppPreferences(locale = AppLocale.VI),
                        navController = navController,
                        navigator = appNav,
                    )
                }
            }
            composeRule.mainClock.advanceTimeBy(100L)
            val nav = checkNotNull(navigator)
            composeRule.runOnIdle { nav.openResult(attemptId) }
            waitUntilWithManualClock {
                composeRule.onAllNodes(hasTestTag(ResultTestTags.screenFor(attemptId)))
                    .fetchSemanticsNodes().isNotEmpty() &&
                    pollerRef.get()?.phase?.value is PollPhase.Polling &&
                    fakeHub.subscriberCount >= 1
            }

            val callsBeforeSwitch = resultCalls.get()
            composeRule.runOnUiThread { nav.switchTab(Destination.Account, reload = false) }
            composeRule.mainClock.advanceTimeBy(50L)
            composeRule.runOnUiThread { nav.switchTab(Destination.MyExams, reload = false) }
            composeRule.mainClock.advanceTimeBy(300L)

            assertTrue(
                "Rapid tab switch back must resume GradingPoller from Paused, was ${pollerRef.get()?.phase?.value}",
                pollerRef.get()?.phase?.value is PollPhase.Polling,
            )
            waitUntilWithManualClock(
                timeoutMillis = 5_000L,
                message = {
                    "calls=${resultCalls.get()} beforeSwitch=$callsBeforeSwitch phase=${pollerRef.get()?.phase?.value} subs=${fakeHub.subscriberCount}"
                },
            ) {
                resultCalls.get() > callsBeforeSwitch &&
                    fakeHub.subscriberCount >= 1
            }

            val callsBeforeSignal = resultCalls.get()
            returnScored.set(true)
            fakeHub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)

            waitUntilWithManualClock {
                resultCalls.get() > callsBeforeSignal &&
                    composeRule.onAllNodes(
                        hasTestTag(ResultTestTags.TOTAL_SCORE_VALUE) and
                            hasText("4,5/5", substring = true),
                    ).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("4,5/5")
            assertTrue(pollerRef.get()?.phase?.value is PollPhase.Idle)
        } finally {
            pollerRef.get()?.stop()
            fakeHub.close()
            composeRule.mainClock.autoAdvance = true
        }
    }
}
