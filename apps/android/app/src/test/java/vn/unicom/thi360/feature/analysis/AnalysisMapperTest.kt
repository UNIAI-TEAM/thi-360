package vn.unicom.thi360.feature.analysis

import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.unicom.thi360.core.network.ContractFixtureLoader
import vn.unicom.thi360.core.network.generated.infrastructure.Serializer
import vn.unicom.thi360.core.network.generated.model.PracticeAnalysisResponse
import vn.unicom.thi360.core.preferences.AppLocale

class AnalysisMapperTest {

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
    }
}
