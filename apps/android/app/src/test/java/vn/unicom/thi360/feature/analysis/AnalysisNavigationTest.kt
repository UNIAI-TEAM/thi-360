package vn.unicom.thi360.feature.analysis

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import vn.unicom.thi360.Thi360Application
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisApi
import vn.unicom.thi360.core.network.generated.api.PracticeAnalysisCommentaryApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.feature.myexams.NavigationClickGuard
import vn.unicom.thi360.feature.result.ResultRepository
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.result.review.ReviewTestTags
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.shell.Destination
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.shell.Thi360App
import vn.unicom.thi360.shell.routes.AnalysisRouteDependencies
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.shell.routes.LocalAnalysisDependenciesOverride
import vn.unicom.thi360.shell.routes.LocalResultDependenciesOverride
import vn.unicom.thi360.shell.routes.ResultRouteDependencies
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class AnalysisNavigationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Thi360Application
    private lateinit var server: ContractFakeServer
    private lateinit var connectivity: MutableConnectivityMonitor

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        server = ContractFakeServer().start()
        ResultTestFixtures.installCatalogRoutes(server)
        connectivity = MutableConnectivityMonitor(initialOnline = true)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun createAnalysisDeps(
        onStorefront: ((String) -> Unit)? = null,
    ): AnalysisRouteDependencies {
        val client = ApiClient(baseUrl = server.url("/"))
        val repo = AnalysisRepository(
            gateway = OpenApiAnalysisGateway(
                analysisApi = client.createService(PracticeAnalysisApi::class.java),
                commentaryApi = client.createService(PracticeAnalysisCommentaryApi::class.java),
                outputsApi = client.createService(MyAIOutputsApi::class.java),
            ),
        )
        return AnalysisRouteDependencies(
            repository = repo,
            connectivityMonitor = connectivity,
            formulaEngineFactory = { SourceBoxFormulaEngine() },
            onOpenStorefrontUrl = onStorefront,
            clickGuardFactory = { NavigationClickGuard(minIntervalMillis = 0L) },
        )
    }

    private fun createResultDeps(): ResultRouteDependencies {
        val stack = ResultTestFixtures.createSignedInStack(server = server)
        return ResultRouteDependencies(
            repository = ResultRepository.fromSessionStack(stack),
            connectivityMonitor = connectivity,
            assetSourceFactory = { _, _ -> null },
            formulaEngineFactory = { SourceBoxFormulaEngine() },
        )
    }

    @Test
    fun resultLinkOpensAnalysisWithMatchingKindAndSubject() {
        val attemptId = ResultTestFixtures.ATTEMPT_UUID_1
        val toanId = "00000000-0000-7000-8200-000000000201"
        val subjectResult = ResultTestFixtures.loadResult("scored").copy(
            examKindCode = "HSA",
            scope = "SUBJECT",
            subjectCode = "TOAN",
        )
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$attemptId/result",
            200,
            ResultTestFixtures.encodeResult(subjectResult),
        )
        server.respondDynamic("GET", "/api/v1/me/practice-analysis") { req ->
            val fixture = if (req.requestUrl?.queryParameter("subjectItemId") == toanId) {
                "practice-analysis-200-subject.json"
            } else {
                "practice-analysis-200-exam.json"
            }
            ContractFakeServer.jsonResponse(200, ContractFixtureLoader.readApiFixture(fixture))
        }
        val commentaryOutputId = "f7b3712e-02d1-4799-bde1-2ec51858490f"
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-ready.json",
        )
        server.respondEmpty("POST", "/api/v1/me/ai-outputs/$commentaryOutputId/view", 204)

        val resultDeps = createResultDeps()
        val analysisDeps = createAnalysisDeps()
        lateinit var navigator: AppNavigator

        composeRule.setContent {
            val navController = rememberNavController()
            navigator = AppNavigator(navController)
            CompositionLocalProvider(
                LocalResultDependenciesOverride provides resultDeps,
                LocalAnalysisDependenciesOverride provides analysisDeps,
            ) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = navigator,
                )
            }
        }

        composeRule.runOnIdle { navigator.openResult(attemptId) }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AnalysisTestTags.RESULT_ANALYSIS_LINK))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(AnalysisTestTags.RESULT_ANALYSIS_LINK).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AnalysisTestTags.SUMMARY_TEXT))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Analysis)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.Analysis)).assertIsDisplayed()
        composeRule.onNodeWithText("Tổng hợp từ 4 lượt có môn Toán học", substring = true).assertExists()
        composeRule.waitUntil(5_000L) {
            ShadowLooper.idleMainLooper()
            server.requestCount("POST", "/api/v1/me/ai-outputs/$commentaryOutputId/view") == 1
        }
        assertEquals(1, server.requestCount("POST", "/api/v1/me/ai-outputs/$commentaryOutputId/view"))
    }

    @Test
    fun suggestionOpensPrepareAndBasisItemOpensReviewAtExactItem() {
        val entitlementId = "01a25ca3-ef42-7b6b-b997-c1bd86ec17d1"
        val reviewRaw = ResultTestFixtures.readIndexedRaw("getReview", 200, "full-solution")
        val reviewObj = org.json.JSONObject(reviewRaw)
        val firstReviewItem = reviewObj.getJSONArray("items").getJSONObject(1)
        val targetItemId = firstReviewItem.getString("itemId")
        val targetAttemptId = ResultTestFixtures.ATTEMPT_UUID_1

        // Patch first basis item of Cấp số cộng to point to our fake review attempt & item.
        val examFixtureRaw = ContractFixtureLoader.readApiFixture("practice-analysis-200-exam.json")
        val patchedExam = org.json.JSONObject(examFixtureRaw).apply {
            val focusArr = getJSONArray("focusItems")
            val csc = focusArr.getJSONObject(1)
            val basis0 = csc.getJSONArray("basisItems").getJSONObject(0)
            basis0.put("attemptId", targetAttemptId)
            basis0.put("itemId", targetItemId)
        }.toString()

        server.respondJson("GET", "/api/v1/me/practice-analysis", 200, patchedExam)
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-ready.json",
        )
        server.respondJson("GET", "/api/v1/me/attempts/$targetAttemptId/review", 200, reviewRaw)
        server.respondJson(
            "GET",
            "/api/v1/me/attempts/$targetAttemptId/result",
            200,
            ResultTestFixtures.readIndexedRaw("getResult", 200, "scored"),
        )

        val openedStorefrontUrls = mutableListOf<String>()
        val resultDeps = createResultDeps()
        val analysisDeps = createAnalysisDeps(onStorefront = { openedStorefrontUrls.add(it) })
        lateinit var navigator: AppNavigator

        composeRule.setContent {
            val navController = rememberNavController()
            navigator = AppNavigator(navController)
            CompositionLocalProvider(
                LocalResultDependenciesOverride provides resultDeps,
                LocalAnalysisDependenciesOverride provides analysisDeps,
            ) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = navigator,
                )
            }
        }

        composeRule.runOnIdle { navigator.openAnalysis() }
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AnalysisTestTags.SUMMARY_TEXT))
                .fetchSemanticsNodes().isNotEmpty()
        }

        // 1. Storefront fallback link opens /?kind=HSA.
        val vanKey = "SUBJECT:00000000-0000-7000-8200-000000000202:"
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.suggestionStorefrontLink(vanKey)))
        composeRule.onNodeWithTag(AnalysisTestTags.suggestionStorefrontLink(vanKey)).performClick()
        assertEquals(1, openedStorefrontUrls.size)
        assertTrue(openedStorefrontUrls[0].endsWith("/?kind=HSA"))

        // 2. Suggested exam opens Prepare route with exact entitlementId without starting an attempt.
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.suggestionExamButton(entitlementId)))
        composeRule.onNodeWithTag(AnalysisTestTags.suggestionExamButton(entitlementId)).performClick()
        composeRule.waitForIdle()
        assertEquals(
            entitlementId,
            navigator.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ENTITLEMENT_ID),
        )
        assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/start"))

        // 3. Navigate back to Analysis, open related questions, tap basis item -> Review opens with itemId.
        composeRule.runOnIdle { navigator.back() }
        composeRule.waitForIdle()
        val cscKey = "TOPIC:00000000-0000-7000-8200-000000000201:00000000-0000-7000-8300-000000000102"
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.focusRelatedButton(cscKey)))
        composeRule.onNodeWithTag(AnalysisTestTags.focusRelatedButton(cscKey)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.focusBasisItem(targetItemId)))
        composeRule.onNodeWithTag(AnalysisTestTags.focusBasisItem(targetItemId)).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(ReviewTestTags.SCREEN))
                .fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(
            targetAttemptId,
            navigator.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ATTEMPT_ID),
        )
        assertEquals(
            targetItemId,
            navigator.navController.currentBackStackEntry?.arguments?.getString(AppRoute.ARG_ITEM_ID),
        )
    }

    @Test
    fun bottomNavSwitchesBetweenHistoryAndAnalysisWithoutNestedTabs() {
        server.respondApiFixture("GET", "/api/v1/me/practice-analysis", 200, "practice-analysis-200-exam.json")
        server.respondApiFixture(
            "GET",
            "/api/v1/me/practice-analysis/commentary",
            200,
            "practice-commentary-200-ready.json",
        )
        val analysisDeps = createAnalysisDeps()
        lateinit var navigator: AppNavigator

        composeRule.setContent {
            val navController = rememberNavController()
            navigator = AppNavigator(navController)
            CompositionLocalProvider(LocalAnalysisDependenciesOverride provides analysisDeps) {
                Thi360App(
                    preferences = AppPreferences(locale = AppLocale.VI),
                    navController = navController,
                    navigator = navigator,
                )
            }
        }

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.History)).assertIsDisplayed()
        composeRule.onNodeWithText("Phân tích luyện thi").assertDoesNotExist()
        assertEquals(0, server.requestCount("GET", "/api/v1/me/practice-analysis"))

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Analysis)).performClick()
        composeRule.waitUntil(5_000L) {
            composeRule.onAllNodes(hasTestTag(AnalysisTestTags.SCREEN))
                .fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.Analysis)).assertIsSelected()
        composeRule.onNodeWithTag(ShellTestTags.screenTitle(Destination.Analysis)).assertIsDisplayed()
        composeRule.onNodeWithTag(AnalysisTestTags.SCREEN).assertIsDisplayed()
        assertEquals(Destination.Analysis, navigator.currentTab())

        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ShellTestTags.navItem(Destination.History)).assertIsSelected()
        assertNotNull(navigator.navController.currentDestination?.route?.contains("history"))
    }
}
