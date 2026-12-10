package vn.unicom.thi360.feature.analysis

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisBasisItem
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisDifficultyStat
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisExamLevel
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisFocusItem
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisFullScore
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisKindOption
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisLabel
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisLevelView
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisMilestone
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisMissingStrandRef
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisMissingSubject
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisNotice
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisPracticePlan
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisProgressPoint
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisQuestionTypeStat
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisStability
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisStrengthItem
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisSubjectOption
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisSubjectRow
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisSuggestions
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisSummary
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisTopicRow
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisTrend
import vn.unicom.thi360.core.preferences.AppLocale

object AnalysisMapper {
    private val HO_CHI_MINH_ZONE: ZoneId = ZoneId.of("Asia/Ho_Chi_Minh")
    private val SHORT_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM", Locale.US)
    private val FULL_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.US)

    fun map(response: PracticeAnalysisResponse): AnalysisModel {
        val filters = response.filters
        val selectedKindCode = filters?.selectedKindCode?.trim()?.takeIf { it.isNotEmpty() }
        val selectedSubjectItemId = filters?.selectedSubjectItemId?.toString()
        val selectedRange = AnalysisRange.fromWire(filters?.selectedRange)

        return AnalysisModel(
            analysisRunId = response.analysisRunId?.toString(),
            ruleVersion = response.ruleVersion ?: 1,
            computedAt = response.computedAt,
            selectedKindCode = selectedKindCode,
            selectedSubjectItemId = selectedSubjectItemId,
            selectedRange = selectedRange,
            availableKinds = filters?.availableKinds.orEmpty().mapNotNull(::mapKindOption),
            availableSubjects = filters?.availableSubjects.orEmpty().mapNotNull(::mapSubjectOption),
            summary = mapSummary(response.summary),
            scopeLabel = response.scopeLabel?.let(::mapLabel),
            crossSubjectPriorityEnabled = response.crossSubjectPriorityEnabled == true,
            focusItems = response.focusItems.orEmpty().map(::mapFocusItem),
            strengthItems = response.strengthItems.orEmpty().map(::mapStrengthItem),
            progress = response.progress.orEmpty().mapNotNull(::mapProgressPoint),
            fullExamScores = response.fullExamScores.orEmpty().mapNotNull(::mapFullScore),
            subjectStats = response.subjectStats.orEmpty().mapNotNull(::mapSubjectRow),
            topicStats = response.topicStats.orEmpty().mapNotNull(::mapTopicRow),
            notices = response.notices.orEmpty().mapNotNull(::mapNotice),
            level = mapLevelView(response.level),
            examLevel = mapExamLevel(response.examLevel),
            questionTypeStats = response.questionTypeStats.orEmpty().mapNotNull(::mapQuestionTypeStat),
            difficultyStats = response.difficultyStats.orEmpty().mapNotNull(::mapDifficultyStat),
            stability = mapStability(response.stability),
            trend = mapTrend(response.trend),
            practicePlan = mapPracticePlan(response.practicePlan),
        )
    }

    fun pickLocalized(nameVi: String?, nameEn: String?, fallback: String, locale: AppLocale): String {
        val preferred = if (locale == AppLocale.EN) nameEn else nameVi
        val alternate = if (locale == AppLocale.EN) nameVi else nameEn
        return preferred?.trim()?.takeIf { it.isNotEmpty() }
            ?: alternate?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallback
    }

    fun formatPercent(rate: Double?, locale: AppLocale): String {
        if (rate == null || rate.isNaN() || rate.isInfinite()) return "—"
        val percent = BigDecimal.valueOf(rate * 100.0).setScale(1, RoundingMode.HALF_UP)
        val normalized = if (percent.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else percent
        return "${formatDecimal(normalized, locale)}%"
    }

    fun formatWholePercent(rate: Double?): String {
        val rounded = formatWholePercentNumber(rate) ?: return "—"
        return "$rounded%"
    }

    fun formatWholePercentNumber(rate: Double?): String? {
        if (rate == null || rate.isNaN() || rate.isInfinite()) return null
        val percent = BigDecimal.valueOf(rate * 100.0).setScale(0, RoundingMode.HALF_UP)
        val normalized = if (percent.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else percent
        return normalized.toPlainString()
    }

    fun formatPoints(value: Double?, locale: AppLocale): String {
        if (value == null || value.isNaN() || value.isInfinite()) return "—"
        val rounded = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP)
        val normalized = if (rounded.compareTo(BigDecimal.ZERO) == 0) BigDecimal.ZERO else rounded
        return formatDecimal(normalized, locale)
    }

    fun formatSignedPoints(value: Double?, locale: AppLocale): String {
        if (value == null || value.isNaN() || value.isInfinite()) return "—"
        val rounded = BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP)
        val cmp = rounded.compareTo(BigDecimal.ZERO)
        if (cmp == 0) return "0"
        val magnitude = formatDecimal(BigDecimal.valueOf(abs(rounded.toDouble())).setScale(1, RoundingMode.HALF_UP), locale)
        return if (cmp > 0) "+$magnitude" else "−$magnitude"
    }

    private fun formatDecimal(value: BigDecimal, locale: AppLocale): String {
        val symbols = DecimalFormatSymbols(Locale.US).apply {
            if (locale == AppLocale.VI) {
                decimalSeparator = ','
                groupingSeparator = '.'
            } else {
                decimalSeparator = '.'
                groupingSeparator = ','
            }
        }
        val formatter = DecimalFormat("#,##0.#", symbols).apply {
            roundingMode = RoundingMode.HALF_UP
        }
        return formatter.format(value)
    }

    fun formatShortDate(timestamp: OffsetDateTime?): String {
        val instant = timestamp?.toInstant() ?: return "—"
        return SHORT_DATE_FORMATTER.format(instant.atZone(HO_CHI_MINH_ZONE))
    }

    fun formatFullDate(timestamp: OffsetDateTime?): String {
        val instant = timestamp?.toInstant() ?: return "—"
        return FULL_DATE_FORMATTER.format(instant.atZone(HO_CHI_MINH_ZONE))
    }

    private fun mapKindOption(dto: PracticeAnalysisKindOption): AnalysisKindOption? {
        val code = dto.code?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return AnalysisKindOption(
            code = code,
            nameVi = dto.nameVi?.trim().orEmpty().ifEmpty { code },
            nameEn = dto.nameEn?.trim().orEmpty().ifEmpty { dto.nameVi?.trim().orEmpty().ifEmpty { code } },
            latestFinishedAt = dto.latestFinishedAt,
        )
    }

    private fun mapSubjectOption(dto: PracticeAnalysisSubjectOption): AnalysisSubjectOption? {
        val id = dto.subjectItemId?.toString() ?: return null
        val code = dto.code?.trim().orEmpty()
        return AnalysisSubjectOption(
            subjectItemId = id,
            code = code,
            nameVi = dto.nameVi?.trim().orEmpty().ifEmpty { code },
            nameEn = dto.nameEn?.trim().orEmpty().ifEmpty { dto.nameVi?.trim().orEmpty().ifEmpty { code } },
        )
    }

    private fun mapSummary(dto: PracticeAnalysisSummary?): AnalysisSummaryModel = AnalysisSummaryModel(
        attemptCount = dto?.attemptCount ?: 0,
        countableCount = dto?.countableCount ?: 0,
        answeredCount = dto?.answeredCount ?: 0,
        correctCount = dto?.correctCount ?: 0,
        partialCount = dto?.partialCount ?: 0,
        wrongCount = dto?.wrongCount ?: 0,
        blankCount = dto?.blankCount ?: 0,
        completionRate = dto?.completionRate,
        accuracyRate = dto?.accuracyRate,
    )

    private fun mapLabel(dto: PracticeAnalysisLabel?): AnalysisLabelModel = AnalysisLabelModel(
        code = AnalysisLabelCode.fromWire(dto?.code),
        sampleQuestions = dto?.sampleQuestions ?: 0,
        requiredQuestions = dto?.requiredQuestions ?: 0,
        sampleAttempts = dto?.sampleAttempts ?: 0,
        requiredAttempts = dto?.requiredAttempts ?: 0,
        missingQuestions = dto?.missingQuestions ?: 0,
        missingAttempts = dto?.missingAttempts ?: 0,
        missingStrands = dto?.missingStrands.orEmpty().map { strand ->
            AnalysisMissingStrandModel(
                strandKey = strand.strandKey.orEmpty(),
                name = strand.name.orEmpty(),
                actualCount = strand.actualCount ?: 0,
                requiredCount = strand.requiredCount ?: 0,
                missingCount = strand.missingCount ?: 0,
            )
        },
        coverageUnknown = dto?.coverageUnknown == true,
        wilsonLower = dto?.wilsonLower,
        wilsonUpper = dto?.wilsonUpper,
    )

    private fun mapBasisItem(dto: PracticeAnalysisBasisItem): AnalysisBasisItemModel? {
        val itemId = dto.itemId?.toString() ?: return null
        val attemptId = dto.attemptId?.toString() ?: return null
        return AnalysisBasisItemModel(
            itemId = itemId,
            attemptId = attemptId,
            questionId = dto.questionId?.toString().orEmpty(),
            outcome = AnalysisBasisOutcome.fromWire(dto.outcome),
            answeredAt = dto.answeredAt,
            leafNamesVi = dto.leafNamesVi.orEmpty().filter { it.isNotBlank() },
            leafNamesEn = dto.leafNamesEn.orEmpty().filter { it.isNotBlank() },
        )
    }

    private fun mapSuggestions(dto: PracticeAnalysisSuggestions?): AnalysisSuggestionsModel {
        if (dto?.kind == PracticeAnalysisSuggestions.Kind.EXAMS) {
            val mapped = dto.items.orEmpty().mapNotNull { item ->
                val entitlementId = item.entitlementId?.toString() ?: return@mapNotNull null
                val examId = item.examId?.toString().orEmpty()
                val title = item.title?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                AnalysisSuggestionExamModel(
                    entitlementId = entitlementId,
                    examId = examId,
                    title = title,
                    scope = AnalysisSuggestionScope.fromWire(item.scope?.value),
                    remainingAttempts = item.remainingAttempts ?: 0,
                    expiresAt = item.expiresAt,
                    attemptsTaken = item.attemptsTaken ?: 0,
                )
            }
            if (mapped.isNotEmpty()) {
                return AnalysisSuggestionsModel.Exams(mapped)
            }
        }
        return AnalysisSuggestionsModel.Storefront(dto?.storefrontKind?.trim()?.takeIf { it.isNotEmpty() })
    }

    private fun mapFocusItem(dto: PracticeAnalysisFocusItem): AnalysisFocusItemModel = AnalysisFocusItemModel(
        kind = AnalysisFocusKind.fromWire(dto.kind),
        subjectItemId = dto.subjectItemId?.toString(),
        subjectCode = dto.subjectCode?.trim()?.takeIf { it.isNotEmpty() },
        subjectNameVi = dto.subjectNameVi?.trim().orEmpty().ifEmpty { dto.subjectCode.orEmpty() },
        subjectNameEn = dto.subjectNameEn?.trim().orEmpty()
            .ifEmpty { dto.subjectNameVi?.trim().orEmpty().ifEmpty { dto.subjectCode.orEmpty() } },
        subjectLabelCode = dto.subjectLabelCode?.let(AnalysisLabelCode::fromWire),
        topicItemId = dto.topicItemId?.toString(),
        topicCode = dto.topicCode?.trim()?.takeIf { it.isNotEmpty() },
        topicNameVi = dto.topicNameVi?.trim()?.takeIf { it.isNotEmpty() },
        topicNameEn = dto.topicNameEn?.trim()?.takeIf { it.isNotEmpty() },
        label = mapLabel(dto.label),
        sampleQuestionCount = dto.sampleQuestionCount ?: 0,
        sampleAttemptCount = dto.sampleAttemptCount ?: 0,
        correctCount = dto.correctCount ?: 0,
        partialCount = dto.partialCount ?: 0,
        wrongCount = dto.wrongCount ?: 0,
        basisItems = dto.basisItems.orEmpty().mapNotNull(::mapBasisItem),
        suggestions = mapSuggestions(dto.suggestions),
        level = mapLevelView(dto.level),
        practicePlan = mapPracticePlan(dto.practicePlan),
    )

    private fun mapStrengthItem(dto: PracticeAnalysisStrengthItem): AnalysisStrengthItemModel =
        AnalysisStrengthItemModel(
            kind = AnalysisFocusKind.fromWire(dto.kind),
            subjectItemId = dto.subjectItemId?.toString(),
            subjectCode = dto.subjectCode?.trim()?.takeIf { it.isNotEmpty() },
            subjectNameVi = dto.subjectNameVi?.trim().orEmpty().ifEmpty { dto.subjectCode.orEmpty() },
            subjectNameEn = dto.subjectNameEn?.trim().orEmpty()
                .ifEmpty { dto.subjectNameVi?.trim().orEmpty().ifEmpty { dto.subjectCode.orEmpty() } },
            topicItemId = dto.topicItemId?.toString(),
            topicCode = dto.topicCode?.trim()?.takeIf { it.isNotEmpty() },
            topicNameVi = dto.topicNameVi?.trim()?.takeIf { it.isNotEmpty() },
            topicNameEn = dto.topicNameEn?.trim()?.takeIf { it.isNotEmpty() },
            label = mapLabel(dto.label),
            sampleQuestionCount = dto.sampleQuestionCount ?: 0,
            sampleAttemptCount = dto.sampleAttemptCount ?: 0,
            correctCount = dto.correctCount ?: 0,
            level = mapLevelView(dto.level),
        )

    private fun mapMilestone(dto: PracticeAnalysisMilestone): AnalysisMilestoneModel? {
        val targetId = dto.targetId?.toString() ?: return null
        return AnalysisMilestoneModel(
            targetKind = AnalysisFocusKind.fromWire(dto.targetKind),
            targetId = targetId,
            targetCode = dto.targetCode?.trim().orEmpty(),
            targetNameVi = dto.targetNameVi?.trim().orEmpty().ifEmpty { dto.targetCode.orEmpty() },
            targetNameEn = dto.targetNameEn?.trim().orEmpty()
                .ifEmpty { dto.targetNameVi?.trim().orEmpty().ifEmpty { dto.targetCode.orEmpty() } },
            fromLabel = AnalysisLabelCode.fromWire(dto.fromLabel),
            toLabel = AnalysisLabelCode.fromWire(dto.toLabel),
        )
    }

    private fun mapProgressPoint(dto: PracticeAnalysisProgressPoint): AnalysisProgressPointModel? {
        val attemptId = dto.attemptId?.toString() ?: return null
        val noAnswered = dto.noAnsweredItems == true || dto.accuracyRate == null
        return AnalysisProgressPointModel(
            attemptId = attemptId,
            examId = dto.examId?.toString().orEmpty(),
            examName = dto.examName?.trim().orEmpty(),
            attemptScope = AnalysisSuggestionScope.fromWire(dto.attemptScope),
            finishedAt = dto.finishedAt,
            countableCount = dto.countableCount ?: 0,
            answeredCount = dto.answeredCount ?: 0,
            correctCount = dto.correctCount ?: 0,
            partialCount = dto.partialCount ?: 0,
            wrongCount = dto.wrongCount ?: 0,
            blankCount = dto.blankCount ?: 0,
            completionRate = dto.completionRate,
            accuracyRate = if (noAnswered) null else dto.accuracyRate,
            noAnsweredItems = noAnswered,
            fullExamScore = dto.fullExamScore,
            fullExamScaleMax = dto.fullExamScaleMax,
            milestones = dto.milestones.orEmpty().mapNotNull(::mapMilestone),
            topicMilestones = dto.topicMilestones.orEmpty().mapNotNull(::mapMilestone),
        )
    }

    private fun mapFullScore(dto: PracticeAnalysisFullScore): AnalysisFullScoreModel? {
        val attemptId = dto.attemptId?.toString() ?: return null
        val score = dto.displayScore ?: return null
        return AnalysisFullScoreModel(
            attemptId = attemptId,
            examId = dto.examId?.toString().orEmpty(),
            examName = dto.examName?.trim().orEmpty(),
            finishedAt = dto.finishedAt,
            displayScore = score,
            scaleMax = dto.scaleMax,
        )
    }

    private fun mapSubjectRow(dto: PracticeAnalysisSubjectRow): AnalysisSubjectRowModel? {
        val id = dto.subjectItemId?.toString() ?: return null
        val code = dto.subjectCode?.trim().orEmpty()
        return AnalysisSubjectRowModel(
            subjectItemId = id,
            subjectCode = code,
            subjectNameVi = dto.subjectNameVi?.trim().orEmpty().ifEmpty { code },
            subjectNameEn = dto.subjectNameEn?.trim().orEmpty()
                .ifEmpty { dto.subjectNameVi?.trim().orEmpty().ifEmpty { code } },
            mandatory = dto.mandatory == true,
            practiceStatus = AnalysisPracticeStatus.fromWire(dto.practiceStatus),
            attemptCount = dto.attemptCount ?: 0,
            countableCount = dto.countableCount ?: 0,
            answeredCount = dto.answeredCount ?: 0,
            correctCount = dto.correctCount ?: 0,
            partialCount = dto.partialCount ?: 0,
            wrongCount = dto.wrongCount ?: 0,
            blankCount = dto.blankCount ?: 0,
            completionRate = dto.completionRate,
            accuracyRate = dto.accuracyRate,
            sampleQuestionCount = dto.sampleQuestionCount ?: 0,
            sampleAttemptCount = dto.sampleAttemptCount ?: 0,
            label = mapLabel(dto.label),
            level = mapLevelView(dto.level),
            practicePlan = mapPracticePlan(dto.practicePlan),
        )
    }

    private fun mapTopicRow(dto: PracticeAnalysisTopicRow): AnalysisTopicRowModel? {
        val id = dto.topicItemId?.toString() ?: return null
        val code = dto.topicCode?.trim().orEmpty()
        return AnalysisTopicRowModel(
            topicItemId = id,
            topicCode = code,
            topicNameVi = dto.topicNameVi?.trim().orEmpty().ifEmpty { code },
            topicNameEn = dto.topicNameEn?.trim().orEmpty()
                .ifEmpty { dto.topicNameVi?.trim().orEmpty().ifEmpty { code } },
            chapterItemId = dto.chapterItemId?.toString(),
            chapterNameVi = dto.chapterNameVi?.trim().orEmpty(),
            chapterNameEn = dto.chapterNameEn?.trim().orEmpty().ifEmpty { dto.chapterNameVi?.trim().orEmpty() },
            attemptCount = dto.attemptCount ?: 0,
            countableCount = dto.countableCount ?: 0,
            answeredCount = dto.answeredCount ?: 0,
            correctCount = dto.correctCount ?: 0,
            partialCount = dto.partialCount ?: 0,
            wrongCount = dto.wrongCount ?: 0,
            blankCount = dto.blankCount ?: 0,
            completionRate = dto.completionRate,
            accuracyRate = dto.accuracyRate,
            sampleQuestionCount = dto.sampleQuestionCount ?: 0,
            sampleAttemptCount = dto.sampleAttemptCount ?: 0,
            label = mapLabel(dto.label),
            basisItems = dto.basisItems.orEmpty().mapNotNull(::mapBasisItem),
            level = mapLevelView(dto.level),
            practicePlan = mapPracticePlan(dto.practicePlan),
        )
    }

    private fun mapLevelView(dto: PracticeAnalysisLevelView?): AnalysisLevelViewModel? {
        val code = AnalysisCompetencyLevelCode.fromWire(dto?.code?.value) ?: return null
        if (code == AnalysisCompetencyLevelCode.NOT_ENOUGH) {
            return AnalysisLevelViewModel(code = code)
        }
        return AnalysisLevelViewModel(
            code = code,
            rate = dto?.rate,
            wilsonLower = dto?.wilsonLower,
            wilsonUpper = dto?.wilsonUpper,
        )
    }

    private fun mapExamLevel(dto: PracticeAnalysisExamLevel?): AnalysisExamLevelModel? {
        if (dto == null) return null
        val level = mapLevelView(dto.level) ?: return null
        val missingSubjects = dto.missingSubjects.orEmpty().mapNotNull(::mapMissingSubject)
        return AnalysisExamLevelModel(level = level, missingSubjects = missingSubjects)
    }

    private fun mapMissingSubject(dto: PracticeAnalysisMissingSubject): AnalysisMissingSubjectModel? {
        val id = dto.subjectItemId?.toString() ?: return null
        val code = dto.code?.trim().orEmpty()
        return AnalysisMissingSubjectModel(
            subjectItemId = id,
            code = code,
            nameVi = dto.nameVi?.trim().orEmpty().ifEmpty { code },
            nameEn = dto.nameEn?.trim().orEmpty().ifEmpty { dto.nameVi?.trim().orEmpty().ifEmpty { code } },
            reason = AnalysisMissingSubjectReason.fromWire(dto.reason?.value),
        )
    }

    private fun mapQuestionTypeStat(dto: PracticeAnalysisQuestionTypeStat): AnalysisQuestionTypeStatModel? {
        val type = dto.questionType?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return AnalysisQuestionTypeStatModel(
            questionType = type,
            sampleQuestions = dto.sampleQuestions ?: 0,
            correct = dto.correct ?: 0,
            partial = dto.partial ?: 0,
            wrong = dto.wrong ?: 0,
            rate = dto.rate,
            level = mapLevelView(dto.level),
            label = dto.label?.let(::mapLabel),
            missingQuestions = dto.missingQuestions ?: 0,
        )
    }

    private fun mapDifficultyStat(dto: PracticeAnalysisDifficultyStat): AnalysisDifficultyStatModel? {
        val code = dto.levelCode?.value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return AnalysisDifficultyStatModel(
            levelCode = code,
            levelItemId = dto.levelItemId?.toString(),
            nameVi = dto.nameVi?.trim().orEmpty().ifEmpty { code },
            nameEn = dto.nameEn?.trim().orEmpty().ifEmpty { dto.nameVi?.trim().orEmpty().ifEmpty { code } },
            sampleQuestions = dto.sampleQuestions ?: 0,
            correct = dto.correct ?: 0,
            rate = dto.rate,
            level = mapLevelView(dto.level),
        )
    }

    private fun mapStability(dto: PracticeAnalysisStability?): AnalysisStabilityModel? {
        val code = AnalysisStabilityCode.fromWire(dto?.code?.value) ?: return null
        return AnalysisStabilityModel(
            code = code,
            stdDevPoints = if (code == AnalysisStabilityCode.NOT_ENOUGH) null else dto?.stdDevPoints,
            attemptCount = dto?.attemptCount ?: 0,
        )
    }

    private fun mapTrend(dto: PracticeAnalysisTrend?): AnalysisTrendModel? {
        val code = AnalysisTrendCode.fromWire(dto?.code?.value) ?: return null
        return AnalysisTrendModel(
            code = code,
            deltaPoints = if (code == AnalysisTrendCode.NOT_ENOUGH) null else dto?.deltaPoints,
            attemptCount = dto?.attemptCount ?: 0,
        )
    }

    private fun mapPracticePlan(dto: PracticeAnalysisPracticePlan?): AnalysisPracticePlanModel? {
        val kind = AnalysisPracticePlanKind.fromWire(dto?.kind?.value) ?: return null
        return AnalysisPracticePlanModel(
            kind = kind,
            questionCount = dto?.questionCount,
            levelCode = dto?.levelCode?.value,
            questionTypes = dto?.questionTypes.orEmpty().map { it.value },
            missingQuestions = dto?.missingQuestions,
            missingAttempts = dto?.missingAttempts,
            missingStrands = dto?.missingStrands.orEmpty().mapNotNull(::mapMissingStrandRef),
            coverageUnknown = dto?.coverageUnknown == true,
        )
    }

    private fun mapMissingStrandRef(dto: PracticeAnalysisMissingStrandRef): AnalysisMissingStrandRefModel? {
        val name = dto.name?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return AnalysisMissingStrandRefModel(
            strandKey = dto.strandKey.orEmpty(),
            name = name,
            missingCount = dto.missingCount ?: 0,
        )
    }

    private fun mapNotice(dto: PracticeAnalysisNotice): AnalysisNoticeModel? {
        val code = dto.code?.trim()?.uppercase(Locale.ROOT) ?: return null
        val params = dto.params.orEmpty()
        return when (code) {
            "NO_SCORED_ATTEMPTS" -> AnalysisNoticeModel.NoScoredAttempts
            "PARTIAL_SUBJECTS_PRACTICED" -> AnalysisNoticeModel.PartialSubjectsPracticed(
                examKindCode = readString(params["examKindCode"]).orEmpty(),
                practicedNamesVi = readStringList(params["practicedSubjectNamesVi"]),
                practicedNamesEn = readStringList(params["practicedSubjectNamesEn"]),
            )
            "NOT_ENOUGH_DATA" -> AnalysisNoticeModel.NotEnoughData(
                eligibleSubjectCount = readInt(params["eligibleSubjectCount"]) ?: 0,
            )
            "NO_HIGHLIGHT_NEEDS_WORK" -> AnalysisNoticeModel.NoHighlightNeedsWork
            else -> null
        }
    }

    private fun readString(element: JsonElement?): String? =
        (element as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

    private fun readInt(element: JsonElement?): Int? =
        (element as? JsonPrimitive)?.intOrNull

    private fun readStringList(element: JsonElement?): List<String> {
        val arr = element as? JsonArray ?: return emptyList()
        return arr.mapNotNull(::readString)
    }
}
