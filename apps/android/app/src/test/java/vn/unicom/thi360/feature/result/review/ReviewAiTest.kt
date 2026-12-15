package vn.unicom.thi360.feature.result.review

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.realtime.RealtimeTopic
import vn.unicom.thi360.core.realtime.UnhealthyReason
import vn.unicom.thi360.core.network.generated.api.AttemptAIExplanationsApi
import vn.unicom.thi360.core.network.generated.api.EvidenceControllerApi
import vn.unicom.thi360.core.network.generated.api.MyAIOutputsApi
import vn.unicom.thi360.core.network.generated.api.MySupportControllerApi
import vn.unicom.thi360.core.network.generated.infrastructure.ApiClient
import vn.unicom.thi360.core.network.generated.model.AiBlockStateCreatable
import vn.unicom.thi360.core.network.generated.model.AiBlockStateDto
import vn.unicom.thi360.core.network.generated.model.AiBlockStateFailed
import vn.unicom.thi360.core.network.generated.model.AttemptExplanationsResponse
import vn.unicom.thi360.core.network.generated.model.AttemptReviewExpectedAnswer
import vn.unicom.thi360.core.network.generated.model.AttemptReviewItem
import vn.unicom.thi360.core.network.generated.model.AttemptReviewOption
import vn.unicom.thi360.core.network.generated.model.AttemptReviewPart
import vn.unicom.thi360.core.network.generated.model.AttemptReviewQuestionBody
import vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse
import vn.unicom.thi360.core.network.generated.model.ItemExplanationResponse
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiFailureReason
import vn.unicom.thi360.feature.ai.AiGateway
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.feature.ai.AiTestTags
import vn.unicom.thi360.feature.ai.LocalAiRepositoryOverride
import vn.unicom.thi360.feature.ai.OpenApiAiGateway
import vn.unicom.thi360.feature.result.ResultRepository
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine
import vn.unicom.thi360.feature.support.SupportEditor
import vn.unicom.thi360.feature.support.SupportRepository
import vn.unicom.thi360.shell.routes.AppNavigator
import vn.unicom.thi360.shell.routes.AppRoute
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h1600dp")
class ReviewAiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun aiRepositoryFor(server: ContractFakeServer): AiRepository {
        val client = ApiClient(baseUrl = server.url("/"))
        return AiRepository(
            gateway = OpenApiAiGateway(
                explanationsApi = client.createService(AttemptAIExplanationsApi::class.java),
                outputsApi = client.createService(MyAIOutputsApi::class.java),
            ),
        )
    }

    private fun sampleSingleChoiceItem(
        partId: UUID,
        itemId: UUID,
        displayNo: Int,
        parentId: UUID? = null,
        solution: String? = "<p>Lời giải mẫu câu $displayNo</p>",
    ): AttemptReviewItem = AttemptReviewItem(
        itemId = itemId,
        partId = partId,
        partCode = "P1",
        parentItemId = parentId,
        displayNo = displayNo,
        ord = displayNo,
        questionType = AttemptReviewItem.QuestionType.SINGLE_CHOICE,
        content = "<p>Đề câu $displayNo</p>",
        body = AttemptReviewQuestionBody(
            options = listOf(
                AttemptReviewOption(id = "A", content = "<p>Đáp án A</p>"),
                AttemptReviewOption(id = "B", content = "<p>Đáp án B</p>"),
            ),
        ),
        optionOrder = listOf("A", "B"),
        studentAnswer = SingleChoiceAnswer(optionId = "B"),
        expectedAnswer = AttemptReviewExpectedAnswer(expectedOptionIds = listOf("A")),
        outcome = AttemptReviewItem.Outcome.WRONG,
        earnedPoints = BigDecimal.ZERO,
        pointsMax = BigDecimal.ONE,
        solution = solution,
    )

    @Test
    fun ac1ReadyExplanationOpensWithoutPostCreateAndRecordsViewOnce() {
        val server = ContractFakeServer().start()
        try {
            val attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
            val readyItemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
            val outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"
            val partId = UUID.randomUUID()

            val reviewResponse = AttemptReviewResponse(
                attemptId = UUID.fromString(attemptId),
                state = AttemptReviewResponse.State.SCORED,
                parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", partName = "Phần 1", ord = 0, state = "CLOSED")),
                items = listOf(sampleSingleChoiceItem(partId, UUID.fromString(readyItemId), displayNo = 1)),
            )

            server.respondJson("GET", "/api/v1/me/attempts/$attemptId/review", 200, ResultTestFixtures.encodeReview(reviewResponse))
            server.respondJson("GET", "/api/v1/me/attempts/$attemptId/result", 200, ResultTestFixtures.encodeResult(ResultTestFixtures.loadResult("scored")))
            server.respondApiFixture("GET", "/api/v1/me/attempts/$attemptId/ai-explanations", 200, "ai-explanations-200-ready.json")
            server.respondEmpty("POST", "/api/v1/me/ai-outputs/$outputId/view", 204)

            val stack = ResultTestFixtures.createSignedInStack(server)
            val resultRepo = ResultRepository.fromSessionStack(stack)
            val aiRepo = aiRepositoryFor(server)

            var vmRef: ReviewViewModel? = null
            var reportedOutputId: String? = null
            composeRule.setContent {
                val scope = rememberCoroutineScope()
                val vm = remember {
                    ReviewViewModel(
                        attemptId = attemptId,
                        repository = resultRepo,
                        connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
                        scope = scope,
                        aiRepository = aiRepo,
                    ).also { vmRef = it }
                }
                val uiState by vm.state.collectAsState()
                LaunchedEffect(vm) {
                    vm.onAppear()
                }
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    ReviewScreen(
                        uiState = uiState,
                        onBack = {},
                        onRetry = vm::retry,
                        onSelectPart = vm::selectPart,
                        onSelectGroup = vm::selectGroup,
                        onPreviousGroup = vm::previousGroup,
                        onNextGroup = vm::nextGroup,
                        onGoToMyExams = {},
                        onGoToHistory = {},
                        formulaEngine = SourceBoxFormulaEngine(),
                        onToggleAiExplanation = vm::toggleAiExplanation,
                        onCollapseAiExplanation = vm::collapseAiExplanation,
                        onRequestAiExplanation = vm::requestAiExplanation,
                        onOpenAiOutput = vm::recordAiOutputView,
                        onReportAiOutput = { reportedOutputId = it },
                    )
                }
            }

            composeRule.waitUntil(5_000) {
                val st = vmRef?.state?.value
                st?.loadState is LoadState.Loaded &&
                    st.aiExplanations[readyItemId] is AiBlockState.Ready &&
                    composeRule.onAllNodes(hasTestTag(ReviewTestTags.aiToggleButton(readyItemId)))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(readyItemId)).assertIsDisplayed()
            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(readyItemId)).performClick()
            composeRule.waitUntil(5_000) {
                server.requestCount("POST", "/api/v1/me/ai-outputs/$outputId/view") == 1 &&
                    composeRule.onAllNodes(hasText("Giải thích của AI")).fetchSemanticsNodes().isNotEmpty() &&
                    composeRule.onAllNodes(hasTestTag(AiTestTags.REPORT_LINK)).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithText("Giải thích của AI").assertIsDisplayed()
            composeRule.onNodeWithText("Vì sao đáp án đúng").assertIsDisplayed()
            composeRule.onNodeWithText("Phương án bạn chọn sai ở đâu").assertIsDisplayed()
            assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/$attemptId/ai-explanations/$readyItemId"))

            composeRule.onNodeWithTag(AiTestTags.REPORT_LINK).performClick()
            assertEquals(outputId, reportedOutputId)

            composeRule.onNodeWithTag(ReviewTestTags.aiCollapseButton(readyItemId)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(readyItemId)).performClick()
            composeRule.waitForIdle()
            assertEquals(1, server.requestCount("POST", "/api/v1/me/ai-outputs/$outputId/view"))
            assertEquals(0, server.requestCount("POST", "/api/v1/me/attempts/$attemptId/ai-explanations/$readyItemId"))

            vmRef?.close()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ac2NoBenefitHidesButtonAndPost403ShowsNoBenefitWithoutRetry() {
        val server = ContractFakeServer().start()
        try {
            val attemptId = "01a25c92-1ebf-76e5-be30-29ec777b93c0"
            val itemId = "01a25c92-1ee5-7c95-849c-f128ad21ccdd"
            val partId = UUID.randomUUID()

            val reviewResponse = AttemptReviewResponse(
                attemptId = UUID.fromString(attemptId),
                state = AttemptReviewResponse.State.SCORED,
                parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", partName = "Phần 1", ord = 0, state = "CLOSED")),
                items = listOf(sampleSingleChoiceItem(partId, UUID.fromString(itemId), displayNo = 1)),
            )
            val postPath = "/api/v1/me/attempts/$attemptId/ai-explanations/$itemId"

            server.respondJson("GET", "/api/v1/me/attempts/$attemptId/review", 200, ResultTestFixtures.encodeReview(reviewResponse))
            server.respondJson("GET", "/api/v1/me/attempts/$attemptId/result", 200, ResultTestFixtures.encodeResult(ResultTestFixtures.loadResult("scored")))
            server.respondApiFixture("GET", "/api/v1/me/attempts/$attemptId/ai-explanations", 200, "ai-explanations-200-no-benefit.json")
            server.respondApiFixture("POST", postPath, 403, "ai-explanation-post-403-no-benefit.json")

            val stack = ResultTestFixtures.createSignedInStack(server)
            val resultRepo = ResultRepository.fromSessionStack(stack)
            val aiRepo = aiRepositoryFor(server)

            var vmRef: ReviewViewModel? = null
            composeRule.setContent {
                val scope = rememberCoroutineScope()
                val vm = remember {
                    ReviewViewModel(
                        attemptId = attemptId,
                        repository = resultRepo,
                        connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
                        scope = scope,
                        aiRepository = aiRepo,
                    ).also { vmRef = it }
                }
                val uiState by vm.state.collectAsState()
                LaunchedEffect(vm) {
                    vm.onAppear()
                }
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    ReviewScreen(
                        uiState = uiState,
                        onBack = {},
                        onRetry = vm::retry,
                        onSelectPart = vm::selectPart,
                        onSelectGroup = vm::selectGroup,
                        onPreviousGroup = vm::previousGroup,
                        onNextGroup = vm::nextGroup,
                        onGoToMyExams = {},
                        onGoToHistory = {},
                        formulaEngine = SourceBoxFormulaEngine(),
                        onToggleAiExplanation = vm::toggleAiExplanation,
                        onCollapseAiExplanation = vm::collapseAiExplanation,
                        onRequestAiExplanation = vm::requestAiExplanation,
                        onOpenAiOutput = vm::recordAiOutputView,
                    )
                }
            }

            composeRule.waitUntil(5_000) {
                val st = vmRef?.state?.value
                st?.loadState is LoadState.Loaded &&
                    st.aiExplanations[itemId] is AiBlockState.NoBenefit
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(itemId)).assertDoesNotExist()
            composeRule.onNodeWithTag(ReviewTestTags.HEADER_SUBTITLE).assertTextContains("1/5", substring = true)

            composeRule.runOnIdle { vmRef?.requestAiExplanation(itemId) }
            composeRule.waitUntil(5_000) {
                val st = vmRef?.state?.value?.aiExplanations?.get(itemId)
                st is AiBlockState.NoBenefit &&
                    st.showNotice &&
                    composeRule.onAllNodes(hasText("Chưa có quyền dùng AI")).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            val vm = requireNotNull(vmRef)
            val state = vm.state.value.aiExplanations[itemId] as AiBlockState.NoBenefit
            assertEquals(AiRepository.AI_BENEFIT_NOT_INCLUDED, state.errorCode)
            assertEquals(1, server.requestCount("POST", postPath))
            composeRule.onNodeWithText("Chưa có quyền dùng AI").assertIsDisplayed()
            composeRule.onNodeWithTag(AiTestTags.RETRY_BUTTON).assertDoesNotExist()
            composeRule.onNodeWithTag(ReviewTestTags.HEADER_SUBTITLE).assertTextContains("1/5", substring = true)

            vm.close()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ac4QuestionSetParentEssayAndCase4ChildHideButtonWhileEligibleChildrenShowButton() {
        val partId = UUID.randomUUID()
        val setId = UUID.randomUUID()
        val childEligibleId = UUID.randomUUID()
        val childCase4Id = UUID.randomUUID()
        val essayId = UUID.randomUUID()

        val response = AttemptReviewResponse(
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
            state = AttemptReviewResponse.State.PENDING_REVIEW,
            parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", partName = "Phần 1", ord = 0, state = "CLOSED")),
            items = listOf(
                AttemptReviewItem(
                    itemId = setId,
                    partId = partId,
                    partCode = "P1",
                    displayNo = 1,
                    ord = 1,
                    questionType = AttemptReviewItem.QuestionType.QUESTION_SET,
                    content = "<p>Đọc đoạn văn sau</p>",
                    body = AttemptReviewQuestionBody(
                        passage = "<p>Ngữ liệu chung của nhóm câu</p>",
                    ),
                    outcome = AttemptReviewItem.Outcome.PARTIAL,
                    earnedPoints = BigDecimal.ONE,
                    pointsMax = BigDecimal.valueOf(2),
                ),
                sampleSingleChoiceItem(partId, childEligibleId, displayNo = 1, parentId = setId),
                sampleSingleChoiceItem(partId, childCase4Id, displayNo = 2, parentId = setId),
                AttemptReviewItem(
                    itemId = essayId,
                    partId = partId,
                    partCode = "P1",
                    displayNo = 3,
                    ord = 3,
                    questionType = AttemptReviewItem.QuestionType.ESSAY,
                    content = "<p>Viết đoạn văn ngắn</p>",
                    body = AttemptReviewQuestionBody(),
                    outcome = AttemptReviewItem.Outcome.CORRECT,
                    earnedPoints = BigDecimal.valueOf(2),
                    pointsMax = BigDecimal.valueOf(2),
                ),
            ),
        )

        val model = ReviewMapper.map(response)
        val aiStates = mapOf(
            setId.toString() to AiBlockState.Creatable,
            childEligibleId.toString() to AiBlockState.Creatable,
            childCase4Id.toString() to AiBlockState.MediaUnsupported,
            essayId.toString() to AiBlockState.Creatable,
        )

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ReviewScreen(
                    uiState = ReviewUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(model),
                        headerResult = ResultTestFixtures.loadResult("regrading"),
                        aiExplanations = aiStates,
                    ),
                    onBack = {},
                    onRetry = {},
                    onSelectPart = {},
                    onSelectGroup = {},
                    onPreviousGroup = { null },
                    onNextGroup = { null },
                    onGoToMyExams = {},
                    onGoToHistory = {},
                    formulaEngine = SourceBoxFormulaEngine(),
                    onToggleAiExplanation = {},
                    onCollapseAiExplanation = {},
                    onRequestAiExplanation = {},
                    onOpenAiOutput = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(setId.toString())).assertDoesNotExist()
        composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(childEligibleId.toString())).assertIsDisplayed()
        composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(childCase4Id.toString())).assertDoesNotExist()
        composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(essayId.toString())).assertDoesNotExist()
        composeRule.onNodeWithTag(ReviewTestTags.HEADER_SUBTITLE).assertTextContains("45,5/47,75", substring = true)
    }

    @Test
    fun r7SupportEditorAcceptsAiCategoryAndSourceEvenBeforeSourcesListIncludesIt() {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val outputId = UUID.fromString("f4dba1ba-850f-48e6-9a04-0565dd1e6c6f")
            server.respondJson("GET", "/api/v1/me/support/sources", 200, "[]")

            val client = ApiClient(baseUrl = server.url("/"))
            val repo = SupportRepository(
                api = client.createService(MySupportControllerApi::class.java),
                evidence = client.createService(EvidenceControllerApi::class.java),
                store = AccountScopedStore(tempFolder.root, "A"),
                current = { true },
            )
            val route = AppRoute.SupportForm(category = "AI", source = outputId)

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    SupportEditor(
                        repo = repo,
                        route = route,
                        ticket = null,
                        navigator = AppNavigator(rememberNavController()),
                    )
                }
            }
            composeRule.waitUntil(5_000) {
                server.requests("GET").any { it.path.orEmpty().startsWith("/api/v1/me/support/sources") } &&
                    composeRule.onAllNodesWithText("Phản hồi AI").fetchSemanticsNodes().size == 2
            }
            composeRule.waitForIdle()

            composeRule.onAllNodesWithText("Phản hồi AI").assertCountEquals(2)
            composeRule.onAllNodesWithText("f4dba1ba", substring = true).assertCountEquals(0)
            assertTrue(
                server.requests("GET").any { it.path.orEmpty().contains("kind=AI") },
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun sessionBindingCreatableSendsSinglePostPollsToReadyAndRecordsViewOnce() {
        val server = ContractFakeServer(installDefaultMeHandler = false).start()
        try {
            val attemptId = "01a25c92-1831-732c-aade-b613509c1d8a"
            val itemId = "01a25c92-1882-774f-b2de-c031ce8a7bfb"
            val outputId = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f"
            val partId = UUID.randomUUID()
            val getCount = AtomicInteger(0)

            val reviewResponse = AttemptReviewResponse(
                attemptId = UUID.fromString(attemptId),
                state = AttemptReviewResponse.State.SCORED,
                parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", partName = "Phần 1", ord = 0, state = "CLOSED")),
                items = listOf(sampleSingleChoiceItem(partId, UUID.fromString(itemId), displayNo = 1)),
            )
            val model = ReviewMapper.map(reviewResponse)
            val getPath = "/api/v1/me/attempts/$attemptId/ai-explanations"
            val postPath = "/api/v1/me/attempts/$attemptId/ai-explanations/$itemId"
            val viewPath = "/api/v1/me/ai-outputs/$outputId/view"

            server.respond("GET", getPath) {
                val fixture = if (getCount.incrementAndGet() == 1) {
                    "ai-explanations-200-creatable.json"
                } else {
                    "ai-explanations-200-ready.json"
                }
                okhttp3.mockwebserver.MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody(vn.unicom.thi360.core.network.ContractFixtureLoader.readApiFixture(fixture))
            }
            server.respondApiFixture("POST", postPath, 200, "ai-explanation-post-200.json")
            server.respondEmpty("POST", viewPath, 204)

            val aiRepo = aiRepositoryFor(server)

            composeRule.setContent {
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                    CompositionLocalProvider(LocalAiRepositoryOverride provides aiRepo) {
                        ReviewScreen(
                            uiState = ReviewUiState(
                                attemptId = attemptId,
                                loadState = LoadState.Loaded(model),
                                headerResult = ResultTestFixtures.loadResult("scored"),
                            ),
                            onBack = {},
                            onRetry = {},
                            onSelectPart = {},
                            onSelectGroup = {},
                            onPreviousGroup = { null },
                            onNextGroup = { null },
                            onGoToMyExams = {},
                            onGoToHistory = {},
                            formulaEngine = SourceBoxFormulaEngine(),
                        )
                    }
                }
            }

            composeRule.waitUntil(5_000) {
                getCount.get() >= 1 &&
                    composeRule.onAllNodes(hasTestTag(ReviewTestTags.aiToggleButton(itemId)))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(itemId)).assertIsDisplayed()
            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(itemId)).performClick()
            composeRule.waitUntil(5_000) {
                server.requestCount("POST", postPath) == 1 &&
                    composeRule.onAllNodes(hasTestTag(ReviewTestTags.aiCollapseButton(itemId)))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            // Collapse and re-open while Generating must not issue a second POST.
            composeRule.onNodeWithTag(ReviewTestTags.aiCollapseButton(itemId)).performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(itemId)).performClick()
            composeRule.waitForIdle()
            assertEquals(1, server.requestCount("POST", postPath))

            // Polling transitions Generating -> Ready and records view once.
            composeRule.waitUntil(6_000) {
                server.requestCount("POST", viewPath) == 1 &&
                    composeRule.onAllNodes(hasText("Vì sao đáp án đúng"))
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Vì sao đáp án đúng").assertIsDisplayed()
            assertEquals(1, server.requestCount("POST", postPath))
            assertEquals(1, server.requestCount("POST", viewPath))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun staleGetStartedBeforePostDoesNotOverwritePostResult() = runTest {
        val attemptId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val getStarted = CompletableDeferred<Unit>()
        val releaseStaleGet = CompletableDeferred<Unit>()
        val postCompleted = CompletableDeferred<Unit>()

        val repo = AiRepository(
            gateway = object : AiGateway {
                override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> {
                    getStarted.complete(Unit)
                    releaseStaleGet.await()
                    return ApiResult.Success(
                        AttemptExplanationsResponse(
                            attemptId = attemptId,
                            locale = "vi",
                            items = listOf(
                                ItemExplanationResponse(
                                    itemId = itemId,
                                    state = AiBlockStateCreatable(),
                                ),
                            ),
                        ),
                    )
                }

                override suspend fun requestAttemptItemExplanation(
                    attemptId: UUID,
                    itemId: UUID,
                ): ApiResult<AiBlockStateDto> {
                    postCompleted.complete(Unit)
                    return ApiResult.Success(
                        AiBlockStateFailed(
                            failure = AiBlockStateFailed.Failure.TIMEOUT,
                        ),
                    )
                }

                override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
            },
        )

        val controller = ReviewAiController(
            attemptId = attemptId.toString(),
            aiRepository = repo,
            scope = this,
        )

        val loadJob = launch { controller.load() }
        getStarted.await()

        controller.request(itemId.toString())
        postCompleted.await()
        testScheduler.advanceUntilIdle()
        assertTrue(controller.state.value.explanations[itemId.toString()] is AiBlockState.Failed)

        releaseStaleGet.complete(Unit)
        loadJob.join()

        val finalState = controller.state.value.explanations[itemId.toString()]
        assertTrue("Stale GET must not overwrite POST Failed state, got $finalState", finalState is AiBlockState.Failed)
        controller.close()
    }

    @Test
    fun pausedHidesButtonAndFailedRetriesWithSinglePost() {
        val partId = UUID.randomUUID()
        val pausedId = UUID.randomUUID()
        val failedId = UUID.randomUUID()
        val retryCalls = AtomicInteger(0)

        val response = AttemptReviewResponse(
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
            state = AttemptReviewResponse.State.SCORED,
            parts = listOf(AttemptReviewPart(partId = partId, partCode = "P1", partName = "Phần 1", ord = 0, state = "CLOSED")),
            items = listOf(
                sampleSingleChoiceItem(partId, pausedId, displayNo = 1),
                sampleSingleChoiceItem(partId, failedId, displayNo = 2),
            ),
        )
        val model = ReviewMapper.map(response)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ReviewScreen(
                    uiState = ReviewUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(model),
                        headerResult = ResultTestFixtures.loadResult("scored"),
                        aiExplanations = mapOf(
                            pausedId.toString() to AiBlockState.Paused,
                            failedId.toString() to AiBlockState.Failed(failure = AiFailureReason.TIMEOUT),
                        ),
                        aiOpenItemIds = setOf(failedId.toString()),
                    ),
                    onBack = {},
                    onRetry = {},
                    onSelectPart = {},
                    onSelectGroup = {},
                    onPreviousGroup = { null },
                    onNextGroup = { null },
                    onGoToMyExams = {},
                    onGoToHistory = {},
                    formulaEngine = SourceBoxFormulaEngine(),
                    onToggleAiExplanation = {},
                    onCollapseAiExplanation = {},
                    onRequestAiExplanation = { retryCalls.incrementAndGet() },
                    onOpenAiOutput = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ReviewTestTags.aiToggleButton(pausedId.toString())).assertDoesNotExist()
        composeRule.onNodeWithText("Tính năng AI tạm ngưng").assertIsDisplayed()
        composeRule.onNodeWithText("Lỗi dịch vụ").assertIsDisplayed()
        composeRule.onNodeWithText("Không tải được bản giải thích.").assertIsDisplayed()
        composeRule.onNodeWithTag(AiTestTags.RETRY_BUTTON).performClick()
        assertEquals(1, retryCalls.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun healthyHubStretchesAiExplanationPollingTo60sSignalsReadyAndStopsOnCompletionOrLogout() = runTest {
        val generatingResp = ResultTestFixtures.json.decodeFromString(
            AttemptExplanationsResponse.serializer(),
            vn.unicom.thi360.core.network.ContractFixtureLoader.readApiFixture("ai-explanations-200-generating.json"),
        )
        val readyResp = ResultTestFixtures.json.decodeFromString(
            AttemptExplanationsResponse.serializer(),
            vn.unicom.thi360.core.network.ContractFixtureLoader.readApiFixture("ai-explanations-200-ready.json"),
        )
        val attemptId = generatingResp.attemptId.toString()
        val itemId = generatingResp.items.first().itemId.toString()
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var loadCalls = 0
        var ready = false

        val fakeGateway = object : AiGateway {
            override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> {
                loadCalls += 1
                return ApiResult.Success(if (ready) readyResp else generatingResp)
            }

            override suspend fun requestAttemptItemExplanation(
                attemptId: UUID,
                itemId: UUID,
            ): ApiResult<AiBlockStateDto> = error("unused")

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val controller = ReviewAiController(
            attemptId = attemptId,
            aiRepository = AiRepository(fakeGateway),
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = hub,
        )

        controller.load()
        runCurrent()
        assertEquals(1, loadCalls)
        assertTrue(controller.state.value.explanations[itemId] is AiBlockState.Generating)

        advanceTimeBy(59_999L)
        runCurrent()
        assertEquals(1, loadCalls)

        ready = true
        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        runCurrent()
        assertEquals(2, loadCalls)
        assertTrue(controller.state.value.explanations.values.any { it is AiBlockState.Ready })

        hub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals(2, loadCalls)

        controller.close()

        // Logout while Generating stops polling and ignores subsequent signals/time advance.
        val logoutHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var logoutLoads = 0
        val logoutGateway = object : AiGateway {
            override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> {
                logoutLoads += 1
                return ApiResult.Success(generatingResp)
            }

            override suspend fun requestAttemptItemExplanation(
                attemptId: UUID,
                itemId: UUID,
            ): ApiResult<AiBlockStateDto> = error("unused")

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val logoutController = ReviewAiController(
            attemptId = attemptId,
            aiRepository = AiRepository(logoutGateway),
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = logoutHub,
        )
        logoutController.load()
        runCurrent()
        assertEquals(1, logoutLoads)

        logoutHub.notifySessionLost()
        runCurrent()
        logoutHub.emitSignal(RealtimeTopic.ATTEMPT, key = attemptId)
        advanceTimeBy(120_000L)
        runCurrent()
        assertEquals("Logout must stop #12 polling immediately", 1, logoutLoads)
        logoutController.close()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun healthyToIdleToConnectingToUnhealthyFallsBackTo2sWithoutDisturbingNextReconnect() = runTest {
        val generatingResp = ResultTestFixtures.json.decodeFromString(
            AttemptExplanationsResponse.serializer(),
            vn.unicom.thi360.core.network.ContractFixtureLoader.readApiFixture("ai-explanations-200-generating.json"),
        )
        val attemptId = generatingResp.attemptId.toString()
        val hub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
        var loadCalls = 0
        val fakeGateway = object : AiGateway {
            override suspend fun listAttemptExplanations(attemptId: UUID): ApiResult<AttemptExplanationsResponse> {
                loadCalls += 1
                return ApiResult.Success(generatingResp)
            }

            override suspend fun requestAttemptItemExplanation(
                attemptId: UUID,
                itemId: UUID,
            ): ApiResult<AiBlockStateDto> = error("unused")

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }

        val controller = ReviewAiController(
            attemptId = attemptId,
            aiRepository = AiRepository(fakeGateway),
            scope = this,
            pollIntervalMillis = 2_000L,
            realtimeHub = hub,
        )
        controller.load()
        runCurrent()
        assertEquals(1, loadCalls)

        advanceTimeBy(2_000L)
        runCurrent()
        assertEquals(1, loadCalls)

        hub.setHealth(Health.Idle)
        runCurrent()
        hub.setHealth(Health.Connecting)
        runCurrent()
        hub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        runCurrent()
        assertEquals("Fallback from Healthy->Idle->Connecting->Unhealthy must trigger immediate sync", 2, loadCalls)

        advanceTimeBy(1_999L)
        runCurrent()
        assertEquals(2, loadCalls)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Next fallback poll must run after 2s (not 60s)", 3, loadCalls)

        advanceTimeBy(1_000L)
        runCurrent()
        hub.setHealth(Health.Connecting)
        runCurrent()
        hub.setHealth(Health.Unhealthy(UnhealthyReason.ERROR))
        runCurrent()
        assertEquals("Subsequent Connecting->Unhealthy must not trigger extra GET", 3, loadCalls)

        advanceTimeBy(999L)
        runCurrent()
        assertEquals(3, loadCalls)
        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Subsequent reconnect must not shift the 2s poll schedule", 4, loadCalls)

        controller.close()
    }
}
