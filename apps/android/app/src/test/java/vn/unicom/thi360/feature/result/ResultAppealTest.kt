package vn.unicom.thi360.feature.result

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import java.math.BigDecimal
import java.time.OffsetDateTime
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.generated.model.AttemptAppealStatus
import vn.unicom.thi360.core.network.generated.model.AttemptLastAppeal
import vn.unicom.thi360.core.network.generated.model.AttemptOpenAppeal
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp")
class ResultAppealTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val examCatalog by lazy { ResultTestFixtures.loadCatalogOptions("exam") }
    private val subjectCatalog by lazy { ResultTestFixtures.loadCatalogOptions("subject") }

    @Test
    fun ac75DisplaysAllFourAppealStatusesWindowRemainingAndButton() {
        val base = ResultTestFixtures.loadResult("appeal")
        var activeResult by mutableStateOf(base)
        var locale by mutableStateOf(AppLocale.VI)
        var appealClicks = 0

        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale)) {
                ResultScreen(
                    uiState = ResultUiState(
                        attemptId = ResultTestFixtures.ATTEMPT_UUID_1,
                        loadState = LoadState.Loaded(activeResult),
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
                    onOpenAppeal = { appealClicks++ },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(ResultTestTags.CONTENT_LIST)
            .performScrollToNode(hasTestTag(ResultTestTags.APPEAL_CARD))
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_REMAINING).assertTextContains("Còn 3 lần", substring = true)
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_WINDOW).assertTextContains("Có thể phúc khảo đến", substring = true)
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_BUTTON).assertIsDisplayed().performClick()
        assertEquals(1, appealClicks)

        activeResult = base.copy(
            appeal = AttemptAppealStatus(
                canSubmit = false,
                remaining = 2,
                openCase = AttemptOpenAppeal(state = "SUBMITTED"),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_STATUS).assertTextContains("Đang xét phúc khảo")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_REMAINING).assertTextContains("Còn 2 lần")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_BUTTON).assertDoesNotExist()

        activeResult = base.copy(
            appeal = AttemptAppealStatus(
                canSubmit = false,
                remaining = 2,
                openCase = AttemptOpenAppeal(state = "APPROVED"),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_STATUS).assertTextContains("Đang chấm lại")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_BUTTON).assertDoesNotExist()

        activeResult = base.copy(
            appeal = AttemptAppealStatus(
                canSubmit = true,
                remaining = 2,
                windowEndsAt = OffsetDateTime.parse("2026-12-19T10:00:00Z"),
                openCase = null,
                last = AttemptLastAppeal(
                    state = "RESOLVED",
                    before = BigDecimal("6"),
                    after = BigDecimal("4"),
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_STATUS)
            .assertTextContains("Đã có kết quả phúc khảo: 6 → 4")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_BUTTON).assertIsDisplayed()

        activeResult = base.copy(
            appeal = AttemptAppealStatus(
                canSubmit = true,
                remaining = 1,
                windowEndsAt = OffsetDateTime.parse("2026-12-19T10:00:00Z"),
                openCase = null,
                last = AttemptLastAppeal(
                    state = "REJECTED",
                    rejectReason = "Bài chấm đúng biểu điểm",
                ),
            ),
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_STATUS)
            .assertTextContains("Không chấp nhận: Bài chấm đúng biểu điểm")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_REMAINING).assertTextContains("Còn 1 lần")

        locale = AppLocale.EN
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_STATUS)
            .assertTextContains("Appeal rejected: Bài chấm đúng biểu điểm")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_REMAINING).assertTextContains("1 left")
        composeRule.onNodeWithTag(ResultTestTags.APPEAL_BUTTON).assertTextContains("Request appeal")
    }
}
