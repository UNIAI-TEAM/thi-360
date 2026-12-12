package vn.unicom.thi360.feature.result.review

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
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
import vn.unicom.thi360.core.network.generated.model.AttemptReviewItem
import vn.unicom.thi360.core.network.generated.model.AttemptReviewPart
import vn.unicom.thi360.core.network.generated.model.AttemptReviewQuestionBody
import vn.unicom.thi360.core.network.generated.model.AttemptReviewResponse
import vn.unicom.thi360.core.network.generated.model.EssayAnswer
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.feature.question.ui.QuestionTestTags
import vn.unicom.thi360.feature.result.ResultTestFixtures
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class ReviewPreliminaryTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun ac19PendingStandaloneAndChildEssayShowPreliminaryWithoutSolution() {
        val partId = UUID.randomUUID()
        val standaloneId = UUID.randomUUID()
        val hiddenPendingId = UUID.randomUUID()
        val setId = UUID.randomUUID()
        val childEssayId = UUID.randomUUID()

        val response = AttemptReviewResponse(
            attemptId = UUID.fromString(ResultTestFixtures.ATTEMPT_UUID_1),
            state = AttemptReviewResponse.State.PENDING_REVIEW,
            parts = listOf(
                AttemptReviewPart(
                    partId = partId,
                    partCode = "VAN",
                    partName = "Tự luận Ngữ văn",
                    ord = 0,
                    state = "CLOSED",
                    pendingReview = true,
                ),
            ),
            items = listOf(
                AttemptReviewItem(
                    itemId = standaloneId,
                    partId = partId,
                    partCode = "VAN",
                    displayNo = 1,
                    ord = 1,
                    questionType = AttemptReviewItem.QuestionType.ESSAY,
                    content = "<p>Viết đoạn văn nghị luận xã hội.</p>",
                    studentAnswer = EssayAnswer(html = "<p>Bài làm nghị luận của học viên.</p>", wordCount = 7),
                    pointsMax = BigDecimal("10"),
                    outcome = AttemptReviewItem.Outcome.PENDING_REVIEW,
                    solution = "<p>MUST_NOT_SHOW_GRADING_GUIDE_OR_SAMPLE</p>",
                    preliminary = AttemptPreliminaryItem(
                        itemId = standaloneId,
                        number = 1,
                        points = BigDecimal("7"),
                        max = BigDecimal("10"),
                        criteria = listOf(
                            AttemptPreliminaryCriterion(
                                id = "c1",
                                name = "Nội dung",
                                points = BigDecimal("4"),
                                max = BigDecimal("5"),
                                reason = "Bám sát chủ đề",
                            ),
                            AttemptPreliminaryCriterion(
                                id = "c2",
                                name = "Hình thức",
                                points = BigDecimal("3"),
                                max = BigDecimal("5"),
                                reason = "Bố cục rõ",
                            ),
                        ),
                        summary = "Bài viết tốt, đủ ý chính.",
                    ),
                ),
                AttemptReviewItem(
                    itemId = hiddenPendingId,
                    partId = partId,
                    partCode = "VAN",
                    displayNo = 2,
                    ord = 2,
                    questionType = AttemptReviewItem.QuestionType.ESSAY,
                    content = "<p>Câu tự luận không có sơ bộ</p>",
                    studentAnswer = EssayAnswer(html = "<p>Bài làm ẩn</p>", wordCount = 3),
                    pointsMax = BigDecimal("10"),
                    outcome = AttemptReviewItem.Outcome.PENDING_REVIEW,
                    preliminary = null,
                ),
                AttemptReviewItem(
                    itemId = setId,
                    partId = partId,
                    partCode = "VAN",
                    ord = 3,
                    questionType = AttemptReviewItem.QuestionType.QUESTION_SET,
                    content = "<p>Chùm tự luận</p>",
                    body = AttemptReviewQuestionBody(passage = "<p>Đoạn ngữ liệu chung</p>"),
                    pointsMax = BigDecimal("0.125"),
                    outcome = AttemptReviewItem.Outcome.PENDING_REVIEW,
                ),
                AttemptReviewItem(
                    itemId = childEssayId,
                    partId = partId,
                    partCode = "VAN",
                    parentItemId = setId,
                    displayNo = 3,
                    ord = 4,
                    questionType = AttemptReviewItem.QuestionType.ESSAY,
                    content = "<p>Câu tự luận con trong chùm</p>",
                    studentAnswer = EssayAnswer(html = "<p>Bài viết câu con</p>", wordCount = 4),
                    pointsMax = BigDecimal("0.125"),
                    outcome = AttemptReviewItem.Outcome.PENDING_REVIEW,
                    solution = "<p>MUST_NOT_SHOW_CHILD_SAMPLE</p>",
                    preliminary = AttemptPreliminaryItem(
                        itemId = childEssayId,
                        number = 3,
                        points = BigDecimal("0.125"),
                        max = BigDecimal("0.125"),
                        criteria = listOf(
                            AttemptPreliminaryCriterion(
                                id = "cc1",
                                name = "Ý chính con",
                                points = BigDecimal("0.0417"),
                                max = BigDecimal("0.0417"),
                                reason = "Đủ ý con",
                            ),
                            AttemptPreliminaryCriterion(
                                id = "cc2",
                                name = "Trình bày con",
                                points = BigDecimal("0.0833"),
                                max = BigDecimal("0.0833"),
                                reason = "Mạch lạc",
                            ),
                        ),
                        summary = "Câu con đạt điểm tối đa sơ bộ.",
                    ),
                ),
            ),
        )

        val model = ReviewMapper.map(response)
        assertEquals(2, model.parts.single().groups.size)

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI)) {
                ReviewScreen(
                    uiState = ReviewUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(model),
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
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag(QuestionTestTags.ESSAY_PRELIMINARY_BLOCK)
            .onFirst()
            .assertIsDisplayed()
        composeRule.onAllNodesWithText("AI chấm sơ bộ").onFirst().assertIsDisplayed()
        composeRule.onNodeWithText("7/10 điểm").assertIsDisplayed()
        composeRule.onNodeWithText("4 / 5").assertExists()
        composeRule.onNodeWithText("Bám sát chủ đề").assertExists()
        composeRule.onNodeWithText("Bài viết tốt, đủ ý chính.").assertExists()
        composeRule.onNodeWithText("MUST_NOT_SHOW_GRADING_GUIDE_OR_SAMPLE").assertDoesNotExist()
        composeRule.onNodeWithText("Câu tự luận không có sơ bộ").assertDoesNotExist()
        assertEquals(
            0,
            composeRule.onAllNodesWithTag(QuestionTestTags.FRAME_SOLUTION_BLOCK).fetchSemanticsNodes().size,
        )

        composeRule.onNodeWithTag(ReviewTestTags.QUESTION_LIST).performScrollToIndex(1)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("0,125/0,125 điểm").assertExists()
        composeRule.onNodeWithText("0,0417 / 0,0417").assertExists()
        composeRule.onNodeWithText("0,0833 / 0,0833").assertExists()
        composeRule.onNodeWithText("Câu con đạt điểm tối đa sơ bộ.").assertExists()
        composeRule.onNodeWithText("MUST_NOT_SHOW_CHILD_SAMPLE").assertDoesNotExist()
    }
}
