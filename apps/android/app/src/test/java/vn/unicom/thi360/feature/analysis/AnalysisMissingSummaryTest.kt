package vn.unicom.thi360.feature.analysis

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.SavedStateHandle
import java.io.File
import java.time.OffsetDateTime
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.unicom.thi360.core.network.ApiResult
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.MutableConnectivityMonitor
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.CommentaryResponse
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.preferences.AppLocale
import vn.unicom.thi360.core.preferences.AppPreferences
import vn.unicom.thi360.core.preferences.ThemeMode
import vn.unicom.thi360.core.theme.Thi360Theme
import vn.unicom.thi360.core.ui.LoadState
import vn.unicom.thi360.core.ui.LocalShellWidth
import vn.unicom.thi360.core.ui.ShellWidth
import vn.unicom.thi360.feature.ai.AiBlockState

internal object R23TestFixtures {
    const val TOAN_ID = "00000000-0000-7000-8200-000000000201"
    const val VAN_ID = "00000000-0000-7000-8200-000000000202"
    const val VATLI_ID = "00000000-0000-7000-8200-000000000203"
    const val HOA_ID = "00000000-0000-7000-8200-000000000204"
    const val SINH_ID = "00000000-0000-7000-8200-000000000205"

    private val kinds = listOf(
        AnalysisKindOption(
            code = "HSA",
            nameVi = "Đánh giá năng lực ĐHQG Hà Nội (HSA)",
            nameEn = "VNU Hanoi Competency Assessment (HSA)",
            latestFinishedAt = OffsetDateTime.parse("2026-12-10T03:00:00Z"),
        ),
    )

    private val subjects = listOf(
        AnalysisSubjectOption(TOAN_ID, "TOAN", "Toán học", "Mathematics"),
        AnalysisSubjectOption(VAN_ID, "VAN", "Ngữ văn", "Literature"),
        AnalysisSubjectOption(VATLI_ID, "VATLI", "Vật lí", "Physics"),
        AnalysisSubjectOption(HOA_ID, "HOA", "Hoá học", "Chemistry"),
        AnalysisSubjectOption(SINH_ID, "SINH", "Sinh học", "Biology"),
    )

