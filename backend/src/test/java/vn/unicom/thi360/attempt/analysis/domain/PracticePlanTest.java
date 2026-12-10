package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionLevelLookup.LevelRef;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class PracticePlanTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final Instant T0 = Instant.parse("2026-12-09T03:00:00Z");

    private static final LevelRef NB = new LevelRef(
            UUID.fromString("00000000-0000-7000-8200-000000000401"), "NB", "Nhận biết", "Remembering");
    private static final LevelRef TH = new LevelRef(
            UUID.fromString("00000000-0000-7000-8200-000000000402"), "TH", "Thông hiểu", "Understanding");
    private static final LevelRef VD = new LevelRef(
            UUID.fromString("00000000-0000-7000-8200-000000000403"), "VD", "Vận dụng", "Applying");
    private static final LevelRef VDC = new LevelRef(
            UUID.fromString("00000000-0000-7000-8200-000000000404"), "VDC", "Vận dụng cao", "High-level Applying");

    @Test
    void ac96_selectsLowestLevelUnder65OrStepsUpWhenAllEligibleLevelsPassAndPicksAtMostTwoWeakTypes() {
        // Case 1: NB 4/5 (80%), TH 3/6 (50% < 65%), VD 0/2 (<3 ignored), unassigned 0/12 -> suggests TH
        Map<UUID, LevelRef> levels1 = new HashMap<>();
        List<AnswerFact> items1 = new ArrayList<>();
        UUID a1 = UUID.randomUUID();
        addWithLevel(items1, levels1, a1, NB, 5, 4);
        addWithLevel(items1, levels1, a1, TH, 6, 3);
        addWithLevel(items1, levels1, a1, VD, 2, 0);
        addWithLevel(items1, levels1, a1, null, 12, 0);

        // Subject has 3 NEEDS_WORK types; SHORT_ANSWER (2/10) and CLOZE (1/10) are weakest -> top 2 in Wilson upper order
        List<AnswerFact> subjectItems = new ArrayList<>();
        addWithType(subjectItems, a1, QuestionType.SHORT_ANSWER, 10, 2);
        addWithType(subjectItems, a1, QuestionType.CLOZE, 10, 1);
        addWithType(subjectItems, a1, QuestionType.MATCHING, 10, 3);
        addWithType(subjectItems, a1, QuestionType.SINGLE_CHOICE, 12, 9);

        LabelSample topicSample1 = LabelSample.build(List.of(attempt(a1, items1)), null, KnowledgeAncestry.empty());
        LabelSample subjectSample = LabelSample.build(List.of(attempt(a1, subjectItems)), null, KnowledgeAncestry.empty());
        List<QuestionTypeStats.Row> subjectTypeStats = QuestionTypeStats.compute(subjectSample.forSubject(TOAN));

        PracticePlan plan1 = PracticePlanCalculator.forFocusItem(topicSample1.forSubject(TOAN), levels1, subjectTypeStats);
        assertThat(plan1.kind()).isEqualTo("PRACTICE");
        assertThat(plan1.questionCount()).isEqualTo(10);
        assertThat(plan1.levelCode()).isEqualTo("TH");
        assertThat(plan1.questionTypes()).containsExactly("CLOZE", "SHORT_ANSWER");
        assertThat(plan1.missingQuestions()).isNull();
        assertThat(plan1.missingAttempts()).isNull();
        assertThat(plan1.missingStrands()).isNull();
        assertThat(plan1.coverageUnknown()).isFalse();

        // Case 2: NB 4/5 (80%), TH 3/4 (75%), unassigned 0/16 -> all >= 65%, step above TH is VD
        Map<UUID, LevelRef> levels2 = new HashMap<>();
        List<AnswerFact> items2 = new ArrayList<>();
        addWithLevel(items2, levels2, a1, NB, 5, 4);
        addWithLevel(items2, levels2, a1, TH, 4, 3);
        addWithLevel(items2, levels2, a1, null, 16, 0);
        LabelSample topicSample2 = LabelSample.build(List.of(attempt(a1, items2)), null, KnowledgeAncestry.empty());

        List<QuestionTypeStats.Row> singleWeakType = subjectTypeStats.stream()
                .filter(r -> r.questionType() == QuestionType.SHORT_ANSWER)
                .toList();
        PracticePlan plan2 = PracticePlanCalculator.forFocusItem(topicSample2.forSubject(TOAN), levels2, singleWeakType);
        assertThat(plan2.levelCode()).isEqualTo("VD");
        assertThat(plan2.questionTypes()).containsExactly("SHORT_ANSWER");

        // Case 3: VDC already >= 65% -> stays at VDC
        Map<UUID, LevelRef> levels3 = new HashMap<>();
        List<AnswerFact> items3 = new ArrayList<>();
        addWithLevel(items3, levels3, a1, VDC, 4, 3);
        LabelSample topicSample3 = LabelSample.build(List.of(attempt(a1, items3)), null, KnowledgeAncestry.empty());
        PracticePlan plan3 = PracticePlanCalculator.forFocusItem(topicSample3.forSubject(TOAN), levels3, List.of());
        assertThat(plan3.levelCode()).isEqualTo("VDC");
        assertThat(plan3.questionTypes()).isNull();
    }

    @Test
    void ac97_noLevelWithThreeAssignedQuestionsOmitsLevelCode() {
        UUID a1 = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        addWithLevel(items, new HashMap<>(), a1, null, 25, 7);
        LabelSample sample = LabelSample.build(List.of(attempt(a1, items)), null, KnowledgeAncestry.empty());

        PracticePlan plan = PracticePlanCalculator.forFocusItem(sample.forSubject(TOAN), Map.of(), List.of());
        assertThat(plan.kind()).isEqualTo("PRACTICE");
        assertThat(plan.questionCount()).isEqualTo(10);
        assertThat(plan.levelCode()).isNull();
        assertThat(plan.questionTypes()).isNull();
    }

    @Test
    void ac96a_fillGapCoversAllFourR20BranchesAndNeverEmitsZeroMissing() {
        // Branch 1a: missing questions only -> missingAttempts is null (never 0)
        Label missingQ = new Label.NotEnough(new Label.MissingReason(18, 25, 2, 2, List.of(), false));
        PracticePlan planQ = PracticePlanCalculator.forLabel(missingQ);
        assertThat(planQ.kind()).isEqualTo("FILL_GAP");
        assertThat(planQ.missingQuestions()).isEqualTo(7);
        assertThat(planQ.missingAttempts()).isNull();
        assertThat(planQ.missingStrands()).isNull();
        assertThat(planQ.coverageUnknown()).isFalse();

        // Branch 1b: missing attempts only -> missingQuestions is null (never 0)
        Label missingA = new Label.NotEnough(new Label.MissingReason(45, 45, 2, 3, List.of(), false));
        PracticePlan planA = PracticePlanCalculator.forLabel(missingA);
        assertThat(planA.missingQuestions()).isNull();
        assertThat(planA.missingAttempts()).isEqualTo(1);
        assertThat(planA.missingStrands()).isNull();
        assertThat(planA.coverageUnknown()).isFalse();

        // Branch 1c: missing both questions and attempts
        Label missingBoth = new Label.NotEnough(new Label.MissingReason(5, 45, 1, 3, List.of(), false));
        PracticePlan planBoth = PracticePlanCalculator.forLabel(missingBoth);
        assertThat(planBoth.missingQuestions()).isEqualTo(40);
        assertThat(planBoth.missingAttempts()).isEqualTo(2);

        // Branch 2: enough total but missing strand -> missingQuestions/missingAttempts null, lists strands individually
        Label missingStrand = new Label.NotEnough(new Label.MissingReason(
                45, 45, 3, 3, List.of(new Label.MissingStrand("GEO", "Hình học", 3, 5)), false));
        PracticePlan planStrand = PracticePlanCalculator.forLabel(missingStrand);
        assertThat(planStrand.kind()).isEqualTo("FILL_GAP");
        assertThat(planStrand.missingQuestions()).isNull();
        assertThat(planStrand.missingAttempts()).isNull();
        assertThat(planStrand.missingStrands()).containsExactly(new MissingStrandRef("GEO", "Hình học", 2));
        assertThat(planStrand.coverageUnknown()).isFalse();

        // Branch 3: coverageUnknown -> no numbers, coverageUnknown = true
        Label covUnknown = new Label.NotEnough(new Label.MissingReason(45, 45, 3, 3, List.of(), true));
        PracticePlan planCov = PracticePlanCalculator.forLabel(covUnknown);
        assertThat(planCov.kind()).isEqualTo("FILL_GAP");
        assertThat(planCov.missingQuestions()).isNull();
        assertThat(planCov.missingAttempts()).isNull();
        assertThat(planCov.missingStrands()).isNull();
        assertThat(planCov.coverageUnknown()).isTrue();

        // Branch 4: no attempts (NO_DATA) or eligible label -> null (no practicePlan)
        assertThat(PracticePlanCalculator.forLabel(new Label.NoData())).isNull();
        assertThat(PracticePlanCalculator.forLabel(new Label.Neutral(0.5, 0.7))).isNull();
    }

    private static void addWithLevel(
            List<AnswerFact> sink, Map<UUID, LevelRef> levels, UUID attemptId, LevelRef ref, int count, int correct) {
        for (int i = 0; i < count; i++) {
            UUID qid = UUID.randomUUID();
            if (ref != null) {
                levels.put(qid, ref);
            }
            sink.add(new AnswerFact(
                    UUID.randomUUID(), attemptId, qid, 1, QuestionType.SINGLE_CHOICE, TOAN,
                    i < correct ? ItemOutcome.CORRECT : ItemOutcome.WRONG, T0, T0, List.of()));
        }
    }

    private static void addWithType(
            List<AnswerFact> sink, UUID attemptId, QuestionType type, int count, int correct) {
        for (int i = 0; i < count; i++) {
            sink.add(new AnswerFact(
                    UUID.randomUUID(), attemptId, UUID.randomUUID(), 1, type, TOAN,
                    i < correct ? ItemOutcome.CORRECT : ItemOutcome.WRONG, T0, T0, List.of()));
        }
    }

    private static AttemptFact attempt(UUID attemptId, List<AnswerFact> items) {
        return new AttemptFact(
                attemptId, UUID.randomUUID(), 1, "Exam", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, T0, null, null, null, Set.of(TOAN), items);
    }
}
