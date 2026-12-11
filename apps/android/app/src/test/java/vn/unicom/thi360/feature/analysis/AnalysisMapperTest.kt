package vn.unicom.thi360.feature.analysis

import java.io.File
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.CommentaryOutput
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.preferences.AppLocale

class AnalysisMapperTest {

    private fun readCr1Fixture(name: String): String {
        val contractsDir = checkNotNull(ContractFixtureLoader.openApiSpecFile().parentFile?.parentFile)
        return File(contractsDir, "fixtures/cr1/$name").readText(Charsets.UTF_8)
    }

    private fun loadCr1Analysis(name: String): AnalysisModel {
        val raw = readCr1Fixture(name)
        val dto = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            raw,
        )
        return AnalysisMapper.map(dto)
    }

    private fun loadAnalysisFixture(name: String): AnalysisModel {
        val raw = ContractFixtureLoader.readApiFixture(name)
        val dto = Serializer.kotlinxSerializationJson.decodeFromString(
            PracticeAnalysisResponse.serializer(),
            raw,
        )
        return AnalysisMapper.map(dto)
    }

    @Test
    fun examScopeFixtureMatchesD08NumbersLabelsPriorityProgressAndMilestones() {
        val model = loadAnalysisFixture("practice-analysis-200-exam.json")

        assertTrue(model.isExamScope)
        assertFalse(model.isEmptyNoAttempts)
        assertEquals("HSA", model.selectedKindCode)
        assertEquals(AnalysisRange.D90, model.selectedRange)
        assertTrue(model.crossSubjectPriorityEnabled)

        assertEquals(6, model.summary.attemptCount)
        assertEquals(151, model.summary.countableCount)
        assertEquals(140, model.summary.answeredCount)
        assertEquals(68, model.summary.correctCount)
        assertEquals(1, model.summary.partialCount)
        assertEquals(71, model.summary.wrongCount)
        assertEquals(11, model.summary.blankCount)
        assertEquals("92,7%", AnalysisMapper.formatPercent(model.summary.completionRate, AppLocale.VI))
        assertEquals("92.7%", AnalysisMapper.formatPercent(model.summary.completionRate, AppLocale.EN))
        assertEquals("48,6%", AnalysisMapper.formatPercent(model.summary.accuracyRate, AppLocale.VI))

        // AC-47e: Van (SUBJECT NEEDS_WORK) and Toan -> Cap so cong (TOPIC NEEDS_WORK under NEUTRAL subject).
        assertEquals(2, model.focusItems.size)
        val vanFocus = model.focusItems[0]
        assertEquals(AnalysisFocusKind.SUBJECT, vanFocus.kind)
        assertEquals("VAN", vanFocus.subjectCode)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, vanFocus.label.code)
        assertEquals(18, vanFocus.correctCount)
        assertEquals(65, vanFocus.sampleQuestionCount)
        assertEquals(4, vanFocus.sampleAttemptCount)
        assertEquals(20, vanFocus.basisItems.size)
        assertTrue(vanFocus.suggestions is AnalysisSuggestionsModel.Storefront)
        assertEquals("HSA", (vanFocus.suggestions as AnalysisSuggestionsModel.Storefront).storefrontKind)

        val cscFocus = model.focusItems[1]
        assertEquals(AnalysisFocusKind.TOPIC, cscFocus.kind)
        assertEquals("TOAN", cscFocus.subjectCode)
        assertEquals(AnalysisLabelCode.NEUTRAL, cscFocus.subjectLabelCode)
        assertEquals("BAI-CSC", cscFocus.topicCode)
        assertEquals("Cấp số cộng", cscFocus.topicNameVi)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, cscFocus.label.code)
        assertEquals(10, cscFocus.correctCount)
        assertEquals(25, cscFocus.sampleQuestionCount)
        assertEquals(3, cscFocus.sampleAttemptCount)
        assertTrue(cscFocus.suggestions is AnalysisSuggestionsModel.Exams)
        val exams = (cscFocus.suggestions as AnalysisSuggestionsModel.Exams).items
        assertEquals(3, exams.size)
        assertEquals(AnalysisSuggestionScope.SUBJECT, exams[0].scope)
        assertEquals("01a25ca3-ef42-7b6b-b997-c1bd86ec17d1", exams[0].entitlementId)
        assertEquals(2, exams[0].remainingAttempts)
        assertEquals(AnalysisSuggestionScope.SUBJECT, exams[1].scope)
        assertEquals(AnalysisSuggestionScope.FULL, exams[2].scope)

        assertEquals(1, model.strengthItems.size)
        val hsStrength = model.strengthItems[0]
        assertEquals("BAI-HS", hsStrength.topicCode)
        assertEquals(22, hsStrength.correctCount)
        assertEquals(25, hsStrength.sampleQuestionCount)
        assertEquals(AnalysisLabelCode.STRENGTH, hsStrength.label.code)

        // Progress: 6 attempts, 20/11 has 2 milestones, 01/12 has noAnsweredItems=true (not plotted).
        assertEquals(6, model.progress.size)
        assertEquals(2, model.fullAttemptCount)
        assertEquals(2, model.fullExamScores.size)
        assertEquals(BigDecimal("60.0"), model.fullExamScores[0].displayScore)
        assertEquals(BigDecimal("96.0"), model.fullExamScores[1].displayScore)

        val milestonePoint = model.progress[3]
        assertEquals("20/11", AnalysisMapper.formatShortDate(milestonePoint.finishedAt))
        assertEquals(2, milestonePoint.milestones.size)
        assertEquals("TOAN", milestonePoint.milestones[0].targetCode)
        assertEquals(AnalysisLabelCode.NOT_ENOUGH, milestonePoint.milestones[0].fromLabel)
        assertEquals(AnalysisLabelCode.NEUTRAL, milestonePoint.milestones[0].toLabel)
        assertEquals("VAN", milestonePoint.milestones[1].targetCode)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, milestonePoint.milestones[1].toLabel)

        val blankPoint = model.progress[4]
        assertEquals("01/12", AnalysisMapper.formatShortDate(blankPoint.finishedAt))
        assertTrue(blankPoint.noAnsweredItems)
        assertNull(blankPoint.accuracyRate)
        assertNull(blankPoint.plottableAccuracy)

        assertEquals(2, model.subjectStats.size)
        assertEquals(AnalysisLabelCode.NEUTRAL, model.subjectStats[0].label.code)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, model.subjectStats[1].label.code)
    }

    @Test
    fun subjectScopeFixtureMapsTopicStatsAndTopicMilestones() {
        val model = loadAnalysisFixture("practice-analysis-200-subject.json")

        assertFalse(model.isExamScope)
        assertEquals("00000000-0000-7000-8200-000000000201", model.selectedSubjectItemId)
        assertEquals(4, model.summary.attemptCount)
        assertEquals(AnalysisLabelCode.NEUTRAL, model.scopeLabel?.code)
        assertEquals(1, model.focusItems.size)
        assertEquals("Cấp số cộng", model.focusItems[0].topicNameVi)

        val milestonePoint = model.progress[2]
        assertEquals(1, milestonePoint.milestones.size)
        assertEquals(3, milestonePoint.topicMilestones.size)
        assertEquals("BAI-CSC", milestonePoint.topicMilestones[0].targetCode)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, milestonePoint.topicMilestones[0].toLabel)
        assertEquals("BAI-HS", milestonePoint.topicMilestones[1].targetCode)
        assertEquals(AnalysisLabelCode.STRENGTH, milestonePoint.topicMilestones[1].toLabel)

        assertTrue(model.topicStats.size >= 2)
        val cscRow = model.topicStats.first { it.topicCode == "BAI-CSC" }
        assertEquals(25, cscRow.sampleQuestionCount)
        assertEquals(10, cscRow.correctCount)
        assertEquals(AnalysisLabelCode.NEEDS_WORK, cscRow.label.code)
        assertTrue(cscRow.basisItems.isNotEmpty())
    }

    @Test
    fun emptyNotEnoughAndPartialFixturesMapNoticesAndPracticeStatus() {
        val emptyModel = loadAnalysisFixture("practice-analysis-200-no-attempts.json")
        assertTrue(emptyModel.isEmptyNoAttempts)
        assertTrue(emptyModel.notices.contains(AnalysisNoticeModel.NoScoredAttempts))

        val notEnoughModel = loadAnalysisFixture("practice-analysis-200-not-enough.json")
        assertFalse(notEnoughModel.isEmptyNoAttempts)
        val notEnoughNotice = notEnoughModel.notices.filterIsInstance<AnalysisNoticeModel.NotEnoughData>().firstOrNull()
        assertNotNull(notEnoughNotice)
        assertEquals(0, notEnoughNotice!!.eligibleSubjectCount)
        assertEquals(AnalysisPracticeStatus.NOT_ENOUGH_SAMPLE, notEnoughModel.subjectStats[0].practiceStatus)
        assertEquals(40, notEnoughModel.subjectStats[0].label.missingQuestions)
        assertEquals(2, notEnoughModel.subjectStats[0].label.missingAttempts)

        val partialModel = loadAnalysisFixture("practice-analysis-200-partial.json")
        val partialNotice = partialModel.notices
            .filterIsInstance<AnalysisNoticeModel.PartialSubjectsPracticed>()
            .firstOrNull()
        assertNotNull(partialNotice)
        assertEquals("HSA", partialNotice!!.examKindCode)
        assertEquals(listOf("Toán học"), partialNotice.practicedNamesVi)
        assertEquals(listOf("Mathematics"), partialNotice.practicedNamesEn)
        assertEquals(AnalysisPracticeStatus.UNPRACTICED, partialModel.subjectStats[1].practiceStatus)
    }

    @Test
    fun formatPercentDistinguishesZeroFromNull() {
        assertEquals("—", AnalysisMapper.formatPercent(null, AppLocale.VI))
        assertEquals("0%", AnalysisMapper.formatPercent(0.0, AppLocale.VI))
        assertEquals("0%", AnalysisMapper.formatPercent(0.0, AppLocale.EN))
        assertEquals("100%", AnalysisMapper.formatPercent(1.0, AppLocale.VI))
        assertEquals("66,7%", AnalysisMapper.formatPercent(2.0 / 3.0, AppLocale.VI))
        assertEquals("66.7%", AnalysisMapper.formatPercent(2.0 / 3.0, AppLocale.EN))

        assertEquals("—", AnalysisMapper.formatWholePercent(null))
        assertEquals("0%", AnalysisMapper.formatWholePercent(0.0))
        assertEquals("6%", AnalysisMapper.formatWholePercent(0.06))
        assertEquals("69%", AnalysisMapper.formatWholePercent(66.0 / 95.0))
        assertEquals("72%", AnalysisMapper.formatWholePercent(0.72))
        assertEquals("52", AnalysisMapper.formatWholePercentNumber(0.5242339465222645))
        assertEquals("86", AnalysisMapper.formatWholePercentNumber(0.8571614622631634))

        assertEquals("11,2", AnalysisMapper.formatPoints(11.2, AppLocale.VI))
        assertEquals("11.2", AnalysisMapper.formatPoints(11.2, AppLocale.EN))
        assertEquals("50", AnalysisMapper.formatPoints(50.0, AppLocale.VI))
        assertEquals("+20", AnalysisMapper.formatSignedPoints(20.0, AppLocale.VI))
        assertEquals("−1", AnalysisMapper.formatSignedPoints(-1.0, AppLocale.VI))
        assertEquals("−100", AnalysisMapper.formatSignedPoints(-100.0, AppLocale.VI))
        assertEquals("−2,2", AnalysisMapper.formatSignedPoints(-2.2, AppLocale.VI))
        assertEquals("−2.2", AnalysisMapper.formatSignedPoints(-2.2, AppLocale.EN))
        assertEquals("0", AnalysisMapper.formatSignedPoints(0.0, AppLocale.VI))
        assertEquals("—", AnalysisMapper.formatSignedPoints(null, AppLocale.VI))
    }

    @Test
    fun cr1SubjectEnoughMapsLevelStatsStabilityTrendAndPracticePlan() {
        val model = loadCr1Analysis("subject-enough.json")

        assertEquals(2, model.ruleVersion)
        val scopeLevel = checkNotNull(model.level)
        assertEquals(AnalysisCompetencyLevelCode.AVERAGE, scopeLevel.code)
        assertEquals(0.6266666666666667, scopeLevel.rate!!, 1e-9)
        assertEquals(0.5135496502468064, scopeLevel.wilsonLower!!, 1e-9)
        assertEquals(0.7274403094723114, scopeLevel.wilsonUpper!!, 1e-9)
        assertNull(model.examLevel)

        val focus = model.focusItems.single()
        assertEquals(AnalysisCompetencyLevelCode.VERY_WEAK, focus.level?.code)
        assertEquals(0.28, focus.level?.rate!!, 1e-9)
        assertEquals(AnalysisPracticePlanKind.PRACTICE, focus.practicePlan?.kind)
        assertEquals(10, focus.practicePlan?.questionCount)
        assertEquals("TH", focus.practicePlan?.levelCode)
        assertEquals(listOf("SHORT_ANSWER"), focus.practicePlan?.questionTypes)

        val strength = model.strengthItems.single()
        assertEquals(AnalysisCompetencyLevelCode.GOOD, strength.level?.code)
        assertEquals(0.88, strength.level?.rate!!, 1e-9)

        val functionsTopic = model.topicStats.first { it.topicCode == "BAI-HS" }
        assertEquals(AnalysisCompetencyLevelCode.FAIR, functionsTopic.level?.code)
        assertEquals(0.72, functionsTopic.level?.rate!!, 1e-9)

        assertEquals(4, model.questionTypeStats.size)
        val singleChoice = model.questionTypeStats.first { it.questionType == "SINGLE_CHOICE" }
        assertEquals(12, singleChoice.sampleQuestions)
        assertEquals(9, singleChoice.correct)
        assertEquals(0.75, singleChoice.rate!!, 1e-9)
        assertEquals(AnalysisCompetencyLevelCode.FAIR, singleChoice.level?.code)
        assertEquals(AnalysisLabelCode.NEUTRAL, singleChoice.label?.code)
        val trueFalse = model.questionTypeStats.first { it.questionType == "TRUE_FALSE" }
        assertNull(trueFalse.rate)
        assertNull(trueFalse.label)
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, trueFalse.level?.code)
        assertEquals(4, trueFalse.missingQuestions)

        assertEquals(5, model.difficultyStats.size)
        val th = model.difficultyStats.first { it.levelCode == "TH" }
        assertEquals(20, th.sampleQuestions)
        assertEquals(14, th.correct)
        assertEquals(AnalysisCompetencyLevelCode.FAIR, th.level?.code)
        val vd = model.difficultyStats.first { it.levelCode == "VD" }
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, vd.level?.code)
        assertNull(vd.level?.rate)

        assertEquals(AnalysisStabilityCode.VARIABLE, model.stability?.code)
        assertEquals(11.2, model.stability?.stdDevPoints!!, 1e-9)
        assertEquals(4, model.stability.attemptCount)
        assertEquals(AnalysisTrendCode.IMPROVING, model.trend?.code)
        assertEquals(20.0, model.trend?.deltaPoints!!, 1e-9)
        assertEquals(4, model.trend.attemptCount)
    }

    @Test
    fun cr1MissingStrandCoverageUnknownAndTopicMissingMapFillGapPlans() {
        val missingStrand = loadCr1Analysis("subject-missing-strand.json")
        assertEquals(AnalysisCompetencyLevelCode.AVERAGE, missingStrand.level?.code)
        assertEquals(29.0 / 45.0, missingStrand.level?.rate!!, 1e-9)
        assertEquals(AnalysisPracticePlanKind.FILL_GAP, missingStrand.practicePlan?.kind)
        assertEquals(1, missingStrand.practicePlan?.missingStrands?.size)
        assertEquals("Hình học", missingStrand.practicePlan?.missingStrands?.single()?.name)
        assertEquals(2, missingStrand.practicePlan?.missingStrands?.single()?.missingCount)
        assertEquals(AnalysisPracticeStatus.NOT_ENOUGH_SAMPLE, missingStrand.subjectStats.single().practiceStatus)
        assertEquals(AnalysisStabilityCode.STEADY, missingStrand.stability?.code)
        assertEquals(AnalysisTrendCode.NOT_ENOUGH, missingStrand.trend?.code)
        assertNull(missingStrand.trend?.deltaPoints)

        val coverageUnknown = loadCr1Analysis("subject-coverage-unknown.json")
        assertEquals(AnalysisCompetencyLevelCode.FAIR, coverageUnknown.level?.code)
        assertEquals(30.0 / 45.0, coverageUnknown.level?.rate!!, 1e-9)
        assertEquals(AnalysisPracticePlanKind.FILL_GAP, coverageUnknown.practicePlan?.kind)
        assertTrue(coverageUnknown.practicePlan?.coverageUnknown == true)
        assertNull(coverageUnknown.practicePlan?.missingQuestions)

        val topicMissing = loadCr1Analysis("subject-enough-topic-missing.json")
        assertEquals(AnalysisCompetencyLevelCode.FAIR, topicMissing.level?.code)
        val focusNoLevel = topicMissing.focusItems.single()
        assertEquals(AnalysisPracticePlanKind.PRACTICE, focusNoLevel.practicePlan?.kind)
        assertEquals(10, focusNoLevel.practicePlan?.questionCount)
        assertNull(focusNoLevel.practicePlan?.levelCode)
        assertTrue(focusNoLevel.practicePlan?.questionTypes.orEmpty().isEmpty())
        val missingTopic = topicMissing.topicStats.first { it.topicCode == "BAI-CSC" }
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, missingTopic.level?.code)
        assertEquals(AnalysisPracticePlanKind.FILL_GAP, missingTopic.practicePlan?.kind)
        assertEquals(7, missingTopic.practicePlan?.missingQuestions)
    }

    @Test
    fun cr1ExamFixturesAndExtremeDecliningTrendPreserveNegativeDeltaPoints() {
        val examEnough = loadCr1Analysis("exam-enough.json")
        val examLevel = checkNotNull(examEnough.examLevel)
        assertEquals(AnalysisCompetencyLevelCode.FAIR, examLevel.level.code)
        assertEquals(0.6947368421052632, examLevel.level.rate!!, 1e-9)
        assertTrue(examLevel.missingSubjects.isEmpty())
        assertEquals(AnalysisStabilityCode.ERRATIC, examEnough.stability?.code)
        assertEquals(24.2, examEnough.stability?.stdDevPoints!!, 1e-9)
        assertEquals(AnalysisTrendCode.FLAT, examEnough.trend?.code)
        assertEquals(-1.0, examEnough.trend?.deltaPoints!!, 1e-9)

        val examMissing = loadCr1Analysis("exam-missing-subject.json")
        assertEquals(AnalysisCompetencyLevelCode.NOT_ENOUGH, examMissing.examLevel?.level?.code)
        assertEquals(1, examMissing.examLevel?.missingSubjects?.size)
        assertEquals("Ngữ văn", examMissing.examLevel?.missingSubjects?.single()?.nameVi)
        assertEquals(
            AnalysisMissingSubjectReason.NOT_PRACTICED,
            examMissing.examLevel?.missingSubjects?.single()?.reason,
        )

        val examTwoMissing = loadCr1Analysis("exam-two-subjects-missing.json")
        assertEquals(2, examTwoMissing.examLevel?.missingSubjects?.size)
        assertEquals(10, examTwoMissing.subjectStats[0].practicePlan?.missingQuestions)
        assertEquals(1, examTwoMissing.subjectStats[1].practicePlan?.missingAttempts)
        assertEquals(-2.2, examTwoMissing.trend?.deltaPoints!!, 1e-9)

        val extreme = loadCr1Analysis("trend-declining-extreme.json")
        assertEquals(AnalysisStabilityCode.ERRATIC, extreme.stability?.code)
        assertEquals(50.0, extreme.stability?.stdDevPoints!!, 1e-9)
        assertEquals(AnalysisTrendCode.DECLINING, extreme.trend?.code)
        assertEquals(-100.0, extreme.trend?.deltaPoints!!, 1e-9)

        val noAttempts = loadCr1Analysis("no-attempts.json")
        assertTrue(noAttempts.isEmptyNoAttempts)
        assertEquals(AnalysisStabilityCode.NOT_ENOUGH, noAttempts.stability?.code)
        assertNull(noAttempts.stability?.stdDevPoints)
        assertEquals(AnalysisTrendCode.NOT_ENOUGH, noAttempts.trend?.code)
        assertNull(noAttempts.trend?.deltaPoints)
    }

    @Test
    fun cr1LegacyAndCommentaryFixturesDecodeWithoutFabricatingZeroPercent() {
        val legacy = loadCr1Analysis("legacy-without-cr1-fields.json")
        assertEquals(1, legacy.ruleVersion)
        assertNull(legacy.level)
        assertNull(legacy.examLevel)
        assertTrue(legacy.questionTypeStats.isEmpty())
        assertTrue(legacy.difficultyStats.isEmpty())
        assertNull(legacy.stability)
        assertNull(legacy.trend)
        assertNull(legacy.practicePlan)
        assertNull(legacy.focusItems.single().level)
        assertNull(legacy.focusItems.single().practicePlan)
        assertNull(legacy.strengthItems.single().level)
        assertNull(legacy.subjectStats.single().level)
        assertNull(legacy.topicStats.single().level)

        val commentaryV2 = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryOutput.serializer(),
            readCr1Fixture("commentary-v2.json"),
        )
        assertNotNull(commentaryV2.trend)
        assertTrue(commentaryV2.trend!!.contains("+20,0"))
        assertNotNull(commentaryV2.priorities?.single()?.practicePlan)
        assertTrue(commentaryV2.priorities!!.single().practicePlan!!.contains("10 câu"))

        val commentaryV1 = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryOutput.serializer(),
            readCr1Fixture("commentary-v1-legacy.json"),
        )
        assertNull(commentaryV1.trend)
        assertNull(commentaryV1.priorities?.single()?.practicePlan)
        assertNull(commentaryV2.preliminary)
        assertNull(commentaryV2.preliminaryNotes)
        assertNull(commentaryV1.preliminary)
        assertNull(commentaryV1.preliminaryNotes)
    }

    @Test
    fun cr3PreliminaryCommentaryFixtureDecodesPreliminaryFlagAndOrderedNotes() {
        val commentary = Serializer.kotlinxSerializationJson.decodeFromString(
            CommentaryOutput.serializer(),
            readCr1Fixture("commentary-v3-preliminary.json"),
        )

        assertEquals(true, commentary.preliminary)
        assertTrue(commentary.priorities.orEmpty().isEmpty())
        assertTrue(commentary.strengths.orEmpty().isEmpty())
        assertNull(commentary.trend)

        val notes = checkNotNull(commentary.preliminaryNotes)
        assertEquals(2, notes.size)

        val first = notes[0]
        assertEquals("TOPIC", first.targetKind)
        assertEquals("00000000-0000-7000-8300-000000000102", first.targetId?.toString())
        assertEquals("Cấp số cộng", first.targetName)
        assertEquals("LOWER", first.group)
        assertTrue(first.focus!!.contains("kết quả thấp nhất"))
        assertEquals("Đúng 2/6 câu (33%), sai 4 câu, qua 1 lượt làm", first.evidence)
        assertTrue(first.observation!!.contains("u_n = u_1 + (n - 1)d"))
        assertTrue(first.nextAction!!.contains("Xem lại 4 câu sai"))

        val second = notes[1]
        assertEquals("TOPIC", second.targetKind)
        assertEquals("00000000-0000-7000-8300-000000000103", second.targetId?.toString())
        assertEquals("Giới hạn", second.targetName)
        assertEquals("HIGHER", second.group)
        assertEquals("Đúng 5/6 câu (83%), sai 1 câu, qua 1 lượt làm", second.evidence)

        val notEnough = checkNotNull(commentary.notEnoughData)
        assertTrue(notEnough.whatIsMissing!!.contains("28 câu"))
        assertTrue(notEnough.recommendedNextStep!!.contains("2 lượt làm"))
    }
}
