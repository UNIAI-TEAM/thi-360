package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.ProgressCalculator.SubjectInfo;
import vn.unicom.thi360.attempt.analysis.domain.RequiredGroupDef.ExamVersionKey;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class StrandResolverTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final Instant NOW = Instant.parse("2026-12-09T08:00:00Z");

    @Test
    void ac47_mergesRequiredGroupsAcrossTwoExamsDeduplicatingIdenticalNodeSetsAndIsOrderIndependent() {
        UUID chAlg = UUID.randomUUID();
        UUID chGeo = UUID.randomUUID();
        UUID chProb = UUID.randomUUID();
        UUID exam1 = UUID.randomUUID();
        UUID exam2 = UUID.randomUUID();

        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                chAlg, List.of(new KnowledgeNode(chAlg, "ALG", "Đại số", "Algebra", (short) 1)),
                chGeo, List.of(new KnowledgeNode(chGeo, "GEO", "Hình học", "Geometry", (short) 1)),
                chProb, List.of(new KnowledgeNode(chProb, "PROB", "Xác suất", "Probability", (short) 1))));

        List<RequiredGroupDef> groups = List.of(
                new RequiredGroupDef(exam1, 1, "TOAN", "Đại số", Set.of(chAlg)),
                new RequiredGroupDef(exam1, 1, "TOAN", "Hình học", Set.of(chGeo)),
                new RequiredGroupDef(exam2, 1, "TOAN", "Đại số", Set.of(chAlg)),
                new RequiredGroupDef(exam2, 1, "TOAN", "Xác suất", Set.of(chProb)));

        List<AttemptFact> attempts = new ArrayList<>();
        attempts.add(buildAttempt(exam1, 1, NOW.minusSeconds(3600 * 3), chAlg, 15, ItemOutcome.CORRECT));
        attempts.add(buildAttempt(exam1, 1, NOW.minusSeconds(3600 * 2), chGeo, 15, ItemOutcome.CORRECT));
        attempts.add(buildAttempt(exam2, 1, NOW.minusSeconds(3600), chProb, 15, ItemOutcome.CORRECT));

        UUID owner = UUID.randomUUID();
        AnalysisScope scope = new AnalysisScope("HSA", TOAN, AnalysisRange.D90);
        Map<UUID, SubjectInfo> dir = Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán", "Math"));

        PracticeAnalysisEngine.AnalysisResult forward = PracticeAnalysisEngine.analyze(
                owner, scope, NOW, attempts, ancestry, groups, List.of("TOAN"), dir, Map.of());

        List<AttemptFact> reversed = new ArrayList<>(attempts);
        Collections.reverse(reversed);
        PracticeAnalysisEngine.AnalysisResult backward = PracticeAnalysisEngine.analyze(
                owner, scope, NOW, reversed, ancestry, groups, List.of("TOAN"), dir, Map.of());

        assertThat(forward.strandsBySubject().get(TOAN)).hasSize(3);
        assertThat(forward.strandsBySubject().get(TOAN))
                .extracting(Strand::name)
                .containsExactlyInAnyOrder("Đại số", "Hình học", "Xác suất");
        assertThat(forward.examVersions())
                .containsExactlyInAnyOrder(new ExamVersionKey(exam1, 1), new ExamVersionKey(exam2, 1));
        assertThat(forward.scopeLabel()).isInstanceOf(Label.Strength.class);
        assertThat(backward.scopeLabel()).isEqualTo(forward.scopeLabel());
        assertThat(backward.inputDigest()).isEqualTo(forward.inputDigest());
    }

    @Test
    void ac47_oneExamWithRequiredGroupsAndOneWithoutUsesGroupsOfTheExamThatHasThem() {
        UUID chAlg = UUID.randomUUID();
        UUID chOther = UUID.randomUUID();
        UUID examWith = UUID.randomUUID();
        UUID examWithout = UUID.randomUUID();

        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                chAlg, List.of(new KnowledgeNode(chAlg, "ALG", "Đại số", "Algebra", (short) 1)),
                chOther, List.of(new KnowledgeNode(chOther, "OTH", "Khác", "Other", (short) 1))));
        List<RequiredGroupDef> groups = List.of(
                new RequiredGroupDef(examWith, 1, "TOAN", "Đại số", Set.of(chAlg)));

        List<AttemptFact> attempts = List.of(
                buildAttempt(examWith, 1, NOW.minusSeconds(300), chAlg, 10, ItemOutcome.CORRECT),
                buildAttempt(examWithout, 1, NOW.minusSeconds(200), chOther, 10, ItemOutcome.CORRECT));

        LabelSample sample = LabelSample.build(attempts, null, ancestry);
        StrandResolver.Resolution res = StrandResolver.resolve(
                "TOAN",
                Set.of(new ExamVersionKey(examWith, 1), new ExamVersionKey(examWithout, 1)),
                groups,
                sample.forSubject(TOAN));

        assertThat(res.coverageUnknown()).isFalse();
        assertThat(res.strands()).hasSize(1);
        assertThat(res.strands().getFirst().name()).isEqualTo("Đại số");
        assertThat(res.strands().getFirst().source()).isEqualTo(Strand.Source.REQUIRED_GROUP);
    }

    @Test
    void ac43_subjectInsufficientCoverageWhenStrandHas3QuestionsWhileTopicWith25StillGetsLabel() {
        UUID chAlg = UUID.randomUUID();
        UUID topicCsc = UUID.randomUUID();
        UUID leafCsc = UUID.randomUUID();
        UUID chProb = UUID.randomUUID();
        UUID topicProb = UUID.randomUUID();
        UUID examId = UUID.randomUUID();

        KnowledgeNode chAlgNode = new KnowledgeNode(chAlg, "CH1", "Đại số", "Algebra", (short) 1);
        KnowledgeNode topicCscNode = new KnowledgeNode(topicCsc, "B1", "Cấp số cộng", "Arithmetic", (short) 2);
        KnowledgeNode leafCscNode = new KnowledgeNode(leafCsc, "L1", "Số hạng", "Term", (short) 3);
        KnowledgeNode chProbNode = new KnowledgeNode(chProb, "CH2", "Xác suất", "Probability", (short) 1);
        KnowledgeNode topicProbNode = new KnowledgeNode(topicProb, "B2", "Biến cố", "Event", (short) 2);

        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                leafCsc, List.of(chAlgNode, topicCscNode, leafCscNode),
                topicProb, List.of(chProbNode, topicProbNode)));

        List<RequiredGroupDef> groups = List.of(
                new RequiredGroupDef(examId, 1, "TOAN", "Đại số", Set.of(chAlg)),
                new RequiredGroupDef(examId, 1, "TOAN", "Xác suất", Set.of(chProb)));

        // 45 questions across 3 attempts: 42 in Cấp số cộng (Đại số), only 3 in Xác suất.
        List<AttemptFact> attempts = List.of(
                buildAttempt(examId, 1, NOW.minusSeconds(3000), leafCsc, 20, ItemOutcome.CORRECT),
                buildAttempt(examId, 1, NOW.minusSeconds(2000), leafCsc, 22, ItemOutcome.CORRECT),
                buildAttempt(examId, 1, NOW.minusSeconds(1000), topicProb, 3, ItemOutcome.CORRECT));

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                ancestry,
                groups,
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán", "Math")),
                Map.of());

        assertThat(res.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        Label.MissingReason missing = ((Label.NotEnough) res.scopeLabel()).missing();
        assertThat(missing.missingQuestions()).isZero();
        assertThat(missing.missingAttempts()).isZero();
        assertThat(missing.missingStrands()).hasSize(1);
        assertThat(missing.missingStrands().getFirst().name()).isEqualTo("Xác suất");
        assertThat(missing.missingStrands().getFirst().actualCount()).isEqualTo(3);

        PracticeAnalysisEngine.TopicRow cscRow = res.topicRows().stream()
                .filter(r -> r.topicItemId().equals(topicCsc))
                .findFirst()
                .orElseThrow();
        assertThat(cscRow.label()).isInstanceOf(Label.Strength.class);
    }

    @Test
    void ac47c_noRequiredGroupsAndNullMapidsMarksCoverageUnknownWhileKeepingStats() {
        UUID examId = UUID.randomUUID();
        List<AttemptFact> attempts = List.of(
                buildAttempt(examId, 1, NOW.minusSeconds(3000), null, 15, ItemOutcome.CORRECT),
                buildAttempt(examId, 1, NOW.minusSeconds(2000), null, 15, ItemOutcome.CORRECT),
                buildAttempt(examId, 1, NOW.minusSeconds(1000), null, 15, ItemOutcome.WRONG));

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", TOAN, AnalysisRange.D90),
                NOW,
                attempts,
                KnowledgeAncestry.empty(),
                List.of(),
                List.of("TOAN"),
                Map.of(TOAN, new SubjectInfo(TOAN, "TOAN", "Toán", "Math")),
                Map.of());

        assertThat(res.scopeLabel()).isInstanceOf(Label.NotEnough.class);
        assertThat(((Label.NotEnough) res.scopeLabel()).missing().coverageUnknown()).isTrue();
        assertThat(res.summary().attemptCount()).isEqualTo(3);
        assertThat(res.summary().answeredCount()).isEqualTo(45);
        assertThat(res.summary().correctCount()).isEqualTo(30);
    }

    private static AttemptFact buildAttempt(
            UUID examId, int versionNo, Instant finishedAt, UUID mapid, int count, ItemOutcome outcome) {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            items.add(new AnswerFact(
                    UUID.randomUUID(),
                    attemptId,
                    UUID.randomUUID(),
                    1,
                    QuestionType.SINGLE_CHOICE,
                    TOAN,
                    outcome,
                    finishedAt.minusSeconds(10),
                    finishedAt,
                    mapid == null ? List.of() : List.of(mapid)));
        }
        return new AttemptFact(
                attemptId, examId, versionNo, "Exam", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, finishedAt, null, null, null, Set.of(TOAN), items);
    }
}
