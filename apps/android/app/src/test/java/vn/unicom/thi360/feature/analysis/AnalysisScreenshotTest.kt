package vn.unicom.thi360.feature.analysis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.OffsetDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.network.generated.model.CommentaryResponse
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.network.generated.model.PriorityItem
import vn.unicom.thi360.core.network.generated.model.StrengthItem
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadFailureKind
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.feature.ai.AiBlock
import vn.unicom.thi360.feature.ai.AiBlockState
import vn.unicom.thi360.feature.ai.AiFailureReason
import vn.unicom.thi360.feature.ai.AiOutput
import vn.unicom.thi360.feature.ai.AiRefreshAction
import vn.unicom.thi360.feature.ai.AiRepository
import vn.unicom.thi360.feature.ai.toAiBlockState
import vn.unicom.thi360.feature.richcontent.formula.SourceBoxFormulaEngine

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnalysisScreenshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val examModel by lazy { loadAnalysis("practice-analysis-200-exam.json") }
    private val subjectModel by lazy { loadAnalysis("practice-analysis-200-subject.json") }
    private val readyCommentaryVi by lazy { loadCommentary("practice-commentary-200-ready.json") }

    private fun loadAnalysis(fixture: String): AnalysisModel {
        val raw = ContractFixtureLoader.readApiFixture(fixture)
        return AnalysisMapper.map(
            Serializer.kotlinxSerializationJson.decodeFromString(PracticeAnalysisResponse.serializer(), raw),
        )
    }

    private fun loadCommentary(fixture: String): AiBlockState<CommentaryOutput> {
        val raw = ContractFixtureLoader.readApiFixture(fixture)
        return Serializer.kotlinxSerializationJson.decodeFromString(CommentaryResponse.serializer(), raw)
            .state!!.toAiBlockState()
    }

    private fun sampleCommentaryOutput(locale: AppLocale): AiOutput<CommentaryOutput> {
        if (locale == AppLocale.VI) {
            return (readyCommentaryVi as AiBlockState.Ready).output
        }
        return AiOutput(
            id = "f7b3712e-02d1-4799-bde1-2ec51858490f",
            createdAt = OffsetDateTime.parse("2026-12-09T08:00:00Z"),
            underReview = false,
            content = CommentaryOutput(
                summary = "Over the last 90 days, your performance in Functions is steady while Arithmetic Sequences needs focused review.",
                priorities = listOf(
                    PriorityItem(
                        focus = "Arithmetic Sequences",
                        evidence = "10/25 correct across 3 attempts in the last 90 days",
                        observation = "Frequently miscounted the number of intervals between u_1 and u_n.",
                        whyPriority = "This topic carries the Needs work label in Mathematics.",
                        nextAction = "Write \\(u_n = u_1 + (n - 1)d\\) explicitly before substituting numbers.",
                        selfCheck = "With d = 3, how much does the sequence increase from u_1 to u_5? Compare with 12.",
                    ),
                ),
                strengths = listOf(
                    StrengthItem(
                        focus = "Functions",
                        evidence = "22/25 correct across 3 attempts",
                        keepUpAction = "Keep sharp with one graph-reading practice set each week.",
                    ),
                ),
            ),
        )
    }

    private fun captureScreen(
        name: String,
        themeMode: ThemeMode,
        locale: AppLocale,
        uiState: AnalysisUiState,
        shellWidth: ShellWidth = ShellWidth.Narrow,
        scrollToTag: String? = null,
    ) {
        composeRule.setContent {
            Thi360Theme(
                preferences = AppPreferences(locale = locale, themeMode = themeMode),
            ) {
                CompositionLocalProvider(LocalShellWidth provides shellWidth) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Thi360Theme.colors.bgPage),
                    ) {
                        AnalysisScreen(
                            uiState = uiState,
                            showCompactBrandHeader = shellWidth == ShellWidth.Narrow,
                            onSelectHistoryTab = {},
                            onSelectKind = {},
                            onSelectSubject = {},
                            onSelectRange = {},
                            onSelectProgressTopic = {},
                            onRetry = {},
                            onRetryCommentary = {},
                            onOpenAiOutput = {},
                            onReportAiOutput = {},
                            onStartPrepare = {},
                            onOpenStorefront = {},
                            onOpenReviewQuestion = { _, _ -> },
                            onGoToMyExams = {},
                            formulaEngine = SourceBoxFormulaEngine(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        if (scrollToTag != null) {
            composeRule.onNodeWithTag(AnalysisTestTags.LIST).performScrollToNode(hasTestTag(scrollToTag))
            composeRule.waitForIdle()
        }
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun captureCommentaryGallery(
        name: String,
        themeMode: ThemeMode,
        locale: AppLocale,
    ) {
        val output = sampleCommentaryOutput(locale)
        val title = if (locale == AppLocale.VI) "Nhận xét của AI" else "AI commentary"
        val reason = if (locale == AppLocale.VI) "Cần thêm 7 câu mới qua 2 lượt." else "7 more new questions across 2 attempts needed."
        val engine = SourceBoxFormulaEngine()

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
                    val states: List<AiBlockState<CommentaryOutput>> = listOf(
                        AiBlockState.Generating(previous = null),
                        AiBlockState.Generating(previous = output),
                        AiBlockState.Outdated(previous = output, refresh = AiRefreshAction.CREATE),
                        AiBlockState.Outdated(previous = output, refresh = AiRefreshAction.NONE),
                        AiBlockState.Failed(failure = AiFailureReason.PROVIDER_UNAVAILABLE, previous = null),
                        AiBlockState.Failed(failure = AiFailureReason.TIMEOUT, previous = output),
                        AiBlockState.Paused,
                        AiBlockState.NoBenefit(errorCode = AiRepository.AI_BENEFIT_NOT_INCLUDED, showNotice = true),
                        AiBlockState.NotEnoughData(reasons = listOf(reason)),
                    )
                    states.forEach { state ->
                        AiBlock(
                            state = state,
                            title = title,
                            showNoBenefit = true,
                            onRetry = {},
                            onReport = {},
                            renderContent = { rendered ->
                                AnalysisCommentaryContent(
                                    content = rendered.content,
                                    expanded = false,
                                    formulaEngine = engine,
                                )
                            },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun examLoadedState(locale: AppLocale) = AnalysisUiState(
        filter = AnalysisFilter(kindCode = "HSA", subjectItemId = null, range = AnalysisRange.D90),
        loadState = LoadState.Loaded(examModel),
        commentaryState = AiBlockState.Ready(sampleCommentaryOutput(locale)),
    )

    private fun subjectLoadedState(locale: AppLocale) = AnalysisUiState(
        filter = AnalysisFilter(
            kindCode = "HSA",
            subjectItemId = subjectModel.selectedSubjectItemId,
            range = AnalysisRange.D90,
        ),
        loadState = LoadState.Loaded(subjectModel),
        commentaryState = AiBlockState.Outdated(
            previous = sampleCommentaryOutput(locale),
            refresh = AiRefreshAction.CREATE,
        ),
    )

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_exam_vi_light() {
        captureScreen("analysis_exam_vi_light", ThemeMode.LIGHT, AppLocale.VI, examLoadedState(AppLocale.VI))
        composeRule.onNodeWithTag(AnalysisTestTags.TAB_ANALYSIS).assertTextContains("Phân tích luyện thi")
        composeRule.onNodeWithText("Nên ôn gì trước?").assertExists()
        composeRule.onNodeWithText("Practice analysis").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_exam_vi_dark() {
        captureScreen("analysis_exam_vi_dark", ThemeMode.DARK, AppLocale.VI, examLoadedState(AppLocale.VI))
        composeRule.onNodeWithText("Nên ôn gì trước?").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_exam_en_light() {
        captureScreen("analysis_exam_en_light", ThemeMode.LIGHT, AppLocale.EN, examLoadedState(AppLocale.EN))
        composeRule.onNodeWithText("What to review first?").assertExists()
        composeRule.onNodeWithText("Nên ôn gì trước?").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_exam_en_dark() {
        captureScreen("analysis_exam_en_dark", ThemeMode.DARK, AppLocale.EN, examLoadedState(AppLocale.EN))
        composeRule.onNodeWithText("What to review first?").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_subject_outdated_vi_light() {
        captureScreen("analysis_subject_outdated_vi_light", ThemeMode.LIGHT, AppLocale.VI, subjectLoadedState(AppLocale.VI))
        composeRule.onNodeWithText("Đang cập nhật").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.SUMMARY_TEXT).assertTextContains("Toán học", substring = true)
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_subject_outdated_en_dark() {
        captureScreen("analysis_subject_outdated_en_dark", ThemeMode.DARK, AppLocale.EN, subjectLoadedState(AppLocale.EN))
        composeRule.onNodeWithText("Updating").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun analysis_loading_vi_light() {
        captureScreen(
            "analysis_loading_vi_light",
            ThemeMode.LIGHT,
            AppLocale.VI,
            AnalysisUiState(loadState = LoadState.Loading),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.LOADING).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun analysis_empty_vi_light() {
        captureScreen(
            "analysis_empty_vi_light",
            ThemeMode.LIGHT,
            AppLocale.VI,
            AnalysisUiState(loadState = LoadState.Empty),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.EMPTY).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun analysis_empty_en_dark() {
        captureScreen(
            "analysis_empty_en_dark",
            ThemeMode.DARK,
            AppLocale.EN,
            AnalysisUiState(loadState = LoadState.Empty),
        )
        composeRule.onNodeWithText("No scored attempts in this time range").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-xhdpi")
    fun analysis_error_vi_light() {
        captureScreen(
            "analysis_error_vi_light",
            ThemeMode.LIGHT,
            AppLocale.VI,
            AnalysisUiState(loadState = LoadState.Failed(LoadFailureKind.Server, canRetry = true)),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.ERROR).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_commentary_r2_states_vi_light() {
        captureCommentaryGallery("analysis_commentary_r2_states_vi_light", ThemeMode.LIGHT, AppLocale.VI)
        composeRule.onNodeWithText("Đang tạo…").assertExists()
        composeRule.onNodeWithText("Không cập nhật được").assertExists()
        composeRule.onNodeWithText("Tính năng AI tạm ngưng").assertExists()
        composeRule.onNodeWithText("Chưa có quyền dùng AI").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_commentary_r2_states_en_dark() {
        captureCommentaryGallery("analysis_commentary_r2_states_en_dark", ThemeMode.DARK, AppLocale.EN)
        composeRule.onNodeWithText("Generating…").assertExists()
        composeRule.onNodeWithText("Could not update").assertExists()
        composeRule.onNodeWithText("AI features are temporarily paused").assertExists()
        composeRule.onNodeWithText("AI access not included").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun analysis_progress_stats_vi_light() {
        captureScreen(
            name = "analysis_progress_stats_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = subjectLoadedState(AppLocale.VI),
            scrollToTag = AnalysisTestTags.STATS_SECTION,
        )
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_CHART).assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.STATS_SECTION).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1400dp-xhdpi")
    fun analysis_progress_stats_en_dark() {
        captureScreen(
            name = "analysis_progress_stats_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = subjectLoadedState(AppLocale.EN),
            scrollToTag = AnalysisTestTags.STATS_SECTION,
        )
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_CHART).assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.STATS_SECTION).assertExists()
    }
}
