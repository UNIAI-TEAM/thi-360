package vn.unicom.thi360.feature.player

import java.math.BigDecimal
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.model.AttemptDisplaySegmentView
import vn.unicom.thi360.core.network.generated.model.AttemptItemView
import vn.unicom.thi360.core.network.generated.model.AttemptPartStateView
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.network.generated.model.AttemptStateResponse
import vn.unicom.thi360.core.network.generated.model.Cloze
import vn.unicom.thi360.core.network.generated.model.ClozeAnswer
import vn.unicom.thi360.core.network.generated.model.ClozeBlankView
import vn.unicom.thi360.core.network.generated.model.SingleChoice
import vn.unicom.thi360.core.network.generated.model.SingleChoiceAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.realtime.FakeRealtimeHub
import vn.unicom.thi360.core.realtime.Health
import vn.unicom.thi360.core.storage.AccountScopedStore
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.attemptengine.AnswerSyncStatus
import vn.unicom.thi360.feature.attemptengine.AttemptClosedReason
import vn.unicom.thi360.feature.attemptengine.AttemptEngine
import vn.unicom.thi360.feature.attemptengine.EditSessionState
import vn.unicom.thi360.feature.attemptengine.EngineState
import vn.unicom.thi360.feature.attemptengine.FakeAttemptServer
import vn.unicom.thi360.feature.attemptengine.LocalAnswer
import vn.unicom.thi360.feature.attemptengine.SaveStatus
import vn.unicom.thi360.feature.attemptengine.UnsavedReason
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.result.GradingPoller
import vn.unicom.thi360.feature.result.PollPhase
import vn.unicom.thi360.feature.result.ResultRepository
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.shell.ShellTestTags
import vn.unicom.thi360.testing.ContractFakeServer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class PlayerScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loadStates() {
        var engineState by mutableStateOf(EngineState(load = LoadState.Loading))
        var retryClicks = 0
        var myExamsClicks = 0

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = UUID.randomUUID().toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                    onRetryLoad = { retryClicks += 1 },
                    onBackToMyExams = { myExamsClicks += 1 },
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.LOADING)
            .assertIsDisplayed()
            .assertTextContains("Đang chuẩn bị đề", substring = true)
        composeRule.onNodeWithTag(ShellTestTags.BOTTOM_BAR).assertDoesNotExist()
        composeRule.onNodeWithTag(ShellTestTags.NAV_RAIL).assertDoesNotExist()

        composeRule.runOnIdle {
            engineState = EngineState(load = LoadState.Failed(LoadFailureKind.NotFound, canRetry = false))
        }
        composeRule.onNodeWithTag(PlayerTestTags.ERROR).assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.ERROR_TITLE).assertTextContains("Không tìm thấy lượt thi")
        composeRule.onNodeWithTag(PlayerTestTags.ERROR_RETRY).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.ERROR_MY_EXAMS).performClick()
        assertEquals(1, myExamsClicks)

        composeRule.runOnIdle {
            engineState = EngineState(load = LoadState.Failed(LoadFailureKind.Server, canRetry = true))
        }
        composeRule.onNodeWithTag(PlayerTestTags.ERROR_TITLE).assertTextContains("Không tải được lượt thi")
        composeRule.onNodeWithTag(PlayerTestTags.ERROR_RETRY).assertIsDisplayed().performClick()
        assertEquals(1, retryClicks)

        val loaded = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-per-part"))
        composeRule.runOnIdle {
            engineState = PlayerTestFixtures.activeEngineState(loaded)
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR).assertIsDisplayed()
    }

    @Test
    fun closedScreen() {
        val closedTimeUp = PlayerTestFixtures.attemptState("closed-time-up")
        var reason by mutableStateOf<AttemptClosedReason>(AttemptClosedReason.TimeUp)
        var viewResultClicks = 0
        var myExamsClicks = 0

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = closedTimeUp.attemptId.toString(),
                    engineState = EngineState(
                        load = LoadState.Loaded(Unit),
                        attempt = closedTimeUp,
                        closed = reason,
                    ),
                    localUi = PlayerLocalUi(),
                    onViewResult = { viewResultClicks += 1 },
                    onBackToMyExams = { myExamsClicks += 1 },
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Đã hết giờ làm bài")

        composeRule.runOnIdle { reason = AttemptClosedReason.ChoiceTimeout }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Đã quá thời gian chọn phần 3")

        composeRule.runOnIdle { reason = AttemptClosedReason.NotOpen }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Lượt thi đã đóng")

        composeRule.runOnIdle { reason = AttemptClosedReason.Submitted }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Nộp bài thành công")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Bài làm đã được ghi nhận. Hệ thống đang tính điểm, màn hình sẽ tự cập nhật.")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_EXAM_TITLE)
            .assertTextContains("HSA theo phần Toán (thu nhỏ)")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_EXAM_META)
            .assertTextContains("HSA · Toán học · Lần 1")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STATUS_BADGE)
            .assertTextContains("Đang chấm")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_SUBMITTED_AT)
            .assertTextContains("17:00 · 20/11/2026", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_DURATION)
            .assertTextContains("0 giây", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_ANSWERED)
            .assertTextContains("0/5 câu", substring = true)

        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_VIEW_RESULT).performClick()
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_MY_EXAMS).performClick()
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_BACK_LINK).performClick()
        assertEquals(1, viewResultClicks)
        assertEquals(2, myExamsClicks)
    }

    @Test
    fun closedScreenSubmittedDetailsViAndEn() {
        val base = PlayerTestFixtures.attemptState("closed-submitted")
        val startedAt = OffsetDateTime.parse("2026-12-07T08:10:00Z")
        val finishedAt = OffsetDateTime.parse("2026-12-07T08:17:00Z")
        val scoredAttempt = base.copy(
            state = AttemptStateResponse.State.SCORED,
            startedAt = startedAt,
        )
        val firstLeaf = PlayerTestFixtures.leafItems(scoredAttempt).first()
        var locale by mutableStateOf(AppLocale.VI)

        composeRule.setContent {
            PlayerTestTheme(locale = locale) {
                PlayerScreen(
                    attemptId = scoredAttempt.attemptId.toString(),
                    engineState = EngineState(
                        load = LoadState.Loaded(Unit),
                        attempt = scoredAttempt,
                        answers = mapOf(
                            firstLeaf.itemId!! to LocalAnswer(
                                value = SingleChoiceAnswer("a"),
                                seq = 1L,
                                flagged = false,
                                sync = AnswerSyncStatus.Saved,
                            ),
                        ),
                        closed = AttemptClosedReason.Submitted,
                        closedFinishedAt = finishedAt,
                    ),
                    localUi = PlayerLocalUi(),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Nộp bài thành công")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Đã chấm xong, kết quả đã sẵn sàng.")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STATUS_BADGE).assertTextContains("Đã chấm")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_SUBMITTED_AT)
            .assertTextContains("15:17 · 07/12/2026", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_DURATION)
            .assertTextContains("7 phút", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_ANSWERED)
            .assertTextContains("1/5 câu", substring = true)

        composeRule.runOnIdle { locale = AppLocale.EN }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_HEADING).assertTextContains("Submitted successfully")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Graded. Your result is ready.")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_EXAM_META)
            .assertTextContains("HSA · Mathematics · Attempt 1")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STATUS_BADGE).assertTextContains("Scored")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_DURATION)
            .assertTextContains("Time spent", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_DURATION)
            .assertTextContains("7 min", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_ANSWERED)
            .assertTextContains("1/5 questions", substring = true)
    }

    @Test
    fun closedScreenUpdatesFromGradingToScoredAndHandlesTimeoutReload() {
        val gradingAttempt = PlayerTestFixtures.attemptState("closed-submitted")
        var closedGrading by mutableStateOf(ClosedGradingUiState(pollPhase = PollPhase.Polling(120_000L)))
        var locale by mutableStateOf(AppLocale.VI)
        var reloadClicks = 0

        composeRule.setContent {
            PlayerTestTheme(locale = locale) {
                PlayerScreen(
                    attemptId = gradingAttempt.attemptId.toString(),
                    engineState = EngineState(
                        load = LoadState.Loaded(Unit),
                        attempt = gradingAttempt,
                        closed = AttemptClosedReason.Submitted,
                    ),
                    localUi = PlayerLocalUi(),
                    closedGrading = closedGrading,
                    onReloadGrading = { reloadClicks += 1 },
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STATUS_BADGE).assertTextContains("Đang chấm")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Bài làm đã được ghi nhận. Hệ thống đang tính điểm, màn hình sẽ tự cập nhật.")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_RELOAD_GRADING).assertDoesNotExist()

        composeRule.runOnIdle {
            closedGrading = ClosedGradingUiState(pollPhase = PollPhase.TimedOut)
        }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Quá trình chấm mất nhiều thời gian hơn dự kiến.", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_RELOAD_GRADING)
            .assertIsDisplayed()
            .assertTextContains("Tải lại")
            .performClick()
        assertEquals(1, reloadClicks)

        composeRule.runOnIdle { locale = AppLocale.EN }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Scoring is taking longer than expected.", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_RELOAD_GRADING).assertTextContains("Reload")

        val scoredResult = AttemptResultResponse(
            attemptId = gradingAttempt.attemptId,
            examId = gradingAttempt.examId!!,
            examVersionNo = 1,
            examName = gradingAttempt.examName ?: "HSA",
            examKindCode = "HSA",
            scope = "PART",
            attemptNo = 1,
            state = AttemptResultResponse.State.SCORED,
            regrading = false,
            startedAt = OffsetDateTime.parse("2026-12-07T08:10:00Z"),
            finishedAt = OffsetDateTime.parse("2026-12-07T08:17:00Z"),
            displayScore = BigDecimal("4.5"),
            rawScore = BigDecimal("4.5"),
            scaleMax = BigDecimal("5"),
            rawMaxScore = BigDecimal("5"),
            reviewAvailable = true,
        )
        composeRule.runOnIdle {
            locale = AppLocale.VI
            closedGrading = ClosedGradingUiState(result = scoredResult, pollPhase = PollPhase.Idle)
        }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STATUS_BADGE).assertTextContains("Đã chấm")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SUBTITLE)
            .assertTextContains("Đã chấm xong, kết quả đã sẵn sàng.")
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_SCORE)
            .assertIsDisplayed()
            .assertTextContains("4,5", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_RELOAD_GRADING).assertDoesNotExist()
    }

    @Test
    fun closedScreenCountsPartialAnswersSkippedPartQuestionCountAndComponentCodeMeta() {
        val base = PlayerTestFixtures.attemptState("closed-submitted")
        val firstPart = base.parts!!.first()
        val clozeItemId = UUID.fromString("00000000-0000-7000-8000-000000000099")
        val clozeItem = AttemptItemView(
            itemId = clozeItemId,
            displayNo = 6,
            unitCount = 1,
            componentCode = "TOAN",
            questionType = AttemptItemView.QuestionType.CLOZE,
            questionBody = Cloze(
                blanks = listOf(ClozeBlankView(id = "b1"), ClozeBlankView(id = "b2")),
            ),
            answer = ClozeAnswer(blanks = mapOf("b1" to "x")),
        )
        val skippedPart = AttemptPartStateView(
            partId = UUID.fromString("00000000-0000-7000-8000-000000000098"),
            ord = 1,
            partName = "Khoa học",
            state = AttemptPartStateView.State.SKIPPED,
            questionCount = 4,
            items = emptyList(),
        )
        val singleSubjectFull = base.copy(
            state = AttemptStateResponse.State.SCORED,
            scope = "FULL",
            partCode = null,
            parts = listOf(
                firstPart.copy(items = firstPart.items.orEmpty() + clozeItem),
                skippedPart,
            ),
        )
        val multiSubjectItems = firstPart.items.orEmpty().mapIndexed { idx, item ->
            if (idx == 0) item.copy(componentCode = "VAN") else item
        }
        val multiSubjectFull = singleSubjectFull.copy(
            parts = listOf(
                firstPart.copy(items = multiSubjectItems + clozeItem),
                skippedPart,
            ),
        )

        var currentAttempt by mutableStateOf(singleSubjectFull)
        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = currentAttempt.attemptId.toString(),
                    engineState = EngineState(
                        load = LoadState.Loaded(Unit),
                        attempt = currentAttempt,
                        closed = AttemptClosedReason.Submitted,
                    ),
                    localUi = PlayerLocalUi(),
                )
            }
        }

        // 5 original leaves + 1 partial cloze + 4 skipped part questionCount = 10 total; partial cloze counts as 1 answered.
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_STAT_ANSWERED)
            .assertTextContains("1/10 câu", substring = true)
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_EXAM_META)
            .assertTextContains("HSA · Toán học · Lần 1")

        composeRule.runOnIdle { currentAttempt = multiSubjectFull }
        composeRule.onNodeWithTag(PlayerTestTags.CLOSED_EXAM_META)
            .assertTextContains("HSA · Bài thi FULL · Lần 1")
    }

    @Test
    fun beforeSession() {
        val attempt = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-per-part"))
        var engineState by mutableStateOf(
            PlayerTestFixtures.activeEngineState(
                attempt = attempt,
                session = EditSessionState.Acquiring,
            ).copy(save = SaveStatus.Unsaved(UnsavedReason.ServerError)),
        )
        var answeredCalls = 0
        var flaggedCalls = 0

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = engineState,
                    localUi = PlayerLocalUi(),
                    onAnswer = { _, _ -> answeredCalls += 1 },
                    onFlag = { _, _ -> flaggedCalls += 1 },
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(PlayerTestTags.READ_ONLY_BANNER).assertDoesNotExist()
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_SAVE_STATUS).assertTextContains("Máy chủ bận", substring = true)

        val firstSingleChoice = PlayerTestFixtures.leafItems(attempt)
            .firstOrNull { it.questionType == AttemptItemView.QuestionType.SINGLE_CHOICE }
        val firstOptId = (firstSingleChoice?.questionBody as? SingleChoice)?.options?.firstOrNull()?.id
        if (firstOptId != null) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(QuestionTestTags.choiceOption(firstOptId)))[0]
                .performClick()
            assertTrue("AC-4: answering must work before edit session is acquired", answeredCalls > 0)
        }
        composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag(QuestionTestTags.FRAME_FLAG_BUTTON))[0].performClick()
        assertTrue("AC-4: flagging must work before edit session is acquired", flaggedCalls > 0)

        composeRule.runOnIdle {
            engineState = engineState.copy(save = SaveStatus.Unsaved(UnsavedReason.NetworkError))
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_SAVE_STATUS).assertTextContains("Lỗi kết nối", substring = true)

        composeRule.runOnIdle {
            engineState = engineState.copy(save = SaveStatus.Offline)
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).assertIsNotEnabled()
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_SAVE_STATUS).assertTextContains("Mất kết nối", substring = true)

        composeRule.runOnIdle {
            engineState = engineState.copy(
                session = EditSessionState.Editing(UUID.randomUUID()),
                save = SaveStatus.Saved,
            )
        }
        composeRule.onNodeWithTag(PlayerTestTags.TOP_BAR_ACTION_BUTTON).assertIsEnabled()
        composeRule.onNodeWithTag(PlayerTestTags.READ_ONLY_BANNER).assertDoesNotExist()
    }

    @Test
    fun grouping() {
        val base = PlayerTestFixtures.withFutureDeadlines(PlayerTestFixtures.attemptState("in-progress-shared"))
        val firstPart = base.parts!!.first()
        val firstLeaves = firstPart.items!!.filter { it.questionType != AttemptItemView.QuestionType.QUESTION_SET }
        val item1 = firstLeaves[0].copy(displayNo = 1, componentCode = "LY")
        val item2 = firstLeaves.getOrElse(1) { firstLeaves[0].copy(itemId = UUID.randomUUID()) }
            .copy(displayNo = 2, componentCode = "HOA")

        val segmentedPart = firstPart.copy(
            state = AttemptPartStateView.State.OPEN,
            displaySegments = listOf(
                AttemptDisplaySegmentView(
                    code = "S1",
                    name = "Đoạn đọc hiểu 1",
                    fromPosition = 1,
                    toPosition = 1,
                    commandCount = 1,
                    maxPoints = BigDecimal("2.5"),
                ),
                AttemptDisplaySegmentView(
                    code = "S2",
                    name = "Đoạn đọc hiểu 2",
                    fromPosition = 2,
                    toPosition = 2,
                    commandCount = 1,
                    maxPoints = BigDecimal("2.5"),
                ),
            ),
            items = listOf(item1, item2),
        )
        var attempt by mutableStateOf(base.copy(parts = listOf(segmentedPart)))

        composeRule.setContent {
            PlayerTestTheme {
                PlayerScreen(
                    attemptId = attempt.attemptId.toString(),
                    engineState = PlayerTestFixtures.activeEngineState(attempt),
                    localUi = PlayerLocalUi(),
                )
            }
        }

        composeRule.onNodeWithTag(PlayerTestTags.segmentHeader("S1::0")).assertIsDisplayed()
            .assertTextContains("Đoạn đọc hiểu 1", substring = true)

        val subjectPart = firstPart.copy(
            state = AttemptPartStateView.State.OPEN,
            displaySegments = emptyList(),
            choice = mapOf(
                "optionCode" to JsonPrimitive("SCI"),
                "subjectCodes" to JsonArray(listOf(JsonPrimitive("LY"), JsonPrimitive("HOA"))),
            ),
            items = listOf(item1, item2),
        )
        composeRule.runOnIdle {
            attempt = base.copy(parts = listOf(subjectPart))
        }
        composeRule.onNodeWithTag(PlayerTestTags.subjectHeader("LY::0")).assertIsDisplayed()
            .assertTextContains("Vật lí", substring = true)
    }

    @Test
    fun closedGradingPollerRecoversWhenLifecycleOwnerSwapsInPlace() {
        val attemptServer = FakeAttemptServer().start()
        val resultServer = ContractFakeServer().start()
        val storeRoot = Files.createTempDirectory("thi360-closed-lifecycle-").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val baseAttempt = PlayerTestFixtures.attemptState("in-progress-per-part")
            val gradingAttempt = baseAttempt.copy(state = AttemptStateResponse.State.GRADING)
            attemptServer.setAttemptState(gradingAttempt)
            val attemptId = gradingAttempt.attemptId.toString()
            resultServer.respondJson(
                "GET",
                "/api/v1/me/attempts/$attemptId/result",
                200,
                ResultTestFixtures.encodeResult(ResultTestFixtures.loadResult("grading")),
            )

            val engine = AttemptEngine(
                attemptId = gradingAttempt.attemptId,
                accountId = "acc-closed-lifecycle",
                api = attemptServer.virtualTimeApi(),
                store = AccountScopedStore(storeRoot, "acc-closed-lifecycle"),
                connectivity = MutableConnectivityMonitor(true),
                scope = scope,
            )
            val resultRepo = ResultRepository.fromSessionStack(
                ResultTestFixtures.createSignedInStack(server = resultServer),
            )
            val fakeHub = FakeRealtimeHub(initialHealth = Health.Healthy(0L))
            val pollerRef = AtomicReference<GradingPoller?>(null)

            val owner1 = object : LifecycleOwner {
                val registry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = registry
            }.apply { registry.currentState = Lifecycle.State.RESUMED }

            val owner2 = object : LifecycleOwner {
                val registry = LifecycleRegistry.createUnsafe(this)
                override val lifecycle: Lifecycle get() = registry
            }.apply { registry.currentState = Lifecycle.State.RESUMED }

            var activeOwner by mutableStateOf<LifecycleOwner>(owner1)

            composeRule.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides activeOwner) {
                    PlayerTestTheme {
                        PlayerHost(
                            attemptId = attemptId,
                            engine = engine,
                            onCloseAttempt = {},
                            onBackToMyExams = {},
                            onViewResult = {},
                            onReplaceAttempt = {},
                            onOpenPrepare = {},
                            resultRepository = resultRepo,
                            gradingPollerFactory = {
                                GradingPoller(
                                    realtimeHub = fakeHub,
                                ).also(pollerRef::set)
                            },
                            isOnlineProvider = { true },
                        )
                    }
                }
            }

            composeRule.waitUntil(5_000L) {
                pollerRef.get()?.phase?.value is PollPhase.Polling && fakeHub.subscriberCount >= 1
            }

            composeRule.runOnIdle {
                owner1.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
                owner1.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
            }
            composeRule.waitUntil(5_000L) {
                pollerRef.get()?.phase?.value is PollPhase.Paused && fakeHub.subscriberCount == 0
            }

            composeRule.runOnIdle {
                activeOwner = owner2
            }
            composeRule.waitForIdle()
            assertTrue(
                "In-place LifecycleOwner swap must resume ClosedGradingController poller, was ${pollerRef.get()?.phase?.value}",
                pollerRef.get()?.phase?.value is PollPhase.Polling,
            )
            composeRule.waitUntil(5_000L) {
                fakeHub.subscriberCount >= 1
            }
            engine.close()
        } finally {
            scope.cancel()
            attemptServer.shutdown()
            resultServer.shutdown()
            storeRoot.deleteRecursively()
        }
    }
}
