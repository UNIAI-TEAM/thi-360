package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class AttemptMetricsTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID VAN = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final UUID LY = UUID.fromString("00000000-0000-7000-8200-000000000204");
    private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");

    @Test
    void ac37_rushBCompletionAndAccuracy() {
        UUID attemptId = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            items.add(item(attemptId, TOAN, ItemOutcome.CORRECT, T0));
        }
        for (int i = 0; i < 9; i++) {
            items.add(item(attemptId, TOAN, ItemOutcome.WRONG, T0));
        }
        for (int i = 0; i < 38; i++) {
            items.add(item(attemptId, TOAN, ItemOutcome.BLANK, T0));
        }
        AttemptFact attempt = attempt(attemptId, "HSA", "SUBJECT", TOAN, AttemptState.SCORED, T0, null, Set.of(TOAN), items);

        AttemptMetrics.Snapshot snap = AttemptMetrics.compute(List.of(attempt), TOAN, null, KnowledgeAncestry.empty());
        assertThat(snap.overall().countableCount()).isEqualTo(50);
        assertThat(snap.overall().answeredCount()).isEqualTo(12);
        assertThat(snap.overall().blankCount()).isEqualTo(38);
        assertThat(snap.overall().completionRate()).isCloseTo(0.24, within(1e-9));
        assertThat(snap.overall().accuracyRate()).isCloseTo(0.25, within(1e-9));
    }

    @Test
    void ac40_fullAttemptCountsOnceWholeExamAndOncePerSubjectWithoutSummingScores() {
        UUID fullId = UUID.randomUUID();
        AttemptFact full = attempt(
                fullId, "HSA", "FULL", null, AttemptState.SCORED, T0, new BigDecimal("112.5"),
                Set.of(TOAN, VAN),
                List.of(
                        item(fullId, TOAN, ItemOutcome.CORRECT, T0),
                        item(fullId, VAN, ItemOutcome.WRONG, T0)));

        UUID subjId = UUID.randomUUID();
        AttemptFact mathOnly = attempt(
                subjId, "HSA", "SUBJECT", TOAN, AttemptState.SCORED, T0.plusSeconds(3600), new BigDecimal("42.0"),
                Set.of(TOAN),
                List.of(item(subjId, TOAN, ItemOutcome.CORRECT, T0.plusSeconds(3600))));

        AttemptMetrics.Snapshot whole = AttemptMetrics.compute(List.of(full, mathOnly), null, null, KnowledgeAncestry.empty());
        assertThat(whole.overall().attemptCount()).isEqualTo(2);
        assertThat(whole.bySubject().get(TOAN).attemptCount()).isEqualTo(2);
        assertThat(whole.bySubject().get(VAN).attemptCount()).isEqualTo(1);
        // Only FULL attempt contributes to fullExamScores; SUBJECT score is never summed into full scores.
        assertThat(whole.fullExamScores()).hasSize(1);
        assertThat(whole.fullExamScores().getFirst().attemptId()).isEqualTo(fullId);
        assertThat(whole.fullExamScores().getFirst().displayScore()).isEqualByComparingTo("112.5");
    }

    @Test
    void ac47d_blankOnlyAndPendingReviewOnlyHaveNullAccuracyWhileAllWrongIsZero() {
        UUID blankOnlyId = UUID.randomUUID();
        AttemptFact blankOnly = attempt(
                blankOnlyId, "HSA", "SUBJECT", TOAN, AttemptState.SCORED, T0, null,
                Set.of(TOAN),
                List.of(item(blankOnlyId, TOAN, ItemOutcome.BLANK, T0)));

        UUID pendingEssayOnlyId = UUID.randomUUID();
        AttemptFact pendingEssayOnly = attempt(
                pendingEssayOnlyId, "HSA", "SUBJECT", TOAN, AttemptState.PENDING_REVIEW, T0.plusSeconds(60), null,
                Set.of(TOAN),
                List.of());

        UUID allWrongId = UUID.randomUUID();
        List<AnswerFact> tenWrong = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tenWrong.add(item(allWrongId, TOAN, ItemOutcome.WRONG, T0.plusSeconds(120)));
        }
        AttemptFact allWrong = attempt(
                allWrongId, "HSA", "SUBJECT", TOAN, AttemptState.SCORED, T0.plusSeconds(120), null,
                Set.of(TOAN),
                tenWrong);

        List<ProgressPoint> points = ProgressCalculator.compute(
                List.of(blankOnly, pendingEssayOnly, allWrong),
                TOAN,
                null,
                KnowledgeAncestry.empty(),
                List.of(),
                Map.of(TOAN, new ProgressCalculator.SubjectInfo(TOAN, "TOAN", "Toán", "Math")));

        assertThat(points).hasSize(3);
        assertThat(points.get(0).accuracyRate()).isNull();
        assertThat(points.get(0).noAnsweredItems()).isTrue();
        assertThat(points.get(0).completionRate()).isEqualTo(0.0);

        assertThat(points.get(1).accuracyRate()).isNull();
        assertThat(points.get(1).noAnsweredItems()).isTrue();
        assertThat(points.get(1).completionRate()).isNull();

        assertThat(points.get(2).accuracyRate()).isEqualTo(0.0);
        assertThat(points.get(2).noAnsweredItems()).isFalse();
    }

    @Test
    void ac46_mandatoryUnpracticedSubjectShownAndElectiveOmitted() {
        UUID attemptId = UUID.randomUUID();
        AttemptFact mathAttempt = attempt(
                attemptId, "HSA", "SUBJECT", TOAN, AttemptState.SCORED, T0, null,
                Set.of(TOAN),
                List.of(item(attemptId, TOAN, ItemOutcome.CORRECT, T0)));

        Map<UUID, ProgressCalculator.SubjectInfo> dir = Map.of(
                TOAN, new ProgressCalculator.SubjectInfo(TOAN, "TOAN", "Toán", "Math"),
                VAN, new ProgressCalculator.SubjectInfo(VAN, "VAN", "Văn", "Literature"),
                LY, new ProgressCalculator.SubjectInfo(LY, "LY", "Vật lí", "Physics"));

        PracticeAnalysisEngine.AnalysisResult res = PracticeAnalysisEngine.analyze(
                UUID.randomUUID(),
                new AnalysisScope("HSA", null, AnalysisRange.D90),
                T0.plusSeconds(3600),
                List.of(mathAttempt),
                KnowledgeAncestry.empty(),
                List.of(),
                List.of("TOAN", "VAN"),
                dir,
                Map.of());

        assertThat(res.subjectRows()).extracting(PracticeAnalysisEngine.SubjectRow::subjectCode)
                .containsExactly("TOAN", "VAN");
        assertThat(res.subjectRows().get(0).practiceStatus())
                .isEqualTo(PracticeAnalysisEngine.PracticeStatus.NOT_ENOUGH_SAMPLE);
        assertThat(res.subjectRows().get(1).practiceStatus())
                .isEqualTo(PracticeAnalysisEngine.PracticeStatus.UNPRACTICED);
        assertThat(res.notices()).extracting(AnalysisNotice::code)
                .contains(AnalysisNotice.Code.PARTIAL_SUBJECTS_PRACTICED);
    }

    private static AnswerFact item(UUID attemptId, UUID subjectId, ItemOutcome outcome, Instant at) {
        return new AnswerFact(
                UUID.randomUUID(), attemptId, UUID.randomUUID(), 1, QuestionType.SINGLE_CHOICE, subjectId, outcome, at, at, List.of());
    }

    private static AttemptFact attempt(
            UUID id,
            String kind,
            String scope,
            UUID subjectId,
            AttemptState state,
            Instant finishedAt,
            BigDecimal displayScore,
            Set<UUID> inScopeSubjects,
            List<AnswerFact> items) {
        return new AttemptFact(
                id,
                UUID.randomUUID(),
                1,
                "Exam",
                kind,
                scope,
                subjectId,
                UUID.randomUUID(),
                state,
                finishedAt,
                displayScore,
                displayScore != null ? new BigDecimal("150") : null,
                displayScore != null ? new BigDecimal("150") : null,
                inScopeSubjects,
                items);
    }
}
