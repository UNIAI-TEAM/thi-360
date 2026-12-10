package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class ProgressTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    @Test
    void ac52_repeatAttemptAddsPointWithoutMilestoneAndNewQuestionsFlipLabelAtExactAttempt() {
        UUID ch = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                topic, List.of(
                        new KnowledgeNode(ch, "CH1", "Đại số", "Algebra", (short) 1),
                        new KnowledgeNode(topic, "B1", "Hàm số", "Functions", (short) 2))));
        UUID examId = UUID.randomUUID();
        List<RequiredGroupDef> groups = List.of(new RequiredGroupDef(examId, 1, "TOAN", "Đại số", Set.of(ch)));
        Map<UUID, SubjectInfo> dir = Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán", "Math"));

        List<UUID> qBatch1 = ids(15);
        List<UUID> qBatch2 = ids(15);
        List<UUID> qBatch3 = ids(15); // reaches 45 across 3 attempts -> NEEDS_WORK (0/45)
        List<UUID> qBatch4 = ids(60); // adds 60 correct -> flips NEEDS_WORK -> NEUTRAL (60/105, Wilson upper > 0.60)

        // Attempt 1: 15 wrong (NOT_ENOUGH)
        AttemptFact a1 = attemptWith(examId, NOW.minusSeconds(5000), topic, qBatch1, ItemOutcome.WRONG);
        // Attempt 2: 15 wrong (NOT_ENOUGH)
        AttemptFact a2 = attemptWith(examId, NOW.minusSeconds(4000), topic, qBatch2, ItemOutcome.WRONG);
        // Attempt 3: 15 wrong (reaches 45 -> milestone NOT_ENOUGH -> NEEDS_WORK)
        AttemptFact a3 = attemptWith(examId, NOW.minusSeconds(3000), topic, qBatch3, ItemOutcome.WRONG);
        // Attempt 4: repeats qBatch1 all CORRECT (accuracy 100%, no new sample questions -> NO milestone!)
        AttemptFact a4Repeat = attemptWith(examId, NOW.minusSeconds(2000), topic, qBatch1, ItemOutcome.CORRECT);
        // Attempt 5: 40 NEW correct questions -> subject flips NEEDS_WORK -> NEUTRAL
        AttemptFact a5New = attemptWith(examId, NOW.minusSeconds(1000), topic, qBatch4, ItemOutcome.CORRECT);

        List<ProgressPoint> points = ProgressCalculator.compute(
                List.of(a1, a2, a3, a4Repeat, a5New), TOAN, null, ancestry, groups, dir);

        assertThat(points).hasSize(5);
        assertThat(points.get(0).milestones()).isEmpty();
        assertThat(points.get(1).milestones()).isEmpty();

        // Point 3 flips subject NOT_ENOUGH -> NEEDS_WORK
        assertThat(points.get(2).milestones()).hasSize(1);
        assertThat(points.get(2).milestones().getFirst().fromLabel()).isEqualTo(Label.Code.NOT_ENOUGH);
        assertThat(points.get(2).milestones().getFirst().toLabel()).isEqualTo(Label.Code.NEEDS_WORK);

        // Point 4 repeats old questions: high accuracy 1.0, NO milestone!
        assertThat(points.get(3).accuracyRate()).isEqualTo(1.0);
        assertThat(points.get(3).milestones()).isEmpty();
        assertThat(points.get(3).topicMilestones()).isEmpty();

        // Point 5 adds 40 new correct questions: flips NEEDS_WORK -> NEUTRAL
        assertThat(points.get(4).milestones()).hasSize(1);
        assertThat(points.get(4).milestones().getFirst().fromLabel()).isEqualTo(Label.Code.NEEDS_WORK);
        assertThat(points.get(4).milestones().getFirst().toLabel()).isEqualTo(Label.Code.NEUTRAL);

        // Earlier point 3 kept its historical milestone unchanged
        assertThat(points.get(2).milestones().getFirst().toLabel()).isEqualTo(Label.Code.NEEDS_WORK);
    }

    @Test
    void ac50_changingRangeUpdatesMetricsLabelsProgressAndBasisTogether() {
        UUID ch = UUID.randomUUID();
        UUID topic = UUID.randomUUID();
        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                topic, List.of(
                        new KnowledgeNode(ch, "CH1", "Đại số", "Algebra", (short) 1),
                        new KnowledgeNode(topic, "B1", "Hàm số", "Functions", (short) 2))));
        UUID examId = UUID.randomUUID();
        List<RequiredGroupDef> groups = List.of(new RequiredGroupDef(examId, 1, "TOAN", "Đại số", Set.of(ch)));
        Map<UUID, SubjectInfo> dir = Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán", "Math"));

        // 2 old attempts (60 days ago: in D90, outside D30) + 1 recent attempt (5 days ago: in both D30 and D90)
        AttemptFact old1 = attemptWith(examId, NOW.minusSeconds(60L * 86400), topic, ids(20), ItemOutcome.CORRECT);
        AttemptFact old2 = attemptWith(examId, NOW.minusSeconds(55L * 86400), topic, ids(15), ItemOutcome.CORRECT);
        AttemptFact recent = attemptWith(examId, NOW.minusSeconds(5L * 86400), topic, ids(15), ItemOutcome.CORRECT);
        List<AttemptFact> all = List.of(old1, old2, recent);

        UUID owner = UUID.randomUUID();
        PracticeAnalysisEngine.AnalysisResult d90 = PracticeAnalysisEngine.analyze(
                owner, new AnalysisScope("HSA", TOAN, AnalysisRange.D90), NOW, all, ancestry, groups, List.of("TOAN"), dir, Map.of());
        PracticeAnalysisEngine.AnalysisResult d30 = PracticeAnalysisEngine.analyze(
                owner, new AnalysisScope("HSA", TOAN, AnalysisRange.D30), NOW, all, ancestry, groups, List.of("TOAN"), dir, Map.of());

        assertThat(d90.summary().attemptCount()).isEqualTo(3);
        assertThat(d90.scopeLabel()).isInstanceOf(Label.Strength.class);
        assertThat(d90.progressPoints()).hasSize(3);
        assertThat(d90.validBasisItems()).hasSize(50);

        assertThat(d30.summary().attemptCount()).isEqualTo(1);
        assertThat(d30.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        assertThat(d30.progressPoints()).hasSize(1);
        assertThat(d30.validBasisItems()).hasSize(15);
    }

    private static List<UUID> ids(int n) {
        List<UUID> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(UUID.randomUUID());
        }
        return out;
    }

    private static AttemptFact attemptWith(
            UUID examId, Instant finishedAt, UUID mapid, List<UUID> questionIds, ItemOutcome outcome) {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>(questionIds.size());
        for (UUID qid : questionIds) {
            items.add(new AnswerFact(
                    UUID.randomUUID(), attemptId, qid, 1, QuestionType.SINGLE_CHOICE, TOAN, outcome,
                    finishedAt.minusSeconds(10), finishedAt, List.of(mapid)));
        }
        return new AttemptFact(
                attemptId, examId, 1, "Exam", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, finishedAt, null, null, null, Set.of(TOAN), items);
    }
}
