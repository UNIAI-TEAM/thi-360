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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.time.OffsetDateTime
import org.junit.Assert.assertTrue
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
import vn.unicom.thi360.core.network.generated.model.NotEnoughDataNote
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.network.generated.model.PreliminaryNote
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

    private fun readCr1Fixture(name: String): String {
        val contractsDir = checkNotNull(ContractFixtureLoader.openApiSpecFile().parentFile?.parentFile)
        return File(contractsDir, "fixtures/cr1/$name").readText(Charsets.UTF_8)
    }

    private fun loadCr1Analysis(name: String): AnalysisModel =
        AnalysisMapper.map(
            Serializer.kotlinxSerializationJson.decodeFromString(
                PracticeAnalysisResponse.serializer(),
                readCr1Fixture(name),
            ),
        )

    private fun loadCr1Commentary(name: String): AiOutput<CommentaryOutput> = AiOutput(
        id = "f7b3712e-02d1-4799-bde1-2ec51858490f",
        createdAt = OffsetDateTime.parse("2026-12-10T03:00:00Z"),
        underReview = false,
        content = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryOutput.serializer(),
            readCr1Fixture(name),
        ),
    )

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
        composeRule.onNodeWithText("AI đang soạn nội dung, chờ trong giây lát…").assertExists()
        composeRule.onNodeWithText("Không cập nhật được").assertExists()
        composeRule.onNodeWithText("Tính năng AI tạm ngưng").assertExists()
        composeRule.onNodeWithText("Chưa có quyền dùng AI").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_commentary_r2_states_en_dark() {
        captureCommentaryGallery("analysis_commentary_r2_states_en_dark", ThemeMode.DARK, AppLocale.EN)
        composeRule.onNodeWithText("AI is writing this, just a moment…").assertExists()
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

    private fun cr1UiState(
        model: AnalysisModel,
        commentary: AiBlockState<CommentaryOutput> = AiBlockState.Hidden,
    ) = AnalysisUiState(
        filter = AnalysisFilter(
            kindCode = model.selectedKindCode,
            subjectItemId = model.selectedSubjectItemId,
            range = model.selectedRange,
        ),
        loadState = LoadState.Loaded(model),
        commentaryState = commentary,
    )

    @Test
    @Config(qualifiers = "w412dp-h2400dp-xhdpi")
    fun analysis_cr1_subject_enough_vi_light() {
        val model = loadCr1Analysis("subject-enough.json")
        val commentary = AiBlockState.Ready(loadCr1Commentary("commentary-v2.json"))
        captureScreen(
            name = "analysis_cr1_subject_enough_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.SCOPE_LEVEL_CHIP)
            .assertTextContains("Trung bình · 63% (khoảng 51–73%)")
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_TREND).assertExists()
        composeRule.onNodeWithText("Luyện tiếp: 10 câu · Thông hiểu · Trả lời ngắn").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_STABILITY)
            .assertTextContains("Ổn định: Dao động · lệch 11,2 điểm %")
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Xu hướng: Tiến bộ · +20 điểm % so với nửa đầu")
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_SUBTITLE).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_NOTES).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h2400dp-xhdpi")
    fun analysis_cr1_subject_enough_en_dark() {
        val model = loadCr1Analysis("subject-enough.json")
        val commentary = AiBlockState.Ready(loadCr1Commentary("commentary-v2.json"))
        captureScreen(
            name = "analysis_cr1_subject_enough_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.SCOPE_LEVEL_CHIP)
            .assertTextContains("Average · 63% (range 51–73%)")
        composeRule.onNodeWithText("Next practice: 10 questions · Comprehension · Short answer").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_STABILITY)
            .assertTextContains("Stability: Variable · deviation 11.2 percentage points")
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Trend: Improving · +20 percentage points vs. first half")
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr1_subject_tables_vi_light() {
        val model = loadCr1Analysis("subject-enough.json")
        captureScreen(
            name = "analysis_cr1_subject_tables_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model),
            scrollToTag = AnalysisTestTags.DIFFICULTY_STATS_SECTION,
        )
        composeRule.onNodeWithText("Khá · 72% (khoảng 52–86%)").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.QUESTION_TYPE_STATS_SECTION).assertExists()
        composeRule.onNodeWithText("Cần thêm 4 câu").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.DIFFICULTY_STATS_SECTION).assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.difficultyRow("TH")).assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.difficultyRow("UNASSIGNED")).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr1_subject_tables_en_dark() {
        val model = loadCr1Analysis("subject-enough.json")
        captureScreen(
            name = "analysis_cr1_subject_tables_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model),
            scrollToTag = AnalysisTestTags.DIFFICULTY_STATS_SECTION,
        )
        composeRule.onNodeWithText("Fair · 72% (range 52–86%)").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.QUESTION_TYPE_STATS_SECTION).assertExists()
        composeRule.onNodeWithText("Need 4 more questions").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.DIFFICULTY_STATS_SECTION).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_exam_enough_vi_light() {
        val model = loadCr1Analysis("exam-enough.json")
        captureScreen(
            name = "analysis_cr1_exam_enough_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.EXAM_LEVEL_ROW).assertExists()
        composeRule.onNodeWithText("Khá · 69%", substring = true).assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_STABILITY)
            .assertTextContains("Ổn định: Thất thường · lệch 24,2 điểm %")
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Xu hướng: Giữ mức · −1 điểm % so với nửa đầu")
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_exam_missing_en_dark() {
        val model = loadCr1Analysis("exam-missing-subject.json")
        captureScreen(
            name = "analysis_cr1_exam_missing_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.EXAM_LEVEL_ROW)
            .assertTextContains("Not enough data to evaluate this exam: Literature (not practiced)")
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Trend: Not enough attempts")
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_missing_strand_and_extreme_trend_vi_light() {
        val missingStrand = loadCr1Analysis("subject-missing-strand.json")
        captureScreen(
            name = "analysis_cr1_missing_strand_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(missingStrand),
        )
        composeRule.onNodeWithText("45/45 câu · 3 lượt làm").assertExists()
        composeRule.onNodeWithText("Cần thêm: 1 mạch chưa đủ").assertExists()
        composeRule.onNodeWithText("Hình học: 3/5 câu, cần thêm 2").assertExists()
        composeRule.onNodeWithText("Luyện tiếp:", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("0 câu", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Xu hướng: Chưa đủ lượt")
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_coverage_unknown_vi_light() {
        val coverageUnknown = loadCr1Analysis("subject-coverage-unknown.json")
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = cr1UiState(coverageUnknown),
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = {},
                        onSelectRange = {},
                        onSelectProgressTopic = {},
                        onRetry = {},
                        onRetryCommentary = {},
                        onOpenAiOutput = {},
                        onStartPrepare = {},
                        onOpenStorefront = {},
                        onOpenReviewQuestion = { _, _ -> },
                        onGoToMyExams = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("45/45 câu · 3 lượt làm").assertExists()
        composeRule.onNodeWithText("Cần thêm: chưa xác định được độ phủ").assertExists()
        composeRule.onNodeWithText("Luyện tiếp:", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_extreme_trend_vi_dark() {
        val extreme = loadCr1Analysis("trend-declining-extreme.json")
        captureScreen(
            name = "analysis_cr1_extreme_trend_vi_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.VI,
            uiState = cr1UiState(extreme),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_STABILITY)
            .assertTextContains("Ổn định: Thất thường · lệch 50 điểm %")
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND)
            .assertTextContains("Xu hướng: Đi xuống · −100 điểm % so với nửa đầu")
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_two_subjects_missing_vi_light() {
        val twoMissing = loadCr1Analysis("exam-two-subjects-missing.json")
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = cr1UiState(twoMissing),
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = {},
                        onSelectRange = {},
                        onSelectProgressTopic = {},
                        onRetry = {},
                        onRetryCommentary = {},
                        onOpenAiOutput = {},
                        onStartPrepare = {},
                        onOpenStorefront = {},
                        onOpenReviewQuestion = { _, _ -> },
                        onGoToMyExams = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.STATS_SECTION))
        composeRule.onNodeWithText("35/45 câu · 3 lượt làm").assertExists()
        composeRule.onNodeWithText("Cần thêm: 10 câu mới").assertExists()
        composeRule.onNodeWithText("45/45 câu · 2 lượt làm").assertExists()
        composeRule.onNodeWithText("Cần thêm: 1 lượt làm").assertExists()
        composeRule.onNodeWithText("Luyện tiếp:", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_topic_missing_vi_light() {
        val topicMissing = loadCr1Analysis("subject-enough-topic-missing.json")
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = cr1UiState(topicMissing),
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = {},
                        onSelectRange = {},
                        onSelectProgressTopic = {},
                        onRetry = {},
                        onRetryCommentary = {},
                        onOpenAiOutput = {},
                        onStartPrepare = {},
                        onOpenStorefront = {},
                        onOpenReviewQuestion = { _, _ -> },
                        onGoToMyExams = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Luyện tiếp: 10 câu").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.STATS_SECTION))
        composeRule.onNodeWithText("18/25 câu · 2 lượt làm").assertExists()
        composeRule.onNodeWithText("Cần thêm: 7 câu mới").assertExists()
        composeRule.onNodeWithText("Luyện tiếp: thêm", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_cr1_legacy_without_cr1_fields_and_commentary_v1() {
        val legacy = loadCr1Analysis("legacy-without-cr1-fields.json")
        val legacyCommentary = AiBlockState.Ready(loadCr1Commentary("commentary-v1-legacy.json"))
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = cr1UiState(legacy, legacyCommentary),
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = {},
                        onSelectRange = {},
                        onSelectProgressTopic = {},
                        onRetry = {},
                        onRetryCommentary = {},
                        onOpenAiOutput = {},
                        onStartPrepare = {},
                        onOpenStorefront = {},
                        onOpenReviewQuestion = { _, _ -> },
                        onGoToMyExams = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AnalysisTestTags.SCOPE_LEVEL_CHIP).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.EXAM_LEVEL_ROW).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_TREND).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_STABILITY).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.PROGRESS_TREND).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.QUESTION_TYPE_STATS_SECTION).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.DIFFICULTY_STATS_SECTION).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_exam_five_subjects_vi_light() {
        val model = R23TestFixtures.examFiveSubjectsMissingModel()
        captureScreen(
            name = "analysis_r23_exam_five_subjects_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn").assertExists()
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_exam_five_subjects_vi_dark() {
        val model = R23TestFixtures.examFiveSubjectsMissingModel()
        captureScreen(
            name = "analysis_r23_exam_five_subjects_vi_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.VI,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_exam_five_subjects_en_light() {
        val model = R23TestFixtures.examFiveSubjectsMissingModel()
        captureScreen(
            name = "analysis_r23_exam_five_subjects_en_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.EN,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_exam_five_subjects_en_dark() {
        val model = R23TestFixtures.examFiveSubjectsMissingModel()
        captureScreen(
            name = "analysis_r23_exam_five_subjects_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_subject_math_16_strands_vi_light() {
        val model = R23TestFixtures.subjectMathSixteenStrandsModel()
        captureScreen(
            name = "analysis_r23_subject_math_16_strands_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.FOCUS_MISSING_STRANDS_TOGGLE).assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h1800dp-xhdpi")
    fun analysis_r23_subject_math_16_strands_en_dark() {
        val model = R23TestFixtures.subjectMathSixteenStrandsModel()
        captureScreen(
            name = "analysis_r23_subject_math_16_strands_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.FOCUS_MISSING_STRANDS_TOGGLE).assertExists()
    }

    private fun preliminaryCommentaryOutput(locale: AppLocale): AiOutput<CommentaryOutput> {
        if (locale == AppLocale.VI) {
            return loadCr1Commentary("commentary-v3-preliminary.json")
        }
        return AiOutput(
            id = "f7b3712e-02d1-4799-bde1-2ec518584910",
            createdAt = OffsetDateTime.parse("2026-12-11T03:00:00Z"),
            underReview = false,
            content = CommentaryOutput(
                summary = "Preliminary commentary based on 1 attempt: you answered 9/17 correctly (53%), completed 15/17 questions, with 2 blank. Limits went well while Arithmetic Sequences had more mistakes.",
                priorities = emptyList(),
                strengths = emptyList(),
                preliminary = true,
                preliminaryNotes = listOf(
                    PreliminaryNote(
                        targetKind = "TOPIC",
                        targetName = "Arithmetic Sequences",
                        group = "LOWER",
                        focus = "Arithmetic Sequences had the lowest result in this attempt.",
                        evidence = "2/6 correct (33%), 4 wrong across 1 attempt",
                        observation = "Missed items occurred when finding the general term \\(u_n = u_1 + (n - 1)d\\).",
                        nextAction = "Review the 4 missed questions, then complete one more Mathematics practice test.",
                    ),
                    PreliminaryNote(
                        targetKind = "TOPIC",
                        targetName = "Limits",
                        group = "HIGHER",
                        focus = "Limits had the highest accuracy in this attempt.",
                        evidence = "5/6 correct (83%), 1 wrong across 1 attempt",
                        observation = "Sequence limit questions were all correct; the single mistake was on a one-sided limit.",
                        nextAction = "Keep practicing regularly and pay attention to one-sided limits.",
                    ),
                ),
                notEnoughData = NotEnoughDataNote(
                    whatIsMissing = "Need 28 more questions and 2 more attempts for an official Mathematics evaluation.",
                    recommendedNextStep = "Complete 2 more full Mathematics practice attempts.",
                ),
            ),
        )
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr3_preliminary_vi_light() {
        val model = loadAnalysis("practice-analysis-200-not-enough.json")
        val commentary = AiBlockState.Ready(preliminaryCommentaryOutput(AppLocale.VI))
        captureScreen(
            name = "analysis_cr3_preliminary_vi_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.VI,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE)
            .assertTextContains("Sơ bộ")
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_SUBTITLE)
            .assertTextContains("Dựa trên kết quả đã làm, chưa đủ dữ liệu để đánh giá chính thức.")
        composeRule.onNodeWithText("Nhận xét sơ bộ").assertExists()
        composeRule.onNodeWithText("Cấp số cộng").assertExists()
        composeRule.onNodeWithContentDescription("Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm").assertExists()
        composeRule.onNodeWithText("Giới hạn").assertExists()
        composeRule.onNodeWithContentDescription("Đúng 5/6 câu (83%), sai 1 câu, qua 1 lượt làm").assertExists()
        assertTrue(composeRule.onAllNodesWithText("Kết quả").fetchSemanticsNodes().size == 2)
        assertTrue(composeRule.onAllNodesWithText("Quan sát").fetchSemanticsNodes().size == 2)
        assertTrue(composeRule.onAllNodesWithText("Nên làm").fetchSemanticsNodes().size == 2)
        composeRule.onNodeWithText("Còn thiếu").assertExists()
        val firstNoteTop = composeRule.onNodeWithTag(AnalysisTestTags.commentaryPreliminaryNote(0))
            .getUnclippedBoundsInRoot().top
        val secondNoteTop = composeRule.onNodeWithTag(AnalysisTestTags.commentaryPreliminaryNote(1))
            .getUnclippedBoundsInRoot().top
        assertTrue(firstNoteTop < secondNoteTop)
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr3_preliminary_vi_dark() {
        val model = loadAnalysis("practice-analysis-200-not-enough.json")
        val commentary = AiBlockState.Ready(preliminaryCommentaryOutput(AppLocale.VI))
        captureScreen(
            name = "analysis_cr3_preliminary_vi_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.VI,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE)
            .assertTextContains("Sơ bộ")
        composeRule.onNodeWithText("Nhận xét sơ bộ").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr3_preliminary_en_light() {
        val model = loadAnalysis("practice-analysis-200-not-enough.json")
        val commentary = AiBlockState.Ready(preliminaryCommentaryOutput(AppLocale.EN))
        captureScreen(
            name = "analysis_cr3_preliminary_en_light",
            themeMode = ThemeMode.LIGHT,
            locale = AppLocale.EN,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE)
            .assertTextContains("Preliminary")
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_SUBTITLE)
            .assertTextContains("Based on your results so far; not enough data for a full evaluation yet.")
        composeRule.onNodeWithText("Preliminary notes").assertExists()
        composeRule.onNodeWithText("Arithmetic Sequences").assertExists()
        composeRule.onNodeWithContentDescription("2/6 correct (33%), 4 wrong across 1 attempt").assertExists()
        composeRule.onNodeWithText("Limits").assertExists()
        composeRule.onNodeWithContentDescription("5/6 correct (83%), 1 wrong across 1 attempt").assertExists()
        assertTrue(composeRule.onAllNodesWithText("Result").fetchSemanticsNodes().size == 2)
        assertTrue(composeRule.onAllNodesWithText("Observation").fetchSemanticsNodes().size == 2)
        assertTrue(composeRule.onAllNodesWithText("Next action").fetchSemanticsNodes().size == 2)
        composeRule.onNodeWithText("What is missing").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr3_preliminary_en_dark() {
        val model = loadAnalysis("practice-analysis-200-not-enough.json")
        val commentary = AiBlockState.Ready(preliminaryCommentaryOutput(AppLocale.EN))
        captureScreen(
            name = "analysis_cr3_preliminary_en_dark",
            themeMode = ThemeMode.DARK,
            locale = AppLocale.EN,
            uiState = cr1UiState(model, commentary),
        )
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE)
            .assertTextContains("Preliminary")
        composeRule.onNodeWithText("Preliminary notes").assertExists()
    }

    @Test
    @Config(qualifiers = "w412dp-h2200dp-xhdpi")
    fun analysis_cr3_standard_with_preliminary_notes_hides_badge_and_renders_after_priorities() {
        val model = loadCr1Analysis("subject-enough.json")
        val v2 = loadCr1Commentary("commentary-v2.json")
        val mixedOutput = v2.copy(
            content = v2.content.copy(
                preliminary = false,
                preliminaryNotes = listOf(
                    PreliminaryNote(
                        targetKind = "SUBJECT",
                        targetName = "Tiếng Anh",
                        group = "LOWER",
                        focus = "Kết quả bước đầu ở Tiếng Anh còn thấp.",
                        evidence = "Đúng 4/10 câu (40%), sai 6 câu, qua 1 lượt làm",
                        observation = "Sai tập trung ở phần đọc hiểu.",
                        nextAction = "Ôn lại từ vựng đọc hiểu và làm thêm 1 đề.",
                    ),
                ),
            ),
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = cr1UiState(model, AiBlockState.Ready(mixedOutput)),
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = {},
                        onSelectRange = {},
                        onSelectProgressTopic = {},
                        onRetry = {},
                        onRetryCommentary = {},
                        onOpenAiOutput = {},
                        onStartPrepare = {},
                        onOpenStorefront = {},
                        onOpenReviewQuestion = { _, _ -> },
                        onGoToMyExams = {},
                        formulaEngine = SourceBoxFormulaEngine(),
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_BADGE).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_SUBTITLE).assertDoesNotExist()
        composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_NOTES).assertExists()
        composeRule.onNodeWithText("Nhận xét sơ bộ").assertExists()
        composeRule.onNodeWithText("Tiếng Anh").assertExists()

        val priorityHeadingBottom = composeRule.onNodeWithText("Ưu tiên củng cố")
            .getUnclippedBoundsInRoot().bottom
        val preliminaryNotesTop = composeRule.onNodeWithTag(AnalysisTestTags.COMMENTARY_PRELIMINARY_NOTES)
            .getUnclippedBoundsInRoot().top
        assertTrue(preliminaryNotesTop > priorityHeadingBottom)
    }
}
