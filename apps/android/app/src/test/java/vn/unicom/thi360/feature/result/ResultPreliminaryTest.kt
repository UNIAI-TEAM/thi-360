package vn.unicom.thi360.feature.result

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import java.math.BigDecimal
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryCriterion
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryItem
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryResult
import vn.unicom.thi360.core.network.generated.model.AttemptPreliminaryTotal
import vn.unicom.thi360.core.network.generated.model.AttemptResultResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class ResultPreliminaryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val examCatalog by lazy { ResultTestFixtures.loadCatalogOptions("exam") }
    private val subjectCatalog by lazy { ResultTestFixtures.loadCatalogOptions("subject") }

    private fun mount(result: AttemptResultResponse, locale: AppLocale = AppLocale.VI) {
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale)) {
                ResultScreen(
                    uiState = ResultUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(result),
                        examKinds = examCatalog,
                        subjects = subjectCatalog,
                    ),
                    onBack = {},
                    onRetry = {},
                    onReloadFromTimeout = {},
                    onOpenReview = {},
                    onContinueAttempt = {},
                    onGoToMyExams = {},
                    onGoToHistory = {},
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun ac13AllPendingEssaysWithPreliminaryShowTotalItemsCriteriaAndSummary() {
        val item1Id = UUID.fromString("00000000-0000-7000-8000-000000000101")
        val item2Id = UUID.fromString("00000000-0000-7000-8000-000000000102")
        val base = ResultTestFixtures.loadResult("pending-review").copy(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            displayScore = null,
            rawScore = null,
            rawMaxScore = BigDecimal("50"),
            scaleMax = BigDecimal("50"),
            preliminary = AttemptPreliminaryResult(
                items = listOf(
                    AttemptPreliminaryItem(
                        itemId = item1Id,
                        number = 1,
                        points = BigDecimal("7"),
                        max = BigDecimal("10"),
                        criteria = listOf(
                            AttemptPreliminaryCriterion(
                                id = "c1",
                                name = "Lập luận",
                                points = BigDecimal("4"),
                                max = BigDecimal("5"),
                                reason = "Luận điểm rõ ràng",
                            ),
                            AttemptPreliminaryCriterion(
                                id = "c2",
                                name = "Diễn đạt",
                                points = BigDecimal("3"),
                                max = BigDecimal("5"),
                                reason = "Hành văn mạch lạc",
                            ),
                        ),
                        summary = "Bài làm đáp ứng tốt yêu cầu đề bài.",
                    ),
                    AttemptPreliminaryItem(
                        itemId = item2Id,
                        number = 2,
                        points = BigDecimal("6"),
                        max = BigDecimal("10"),
                        criteria = emptyList(),
                        summary = "Cần bổ sung thêm dẫn chứng thực tế.",
                    ),
                ),
                total = AttemptPreliminaryTotal(
                    rawScore = BigDecimal("43"),
                    displayScore = BigDecimal("43"),
                    scaleMax = BigDecimal("50"),
                ),
            ),
        )

        mount(base, AppLocale.VI)

        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertDoesNotExist()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_BOX).assertIsDisplayed()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_VALUE)
            .assertTextContains("Tổng sơ bộ: 43/50")
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_AI_BADGE)
            .assertTextContains("AI chấm sơ bộ")
        composeRule.onAllNodesWithText("Điểm chính thức sẽ có sau khi giáo viên chấm")[0]
            .assertIsDisplayed()

        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.PRELIMINARY_SECTION))
        composeRule.onNodeWithTag(ResultTestTags.preliminaryItem(item1Id.toString())).assertExists()
        composeRule.onNodeWithText("7/10 điểm").assertExists()
        composeRule.onNodeWithText("6/10 điểm").assertExists()
        composeRule.onNodeWithText("Lập luận").assertExists()
        composeRule.onNodeWithText("4 / 5").assertExists()
        composeRule.onNodeWithText("Luận điểm rõ ràng").assertExists()
        composeRule.onNodeWithText("Bài làm đáp ứng tốt yêu cầu đề bài.").assertExists()
        composeRule.onNodeWithText("Cần bổ sung thêm dẫn chứng thực tế.").assertExists()
    }

    @Test
    fun ac14PartialPreliminaryWithoutTotalKeepsPendingBoxAndShowsAvailableItem() {
        val item1Id = UUID.fromString("00000000-0000-7000-8000-000000000101")
        val base = ResultTestFixtures.loadResult("pending-review").copy(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            displayScore = null,
            rawScore = null,
            preliminary = AttemptPreliminaryResult(
                items = listOf(
                    AttemptPreliminaryItem(
                        itemId = item1Id,
                        number = 1,
                        points = BigDecimal("7"),
                        max = BigDecimal("10"),
                        criteria = emptyList(),
                        summary = "Ý chính đầy đủ.",
                    ),
                ),
                total = null,
            ),
        )

        mount(base, AppLocale.VI)

        composeRule.onNodeWithTag(ResultTestTags.PENDING_TOTAL_BOX).assertIsDisplayed()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_BOX).assertDoesNotExist()
        composeRule.onNodeWithText("Tổng sơ bộ", substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.PRELIMINARY_SECTION))
        composeRule.onNodeWithText("7/10 điểm").assertExists()
        composeRule.onNodeWithText("Ý chính đầy đủ.").assertExists()
    }

    @Test
    fun ac15PartialFinalizeUpdatesPreliminaryThenFullScoredRemovesPreliminary() {
        val item2Id = UUID.fromString("00000000-0000-7000-8000-000000000102")
        val partialPending = ResultTestFixtures.loadResult("pending-review").copy(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            displayScore = null,
            rawScore = null,
            scaleMax = BigDecimal("50"),
            preliminary = AttemptPreliminaryResult(
                items = listOf(
                    AttemptPreliminaryItem(
                        itemId = item2Id,
                        number = 2,
                        points = BigDecimal("6"),
                        max = BigDecimal("10"),
                        summary = "Đạt yêu cầu cơ bản.",
                    ),
                ),
                total = AttemptPreliminaryTotal(
                    rawScore = BigDecimal("44"),
                    displayScore = BigDecimal("44"),
                    scaleMax = BigDecimal("50"),
                ),
            ),
        )
        val fullyScored = partialPending.copy(
            state = AttemptResultResponse.State.SCORED,
            displayScore = BigDecimal("45"),
            rawScore = BigDecimal("45"),
            preliminary = null,
        )

        var active by mutableStateOf(partialPending)
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ResultScreen(
                    uiState = ResultUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(active),
                        examKinds = examCatalog,
                        subjects = subjectCatalog,
                    ),
                    onBack = {},
                    onRetry = {},
                    onReloadFromTimeout = {},
                    onOpenReview = {},
                    onContinueAttempt = {},
                    onGoToMyExams = {},
                    onGoToHistory = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_VALUE)
            .assertTextContains("Tổng sơ bộ: 44/50")
        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertDoesNotExist()

        active = fullyScored
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("45/50")
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_BOX).assertDoesNotExist()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_SECTION).assertDoesNotExist()
        assertEquals(0, composeRule.onAllNodesWithText("sơ bộ", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
    }

    @Test
    fun ac16LinearScaleUsesServerPreliminaryDisplayScoreAndScaleMax() {
        val linear = ResultTestFixtures.loadResult("pending-review").copy(
            state = AttemptResultResponse.State.PENDING_REVIEW,
            regrading = false,
            displayScore = null,
            rawScore = null,
            rawMaxScore = BigDecimal("50"),
            scaleMax = BigDecimal("150"),
            preliminary = AttemptPreliminaryResult(
                items = emptyList(),
                total = AttemptPreliminaryTotal(
                    rawScore = BigDecimal("43"),
                    displayScore = BigDecimal("129"),
                    scaleMax = BigDecimal("150"),
                ),
            ),
        )

        mount(linear, AppLocale.EN)

        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_VALUE)
            .assertTextContains("Preliminary total: 129/150")
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_AI_BADGE)
            .assertTextContains("AI preliminary")
    }

    @Test
    fun ac17RegradingHidesPreliminaryAndShowsPreviousOfficialScore() {
        val regrading = ResultTestFixtures.loadResult("regrading").copy(
            preliminary = AttemptPreliminaryResult(
                items = listOf(
                    AttemptPreliminaryItem(
                        itemId = UUID.randomUUID(),
                        number = 1,
                        points = BigDecimal("7"),
                        max = BigDecimal("10"),
                        summary = "MUST_NOT_SHOW_WHILE_REGRADING",
                    ),
                ),
                total = AttemptPreliminaryTotal(
                    rawScore = BigDecimal("43"),
                    displayScore = BigDecimal("43"),
                    scaleMax = BigDecimal("47.75"),
                ),
            ),
        )

        mount(regrading, AppLocale.VI)

        composeRule.onNodeWithTag(ResultTestTags.TOTAL_SCORE_VALUE).assertTextContains("45,5/47,75")
        composeRule.onNodeWithTag(ResultTestTags.REGRADING_NOTE).assertIsDisplayed()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_BOX).assertDoesNotExist()
        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_SECTION).assertDoesNotExist()
        composeRule.onNodeWithText("MUST_NOT_SHOW_WHILE_REGRADING").assertDoesNotExist()
    }

    @Test
    fun ac89CertifiedPreliminaryFixtureShowsFourDecimalUnitWithoutTruncation() {
        val fixture = ResultTestFixtures.loadResult("preliminary")
        mount(fixture, AppLocale.VI)

        composeRule.onNodeWithTag(ResultTestTags.PRELIMINARY_TOTAL_VALUE)
            .assertTextContains("Tổng sơ bộ: 1,125/22,875")

        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.PRELIMINARY_SECTION))
        composeRule.onNodeWithText("0,125/0,125 điểm").assertExists()
        composeRule.onNodeWithText("0,0417 / 0,0417").assertExists()
        composeRule.onNodeWithText("0,0833 / 0,0833").assertExists()
        composeRule.onNodeWithText("Lập luận đầy đủ").assertExists()
    }
}
