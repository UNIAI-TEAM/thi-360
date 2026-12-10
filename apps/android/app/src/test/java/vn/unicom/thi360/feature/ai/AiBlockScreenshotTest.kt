package vn.unicom.thi360.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.OffsetDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AiBlockScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleTimestamp = OffsetDateTime.parse("2026-12-09T08:00:00Z")

    private fun sampleOutput(
        locale: AppLocale = AppLocale.VI,
        underReview: Boolean = false,
    ): AiOutput<ExplanationContentData?> = AiOutput(
        id = "f4dba1ba-850f-48e6-9a04-0565dd1e6c6f",
        createdAt = sampleTimestamp,
        content = if (locale == AppLocale.VI) {
            ExplanationContentData(
                outcome = ExplanationOutcome.WRONG,
                whyCorrect = "Áp dụng công thức \\(\\frac{n(n+1)}{2}\\) với \\(n = 10\\), ta có 55.",
                whyChosenWrong = "45 là tổng của 9 số đầu tiên.",
            )
        } else {
            ExplanationContentData(
                outcome = ExplanationOutcome.WRONG,
                whyCorrect = "Using \\(\\frac{n(n+1)}{2}\\) with \\(n = 10\\) gives 55.",
                whyChosenWrong = "45 is the sum of the first 9 integers.",
            )
        },
        underReview = underReview,
    )

    private fun capture(
        name: String,
        themeMode: ThemeMode,
        locale: AppLocale,
        content: @Composable () -> Unit,
    ) {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = locale, themeMode = themeMode),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Thi360Theme.colors.bgPage)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    content()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Composable
    private fun ReadyAndR2StatesGallery(locale: AppLocale) {
        val engine = SourceBoxFormulaEngine()
        val title = if (locale == AppLocale.VI) "Giải thích của AI" else "AI explanation"
        val prev = sampleOutput(locale = locale, underReview = false)

        AiBlock(
            state = AiBlockState.Ready(sampleOutput(locale = locale, underReview = true)),
            title = title,
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Creatable,
            title = title,
            onCreate = {},
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Generating<ExplanationContentData?>(previous = null),
            title = title,
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Generating(previous = prev),
            title = title,
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Failed<ExplanationContentData?>(
                failure = AiFailureReason.PROVIDER_UNAVAILABLE,
                previous = prev,
            ),
            title = title,
            onRetry = {},
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Outdated(previous = prev, refresh = AiRefreshAction.CREATE),
            title = title,
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
        AiBlock(
            state = AiBlockState.Outdated(previous = prev, refresh = AiRefreshAction.NONE),
            title = title,
            renderContent = { output -> ExplanationContent(output.content, formulaEngine = engine) },
        )
    }

    @Composable
    private fun AppSpecificSixStatesGallery(locale: AppLocale) {
        val title = if (locale == AppLocale.VI) "Giải thích của AI" else "AI explanation"
        val scoreDetail = if (locale == AppLocale.VI) "Điểm đã chấm: 20/30." else "Graded score: 20/30."
        val reason = if (locale == AppLocale.VI) "Cần thêm 7 câu mới." else "7 more new questions needed."

        AiBlock<Unit>(
            state = AiBlockState.Grading,
            title = title,
            renderContent = {},
        )
        AiBlock<Unit>(
            state = AiBlockState.Analyzing(detail = scoreDetail),
            title = title,
            renderContent = {},
        )
        AiBlock<Unit>(
            state = AiBlockState.NotEnoughData(reasons = listOf(reason)),
            title = title,
            renderContent = {},
        )
        AiBlock<Unit>(
            state = AiBlockState.NoBenefit(
                errorCode = AiRepository.AI_BENEFIT_NOT_INCLUDED,
                showNotice = true,
            ),
            title = title,
            renderContent = {},
        )
        AiBlock<Unit>(
            state = AiBlockState.Paused,
            title = title,
            renderContent = {},
        )
        AiBlock<Unit>(
            state = AiBlockState.Failed(failure = AiFailureReason.PROVIDER_UNAVAILABLE),
            title = title,
            onRetry = {},
            renderContent = {},
        )
        Text(
            text = scoreDetail,
            color = Thi360Theme.colors.text,
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h2100dp-xhdpi")
    fun ai_block_r2_states_vi_light() {
        capture("ai_block_r2_states_vi_light", ThemeMode.LIGHT, AppLocale.VI) {
            ReadyAndR2StatesGallery(AppLocale.VI)
        }
        composeRule.onNodeWithText("AI đang soạn nội dung, chờ trong giây lát…").assertIsDisplayed()
        composeRule.onNodeWithText("Nội dung câu này đang được kiểm tra lại").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h2100dp-xhdpi")
    fun ai_block_r2_states_vi_dark() {
        capture("ai_block_r2_states_vi_dark", ThemeMode.DARK, AppLocale.VI) {
            ReadyAndR2StatesGallery(AppLocale.VI)
        }
        composeRule.onNodeWithText("AI đang soạn nội dung, chờ trong giây lát…").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h2100dp-xhdpi")
    fun ai_block_r2_states_en_light() {
        capture("ai_block_r2_states_en_light", ThemeMode.LIGHT, AppLocale.EN) {
            ReadyAndR2StatesGallery(AppLocale.EN)
        }
        composeRule.onNodeWithText("AI is writing this, just a moment…").assertIsDisplayed()
        composeRule.onAllNodesWithText("Report inaccurate AI content", substring = false).assertCountEquals(5)
    }

    @Test
    @Config(qualifiers = "w412dp-h2100dp-xhdpi")
    fun ai_block_r2_states_en_dark() {
        capture("ai_block_r2_states_en_dark", ThemeMode.DARK, AppLocale.EN) {
            ReadyAndR2StatesGallery(AppLocale.EN)
        }
        composeRule.onNodeWithText("AI is writing this, just a moment…").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun ai_block_app_states_vi_light() {
        capture("ai_block_app_states_vi_light", ThemeMode.LIGHT, AppLocale.VI) {
            AppSpecificSixStatesGallery(AppLocale.VI)
        }
        composeRule.onNodeWithText("Đang chấm").assertIsDisplayed()
        composeRule.onNodeWithText("Đang phân tích").assertIsDisplayed()
        composeRule.onNodeWithText("Chưa đủ dữ liệu").assertIsDisplayed()
        composeRule.onNodeWithText("Chưa có quyền dùng AI").assertIsDisplayed()
        composeRule.onNodeWithText("Tính năng AI tạm ngưng").assertIsDisplayed()
        composeRule.onNodeWithText("Lỗi dịch vụ").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun ai_block_app_states_vi_dark() {
        capture("ai_block_app_states_vi_dark", ThemeMode.DARK, AppLocale.VI) {
            AppSpecificSixStatesGallery(AppLocale.VI)
        }
        composeRule.onNodeWithText("Chưa có quyền dùng AI").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun ai_block_app_states_en_light() {
        capture("ai_block_app_states_en_light", ThemeMode.LIGHT, AppLocale.EN) {
            AppSpecificSixStatesGallery(AppLocale.EN)
        }
        composeRule.onNodeWithText("Grading").assertIsDisplayed()
        composeRule.onNodeWithText("Analyzing").assertIsDisplayed()
        composeRule.onNodeWithText("Not enough data").assertIsDisplayed()
        composeRule.onNodeWithText("AI access not included").assertIsDisplayed()
        composeRule.onNodeWithText("AI features are temporarily paused").assertIsDisplayed()
        composeRule.onNodeWithText("Service error").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun ai_block_app_states_en_dark() {
        capture("ai_block_app_states_en_dark", ThemeMode.DARK, AppLocale.EN) {
            AppSpecificSixStatesGallery(AppLocale.EN)
        }
        composeRule.onNodeWithText("AI access not included").assertIsDisplayed()
    }
}