    val mathSixteenStrands: List<AnalysisMissingStrandModel> = listOf(
        AnalysisMissingStrandModel("TOAN-S01", "Hàm số bậc hai và đồ thị", 4, 5, 1),
        AnalysisMissingStrandModel("TOAN-S02", "Đại số tổ hợp", 2, 5, 3),
        AnalysisMissingStrandModel("TOAN-S03", "Xác suất", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S04", "Hàm số lượng giác và phương trình lượng giác", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S05", "Giới hạn. Hàm số liên tục", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S06", "Các số đặc trưng đo xu thế trung tâm cho mẫu số liệu ghép nhóm", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S07", "Hàm số mũ và hàm số lôgarit", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S08", "Đạo hàm", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S09", "Đường thẳng, mặt phẳng. Quan hệ song song trong không gian", 2, 5, 3),
        AnalysisMissingStrandModel("TOAN-S10", "Quan hệ vuông góc trong không gian", 2, 5, 3),
        AnalysisMissingStrandModel("TOAN-S11", "Ứng dụng đạo hàm để khảo sát hàm số", 3, 5, 2),
        AnalysisMissingStrandModel("TOAN-S12", "Nguyên hàm, tích phân và ứng dụng", 3, 5, 2),
        AnalysisMissingStrandModel("TOAN-S13", "Một số yếu tố xác suất", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S14", "Tọa độ của véc-tơ trong không gian", 1, 5, 4),
        AnalysisMissingStrandModel("TOAN-S15", "Phương trình mặt phẳng, đường thẳng, mặt cầu trong không gian Oxyz", 3, 5, 2),
        AnalysisMissingStrandModel("TOAN-S16", "Hình nón, trụ, cầu", 1, 5, 4),
    )

    private val literatureStrands = listOf(
        AnalysisMissingStrandModel("VAN-S01", "Tiếng Việt", 2, 5, 3),
    )

    private val physicsStrands = listOf(
        AnalysisMissingStrandModel("VATLI-S01", "Vật lí nhiệt", 3, 5, 2),
        AnalysisMissingStrandModel("VATLI-S02", "Vật lí hạt nhân", 1, 5, 4),
        AnalysisMissingStrandModel("VATLI-S03", "Sóng", 2, 5, 3),
        AnalysisMissingStrandModel("VATLI-S04", "Dòng điện. Mạch điện", 3, 5, 2),
        AnalysisMissingStrandModel("VATLI-S05", "Động học", 3, 5, 2),
        AnalysisMissingStrandModel("VATLI-S06", "Động lực học", 1, 5, 4),
        AnalysisMissingStrandModel("VATLI-S07", "Công, năng lượng, công suất", 1, 5, 4),
    )

    private val chemistryStrands = listOf(
        AnalysisMissingStrandModel("HOA-S01", "Nguyên tố nhóm IA và IIA", 2, 5, 3),
        AnalysisMissingStrandModel("HOA-S02", "Đại cương về hoá học hữu cơ", 1, 5, 4),
        AnalysisMissingStrandModel("HOA-S03", "Bài tập tổng hợp chủ đề Hydrocarbon", 1, 5, 4),
    )

    private val biologyStrands = listOf(
        AnalysisMissingStrandModel("SINH-S01", "Di truyền Nhiễm sắc thể", 3, 5, 2),
        AnalysisMissingStrandModel("SINH-S02", "Quần xã sinh vật và hệ sinh thái", 2, 5, 3),
        AnalysisMissingStrandModel("SINH-S03", "Trao đổi chất và chuyển hoá năng lượng", 1, 5, 4),
        AnalysisMissingStrandModel("SINH-S04", "Phân bào", 2, 5, 3),
    )

    private fun subjectRow(
        id: String,
        code: String,
        nameVi: String,
        nameEn: String,
        sampleQuestions: Int,
        correct: Int,
        strands: List<AnalysisMissingStrandModel>,
        sampleAttempts: Int = 1,
        attemptCount: Int = 1,
        coverageUnknown: Boolean = false,
    ): AnalysisSubjectRowModel {
        val missingQ = (45 - sampleQuestions).coerceAtLeast(0)
        val missingA = (3 - sampleAttempts).coerceAtLeast(0)
        return AnalysisSubjectRowModel(
            subjectItemId = id,
            subjectCode = code,
            subjectNameVi = nameVi,
            subjectNameEn = nameEn,
            mandatory = true,
            practiceStatus = AnalysisPracticeStatus.NOT_ENOUGH_SAMPLE,
            attemptCount = attemptCount,
            countableCount = sampleQuestions,
            answeredCount = sampleQuestions,
            correctCount = correct,
            partialCount = 0,
            wrongCount = (sampleQuestions - correct).coerceAtLeast(0),
            blankCount = 0,
            completionRate = if (sampleQuestions > 0) 1.0 else 0.0,
            accuracyRate = if (sampleQuestions > 0) correct.toDouble() / sampleQuestions else null,
            sampleQuestionCount = sampleQuestions,
            sampleAttemptCount = sampleAttempts,
            label = AnalysisLabelModel(
                code = AnalysisLabelCode.NOT_ENOUGH,
                sampleQuestions = sampleQuestions,
                requiredQuestions = 45,
                sampleAttempts = sampleAttempts,
                requiredAttempts = 3,
                missingQuestions = missingQ,
                missingAttempts = missingA,
                missingStrands = strands,
                coverageUnknown = coverageUnknown,
            ),
            level = AnalysisLevelViewModel(code = AnalysisCompetencyLevelCode.NOT_ENOUGH),
            practicePlan = AnalysisPracticePlanModel(
                kind = AnalysisPracticePlanKind.FILL_GAP,
                missingQuestions = missingQ.takeIf { it > 0 },
                missingAttempts = missingA.takeIf { it > 0 },
                missingStrands = strands.map { AnalysisMissingStrandRefModel(it.strandKey, it.name, it.missingCount) },
                coverageUnknown = coverageUnknown,
            ),
        )
    }

    fun examFiveSubjectsMissingModel(range: AnalysisRange = AnalysisRange.D90): AnalysisModel {
        val rows = listOf(
            subjectRow(TOAN_ID, "TOAN", "Toán học", "Mathematics", 40, 26, mathSixteenStrands),
            subjectRow(VAN_ID, "VAN", "Ngữ văn", "Literature", 20, 12, literatureStrands),
            subjectRow(VATLI_ID, "VATLI", "Vật lí", "Physics", 14, 8, physicsStrands),
            subjectRow(HOA_ID, "HOA", "Hoá học", "Chemistry", 13, 7, chemistryStrands),
            subjectRow(SINH_ID, "SINH", "Sinh học", "Biology", 13, 8, biologyStrands),
        )
        return AnalysisModel(
            analysisRunId = "01a25f00-r230-7000-8000-000000000001",
            ruleVersion = 2,
            computedAt = OffsetDateTime.parse("2026-12-10T03:00:00Z"),
            selectedKindCode = "HSA",
            selectedSubjectItemId = null,
            selectedRange = range,
            availableKinds = kinds,
            availableSubjects = subjects,
            summary = AnalysisSummaryModel(
                attemptCount = 1,
                countableCount = 100,
                answeredCount = 100,
                correctCount = 61,
                partialCount = 0,
                wrongCount = 39,
                blankCount = 0,
                completionRate = 1.0,
                accuracyRate = 0.61,
            ),
            scopeLabel = null,
            crossSubjectPriorityEnabled = false,
            focusItems = emptyList(),
            strengthItems = emptyList(),
            progress = emptyList(),
            fullExamScores = emptyList(),
            subjectStats = rows,
            topicStats = emptyList(),
            notices = listOf(AnalysisNoticeModel.NotEnoughData(eligibleSubjectCount = 0)),
            examLevel = AnalysisExamLevelModel(
                level = AnalysisLevelViewModel(code = AnalysisCompetencyLevelCode.NOT_ENOUGH),
                missingSubjects = rows.map {
                    AnalysisMissingSubjectModel(
                        subjectItemId = it.subjectItemId,
                        code = it.subjectCode,
                        nameVi = it.subjectNameVi,
                        nameEn = it.subjectNameEn,
                        reason = AnalysisMissingSubjectReason.NOT_ENOUGH,
                    )
                },
            ),
            stability = AnalysisStabilityModel(code = AnalysisStabilityCode.NOT_ENOUGH, attemptCount = 1),
            trend = AnalysisTrendModel(code = AnalysisTrendCode.NOT_ENOUGH, attemptCount = 1),
        )
    }

    fun subjectMathSixteenStrandsModel(range: AnalysisRange = AnalysisRange.D90): AnalysisModel {
        val mathRow = subjectRow(TOAN_ID, "TOAN", "Toán học", "Mathematics", 40, 26, mathSixteenStrands)
        return AnalysisModel(
            analysisRunId = "01a25f00-r230-7000-8000-000000000002",
            ruleVersion = 2,
            computedAt = OffsetDateTime.parse("2026-12-10T03:00:00Z"),
            selectedKindCode = "HSA",
            selectedSubjectItemId = TOAN_ID,
            selectedRange = range,
            availableKinds = kinds,
            availableSubjects = subjects,
            summary = AnalysisSummaryModel(
                attemptCount = 1,
                countableCount = 40,
                answeredCount = 40,
                correctCount = 26,
                partialCount = 0,
                wrongCount = 14,
                blankCount = 0,
                completionRate = 1.0,
                accuracyRate = 0.65,
            ),
            scopeLabel = mathRow.label,
            crossSubjectPriorityEnabled = false,
            focusItems = emptyList(),
            strengthItems = emptyList(),
            progress = emptyList(),
            fullExamScores = emptyList(),
            subjectStats = listOf(mathRow),
            topicStats = emptyList(),
            notices = listOf(AnalysisNoticeModel.NotEnoughData(eligibleSubjectCount = 0)),
            level = AnalysisLevelViewModel(code = AnalysisCompetencyLevelCode.NOT_ENOUGH),
            stability = AnalysisStabilityModel(code = AnalysisStabilityCode.NOT_ENOUGH, attemptCount = 1),
            trend = AnalysisTrendModel(code = AnalysisTrendCode.NOT_ENOUGH, attemptCount = 1),
            practicePlan = mathRow.practicePlan,
        )
    }

    fun examOnlyStrandMissingModel(): AnalysisModel {
        val geometryStrand = listOf(AnalysisMissingStrandModel("GEO", "Hình học", 3, 5, 2))
        val mathRow = subjectRow(
            id = TOAN_ID,
            code = "TOAN",
            nameVi = "Toán học",
            nameEn = "Mathematics",
            sampleQuestions = 45,
            correct = 30,
            strands = geometryStrand,
            sampleAttempts = 3,
            attemptCount = 3,
        )
        return examFiveSubjectsMissingModel().copy(
            subjectStats = listOf(mathRow),
            summary = AnalysisSummaryModel(3, 45, 45, 30, 0, 15, 0, 1.0, 30.0 / 45.0),
        )
    }

    fun subjectCoverageUnknownModel(missingQuestions: Int, missingAttempts: Int): AnalysisModel {
        val sampleQ = 45 - missingQuestions
        val sampleA = 3 - missingAttempts
        val label = AnalysisLabelModel(
            code = AnalysisLabelCode.NOT_ENOUGH,
            sampleQuestions = sampleQ,
            requiredQuestions = 45,
            sampleAttempts = sampleA,
            requiredAttempts = 3,
            missingQuestions = missingQuestions,
            missingAttempts = missingAttempts,
            missingStrands = emptyList(),
            coverageUnknown = true,
        )
        return subjectMathSixteenStrandsModel().copy(
            scopeLabel = label,
            subjectStats = listOf(
                subjectRow(
                    id = TOAN_ID,
                    code = "TOAN",
                    nameVi = "Toán học",
                    nameEn = "Mathematics",
                    sampleQuestions = sampleQ,
                    correct = sampleQ / 2,
                    strands = emptyList(),
                    sampleAttempts = sampleA,
                    attemptCount = sampleA.coerceAtLeast(1),
                    coverageUnknown = true,
                ),
            ),
            practicePlan = AnalysisPracticePlanModel(
                kind = AnalysisPracticePlanKind.FILL_GAP,
                missingQuestions = missingQuestions.takeIf { it > 0 },
                missingAttempts = missingAttempts.takeIf { it > 0 },
                coverageUnknown = true,
            ),
        )
    }

    fun examZeroSampleSubjectModel(): AnalysisModel {
        val zeroRow = subjectRow(
            id = TOAN_ID,
            code = "TOAN",
            nameVi = "Toán học",
            nameEn = "Mathematics",
            sampleQuestions = 0,
            correct = 0,
            strands = emptyList(),
            sampleAttempts = 0,
            attemptCount = 1,
        )
        return examFiveSubjectsMissingModel().copy(
            subjectStats = listOf(zeroRow),
            summary = AnalysisSummaryModel(1, 45, 0, 0, 0, 0, 45, 0.0, null),
        )
    }

    fun subjectPluralCaseModel(
        sampleAttempts: Int,
        missingQuestions: Int,
        missingAttempts: Int,
        strandCount: Int,
    ): AnalysisModel {
        val strands = (1..strandCount).map { idx ->
            AnalysisMissingStrandModel("S$idx", "Geometry $idx", 3, 5, 2)
        }
        val label = AnalysisLabelModel(
            code = AnalysisLabelCode.NOT_ENOUGH,
            sampleQuestions = 45 - missingQuestions,
            requiredQuestions = 45,
            sampleAttempts = sampleAttempts,
            requiredAttempts = 3,
            missingQuestions = missingQuestions,
            missingAttempts = missingAttempts,
            missingStrands = strands,
            coverageUnknown = false,
        )
        return subjectMathSixteenStrandsModel().copy(
            scopeLabel = label,
            subjectStats = emptyList(),
            practicePlan = null,
        )
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h2400dp-xhdpi")
class AnalysisMissingSummaryTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadCr1Analysis(name: String): AnalysisModel {
        val contractsDir = checkNotNull(ContractFixtureLoader.openApiSpecFile().parentFile?.parentFile)
        val raw = File(contractsDir, "fixtures/cr1/$name").readText(Charsets.UTF_8)
        return AnalysisMapper.map(
            Serializer.kotlinxSerializationJson.decodeFromString(PracticeAnalysisResponse.serializer(), raw),
        )
    }

    private fun renderAnalysis(
        model: AnalysisModel,
        locale: AppLocale = AppLocale.VI,
        themeMode: ThemeMode = ThemeMode.LIGHT,
        onSelectSubject: (String?) -> Unit = {},
    ) {
        val uiState = AnalysisUiState(
            filter = AnalysisFilter(
                kindCode = model.selectedKindCode,
                subjectItemId = model.selectedSubjectItemId,
                range = model.selectedRange,
            ),
            loadState = LoadState.Loaded(model),
            commentaryState = AiBlockState.Hidden,
        )
        composeRule.setContent {
            Thi360Theme(preferences = AppPreferences(locale = locale, themeMode = themeMode)) {
                CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                    AnalysisScreen(
                        uiState = uiState,
                        showCompactBrandHeader = true,
                        onSelectHistoryTab = {},
                        onSelectKind = {},
                        onSelectSubject = onSelectSubject,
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
    }

    @Test
    fun ac102_examScopeFiveSubjectsShowsCompactRowsHidesStrandNamesAndClicksToSubject() {
        val selectedSubjects = mutableListOf<String?>()
        val model = R23TestFixtures.examFiveSubjectsMissingModel(range = AnalysisRange.D30)
        renderAnalysis(model = model, locale = AppLocale.VI, onSelectSubject = { selectedSubjects.add(it) })

        composeRule.onNodeWithText("Cần làm thêm trước khi hệ thống chọn được phần cần ôn").assertExists()

        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID))
            .assertTextContains("40/45 câu · 1 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 5 câu mới · 2 lượt làm · 16 mạch chưa đủ", substring = true)
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.VAN_ID))
            .assertTextContains("20/45 câu · 1 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 25 câu mới · 2 lượt làm · 1 mạch chưa đủ", substring = true)
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.VATLI_ID))
            .assertTextContains("14/45 câu · 1 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 31 câu mới · 2 lượt làm · 7 mạch chưa đủ", substring = true)
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.HOA_ID))
            .assertTextContains("13/45 câu · 1 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 32 câu mới · 2 lượt làm · 3 mạch chưa đủ", substring = true)
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.SINH_ID))
            .assertTextContains("13/45 câu · 1 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 32 câu mới · 2 lượt làm · 4 mạch chưa đủ", substring = true)

        composeRule.onNodeWithText("Hàm số bậc hai và đồ thị", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Tiếng Việt", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Vật lí nhiệt", substring = true).assertDoesNotExist()

        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)).performClick()
        assertEquals(listOf(R23TestFixtures.TOAN_ID), selectedSubjects)
    }

    @Test
    fun ac102_clickingMissingSubjectRowPreservesExamKindAndRangeInViewModel() {
        val examDto = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-analysis-200-not-enough.json"),
        )
        val subjectDto = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            ContractFixtureLoader.readApiFixture("practice-analysis-200-subject.json"),
        )
        val recordedRequests = mutableListOf<Triple<String?, UUID?, String?>>()
        val gateway = object : AnalysisGateway {
            override suspend fun getPracticeAnalysis(
                kind: String?,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<PracticeAnalysisResponse> {
                recordedRequests.add(Triple(kind, subjectItemId, range))
                val base = if (subjectItemId != null) subjectDto else examDto
                val filters = base.filters
                val patched = base.copy(
                    filters = filters?.copy(
                        selectedKindCode = kind ?: filters.selectedKindCode,
                        selectedSubjectItemId = subjectItemId,
                        selectedRange = range ?: filters.selectedRange,
                    ),
                )
                return ApiResult.Success(patched)
            }

            override suspend fun getCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> = ApiResult.Success(
                Serializer.kotlinxSerializationJson.decodeFromString(
                    CommentaryResponse.serializer(),
                    """{"fingerprint":"fp-r23","locale":"vi","state":{"kind":"Hidden"}}""",
                ),
            )

            override suspend fun requestCommentary(
                kind: String,
                subjectItemId: UUID?,
                range: String?,
            ): ApiResult<CommentaryResponse> = getCommentary(kind, subjectItemId, range)

            override suspend fun recordAiOutputView(outputId: UUID): ApiResult<Unit> = ApiResult.Success(Unit)
        }
        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val vm = AnalysisViewModel(
            savedStateHandle = SavedStateHandle(),
            repository = AnalysisRepository(gateway),
            connectivityMonitor = MutableConnectivityMonitor(initialOnline = true),
            scope = vmScope,
            initialKindCode = "HSA",
            initialRange = AnalysisRange.D30,
        )
        try {
            vm.onAppear()
            composeRule.setContent {
                val uiState by vm.state.collectAsState()
                Thi360Theme(preferences = AppPreferences(locale = AppLocale.VI, themeMode = ThemeMode.LIGHT)) {
                    CompositionLocalProvider(LocalShellWidth provides ShellWidth.Narrow) {
                        AnalysisScreen(
                            uiState = uiState,
                            showCompactBrandHeader = true,
                            onSelectHistoryTab = {},
                            onSelectKind = vm::selectKind,
                            onSelectSubject = vm::selectSubject,
                            onSelectRange = vm::selectRange,
                            onSelectProgressTopic = vm::selectProgressTopic,
                            onRetry = vm::retry,
                            onRetryCommentary = vm::retryCommentary,
                            onOpenAiOutput = {},
                            onStartPrepare = {},
                            onOpenStorefront = {},
                            onOpenReviewQuestion = { _, _ -> },
                            onGoToMyExams = {},
                        )
                    }
                }
            }
            composeRule.waitUntil(5_000L) {
                composeRule.onAllNodes(hasTestTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID)).performClick()
            composeRule.waitUntil(5_000L) { recordedRequests.size >= 2 }

            assertEquals("HSA", vm.state.value.filter.kindCode)
            assertEquals(R23TestFixtures.TOAN_ID, vm.state.value.filter.subjectItemId)
            assertEquals(AnalysisRange.D30, vm.state.value.filter.range)
            assertEquals(
                Triple("HSA", UUID.fromString(R23TestFixtures.TOAN_ID), "D30"),
                recordedRequests.last(),
            )
        } finally {
            vm.close()
            vmScope.cancel()
        }
    }

    @Test
    fun buildMissingSummaryCoversBranchesAndStableStrandSorting() {
        assertNull(buildMissingSummary(null))
        assertNull(buildMissingSummary(AnalysisLabelModel(code = AnalysisLabelCode.NEUTRAL)))

        val mathLabel = R23TestFixtures.subjectMathSixteenStrandsModel().scopeLabel!!
        val mathSummary = buildMissingSummary(mathLabel)!!
        assertEquals(40, mathSummary.sampleQuestions)
        assertEquals(45, mathSummary.requiredQuestions)
        assertEquals(1, mathSummary.sampleAttempts)
        assertEquals(
            listOf(
                MissingNeedPart.Questions(5),
                MissingNeedPart.Attempts(2),
                MissingNeedPart.Strands(16),
            ),
            mathSummary.needParts,
        )
        assertFalse(mathSummary.strandsExpandedByDefault)
        assertEquals("TOAN-S03", mathSummary.sortedStrands.first().strandKey)
        assertEquals("TOAN-S04", mathSummary.sortedStrands[1].strandKey)
        assertEquals("TOAN-S01", mathSummary.sortedStrands.last().strandKey)

        val strandOnly = buildMissingSummary(
            AnalysisLabelModel(
                code = AnalysisLabelCode.NOT_ENOUGH,
                sampleQuestions = 45,
                requiredQuestions = 45,
                sampleAttempts = 3,
                missingStrands = listOf(AnalysisMissingStrandModel("GEO", "Hình học", 3, 5, 2)),
            ),
        )!!
        assertEquals(listOf(MissingNeedPart.Strands(1)), strandOnly.needParts)
        assertTrue(strandOnly.strandsExpandedByDefault)

        val coverageOnly = buildMissingSummary(
            AnalysisLabelModel(
                code = AnalysisLabelCode.NOT_ENOUGH,
                sampleQuestions = 45,
                requiredQuestions = 45,
                sampleAttempts = 3,
                coverageUnknown = true,
            ),
        )!!
        assertEquals(listOf(MissingNeedPart.CoverageUnknown), coverageOnly.needParts)
        assertFalse(coverageOnly.strandsExpandedByDefault)

        val coverageWithGap = buildMissingSummary(
            AnalysisLabelModel(
                code = AnalysisLabelCode.NOT_ENOUGH,
                sampleQuestions = 5,
                requiredQuestions = 45,
                sampleAttempts = 1,
                missingQuestions = 40,
                missingAttempts = 2,
                coverageUnknown = true,
            ),
        )!!
        assertEquals(
            listOf(MissingNeedPart.Questions(40), MissingNeedPart.Attempts(2)),
            coverageWithGap.needParts,
        )
    }

    @Test
    fun ac102_examScopeOnlyStrandMissingShowsCountWithoutStrandName() {
        renderAnalysis(model = R23TestFixtures.examOnlyStrandMissingModel(), locale = AppLocale.VI)

        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("45/45 câu · 3 lượt làm", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("1 mạch chưa đủ", substring = true)).assertExists()
        composeRule.onNodeWithText("Hình học", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac103_subjectScopeWithQuestionGapCollapsesStrandsAndSortsDescendingOnExpand() {
        renderAnalysis(model = R23TestFixtures.subjectMathSixteenStrandsModel(), locale = AppLocale.VI)

        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("40/45 câu · 1 lượt làm", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("5 câu mới · 2 lượt làm · 16 mạch chưa đủ", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("Xem 16 mạch chưa đủ")).assertExists()

        composeRule.onNodeWithText("Xác suất: 1/5 câu, cần thêm 4").assertDoesNotExist()
        composeRule.onNodeWithText("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1").assertDoesNotExist()
        composeRule.onNodeWithText("Luyện tiếp:", substring = true).assertDoesNotExist()

        composeRule.onNode(focusAncestor and hasText("Xem 16 mạch chưa đủ")).performClick()
        composeRule.waitForIdle()

        val tie1 = composeRule.onNodeWithText("Xác suất: 1/5 câu, cần thêm 4")
        val tie2 = composeRule.onNodeWithText("Hàm số lượng giác và phương trình lượng giác: 1/5 câu, cần thêm 4")
        val missing2 = composeRule.onNodeWithText("Ứng dụng đạo hàm để khảo sát hàm số: 3/5 câu, cần thêm 2")
        val missing1 = composeRule.onNodeWithText("Hàm số bậc hai và đồ thị: 4/5 câu, cần thêm 1")

        tie1.assertExists()
        tie2.assertExists()
        missing2.assertExists()
        missing1.assertExists()

        val yTie1 = tie1.fetchSemanticsNode().boundsInRoot.top
        val yTie2 = tie2.fetchSemanticsNode().boundsInRoot.top
        val yMissing2 = missing2.fetchSemanticsNode().boundsInRoot.top
        val yMissing1 = missing1.fetchSemanticsNode().boundsInRoot.top

        assertTrue("Equal missingCount must keep API order", yTie1 < yTie2)
        assertTrue("Missing 4 must precede missing 2", yTie2 < yMissing2)
        assertTrue("Missing 2 must precede missing 1", yMissing2 < yMissing1)
    }

    @Test
    fun ac103_subjectScopeOnlyStrandMissingStartsExpandedWithoutFillGapLine() {
        val model = loadCr1Analysis("subject-missing-strand.json")
        renderAnalysis(model = model, locale = AppLocale.VI)

        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("45/45 câu · 3 lượt làm", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("1 mạch chưa đủ", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("Hình học: 3/5 câu, cần thêm 2")).assertExists()
        composeRule.onNodeWithText("Luyện tiếp:", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac104_coverageUnknownBranchOrderAndZeroHaveValues() {
        renderAnalysis(
            model = R23TestFixtures.subjectCoverageUnknownModel(missingQuestions = 0, missingAttempts = 0),
            locale = AppLocale.VI,
        )
        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("45/45 câu · 3 lượt làm", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("chưa xác định được độ phủ", substring = true)).assertExists()
        composeRule.onNodeWithText("câu mới", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac104_coverageUnknownWithQuestionGapOmitsCoveragePhrase() {
        renderAnalysis(
            model = R23TestFixtures.subjectCoverageUnknownModel(missingQuestions = 40, missingAttempts = 2),
            locale = AppLocale.VI,
        )
        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("5/45 câu · 1 lượt làm", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("40 câu mới · 2 lượt làm", substring = true)).assertExists()
        composeRule.onNodeWithText("độ phủ", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac104_zeroHaveValuesPreservedAndZeroNeedPartsOmitted() {
        renderAnalysis(model = R23TestFixtures.examZeroSampleSubjectModel(), locale = AppLocale.VI)
        composeRule.onNodeWithTag(AnalysisTestTags.focusMissingSubjectRow(R23TestFixtures.TOAN_ID))
            .assertTextContains("0/45 câu · 0 lượt làm", substring = true)
            .assertTextContains("Cần thêm: 45 câu mới · 3 lượt làm", substring = true)
        composeRule.onNodeWithText("0 câu mới", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("0 mạch chưa đủ", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Cần thêm: 0", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac105_statsSectionUsesCompactSummaryAndKeepsPracticePlanOnNeedsWork() {
        val topicMissing = loadCr1Analysis("subject-enough-topic-missing.json")
        renderAnalysis(model = topicMissing, locale = AppLocale.VI)

        composeRule.onNodeWithText("Luyện tiếp: 10 câu").assertExists()

        composeRule.onNodeWithTag(AnalysisTestTags.LIST)
            .performScrollToNode(hasTestTag(AnalysisTestTags.STATS_SECTION))
        val statsAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.STATS_SECTION))
        composeRule.onNode(statsAncestor and hasText("18/25 câu · 2 lượt làm", substring = true)).assertExists()
        composeRule.onNode(statsAncestor and hasText("7 câu mới", substring = true)).assertExists()
        composeRule.onNodeWithText("Luyện tiếp: thêm", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Chưa đủ độ phủ để đánh giá cả môn", substring = true).assertDoesNotExist()
    }

    @Test
    fun ac105a_englishSingularAndPluralForValuesOneAndTwo() {
        renderAnalysis(
            model = R23TestFixtures.subjectPluralCaseModel(
                sampleAttempts = 1,
                missingQuestions = 1,
                missingAttempts = 1,
                strandCount = 1,
            ),
            locale = AppLocale.EN,
        )
        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("44/45 questions · 1 attempt", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("1 new question · 1 attempt · 1 strand short", substring = true))
            .assertExists()
        composeRule.onNode(focusAncestor and hasText("Show 1 short strand")).assertExists()
        composeRule.onNode(focusAncestor and hasText("Show 1 short strand")).performClick()
        composeRule.waitForIdle()
        composeRule.onNode(focusAncestor and hasText("Geometry 1: 3/5 questions, 2 more")).assertExists()
    }

    @Test
    fun ac105a_englishPluralForValueTwo() {
        renderAnalysis(
            model = R23TestFixtures.subjectPluralCaseModel(
                sampleAttempts = 2,
                missingQuestions = 2,
                missingAttempts = 2,
                strandCount = 2,
            ),
            locale = AppLocale.EN,
        )
        val focusAncestor = hasAnyAncestor(hasTestTag(AnalysisTestTags.FOCUS_SECTION))
        composeRule.onNode(focusAncestor and hasText("43/45 questions · 2 attempts", substring = true)).assertExists()
        composeRule.onNode(focusAncestor and hasText("2 new questions · 2 attempts · 2 strands short", substring = true))
            .assertExists()
        composeRule.onNode(focusAncestor and hasText("Show 2 short strands")).assertExists()
        assertTrue(
            composeRule.onAllNodesWithText("43/45 questions · 2 attempts", substring = true)
                .fetchSemanticsNodes().isNotEmpty(),
        )
    }
}
