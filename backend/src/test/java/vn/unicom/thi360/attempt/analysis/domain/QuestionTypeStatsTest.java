package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class QuestionTypeStatsTest {

    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");
    private static final UUID VAN = UUID.fromString("00000000-0000-7000-8200-000000000202");
    private static final Instant T0 = Instant.parse("2026-12-09T03:00:00Z");

    @Test
    void ac83_singleChoiceEligibleAndShortAnswerMissingFourQuestions() {
        UUID a1 = UUID.randomUUID();
        UUID a2 = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            items.add(answer(a1, TOAN, QuestionType.SINGLE_CHOICE, ItemOutcome.CORRECT));
        }
        for (int i = 0; i < 3; i++) {
            items.add(answer(a2, TOAN, QuestionType.SINGLE_CHOICE, ItemOutcome.WRONG));
        }
        for (int i = 0; i < 6; i++) {
            items.add(answer(a1, TOAN, QuestionType.SHORT_ANSWER, i < 4 ? ItemOutcome.CORRECT : ItemOutcome.WRONG));
        }

        LabelSample sample = LabelSample.build(List.of(attempt(a1, TOAN, items)), null, KnowledgeAncestry.empty());
        List<QuestionTypeStats.Row> stats = QuestionTypeStats.compute(sample.forSubject(TOAN));

        assertThat(stats).hasSize(2);

        QuestionTypeStats.Row sc = stats.get(0);
        assertThat(sc.questionType()).isEqualTo(QuestionType.SINGLE_CHOICE);
        assertThat(sc.sampleQuestions()).isEqualTo(12);
        assertThat(sc.correct()).isEqualTo(9);
        assertThat(sc.partial()).isZero();
        assertThat(sc.wrong()).isEqualTo(3);
        assertThat(sc.rate()).isCloseTo(0.75, within(1e-12));
        assertThat(sc.level().code()).isEqualTo("FAIR");
        assertThat(sc.level().wilsonLower()).isCloseTo(0.4676946629183366, within(1e-12));
        assertThat(sc.level().wilsonUpper()).isCloseTo(0.9110583323051143, within(1e-12));
        assertThat(sc.label()).isInstanceOf(Label.Neutral.class);
        assertThat(sc.missingQuestions()).isZero();

        QuestionTypeStats.Row sa = stats.get(1);
        assertThat(sa.questionType()).isEqualTo(QuestionType.SHORT_ANSWER);
        assertThat(sa.sampleQuestions()).isEqualTo(6);
        assertThat(sa.rate()).isNull();
        assertThat(sa.level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(sa.level().rate()).isNull();
        assertThat(sa.label()).isNull();
        assertThat(sa.missingQuestions()).isEqualTo(4);
    }

    @Test
    void ac84_questionSetParentRejectedAndChildrenCountedUnderOwnType() {
        UUID a1 = UUID.randomUUID();
        assertThatThrownBy(() -> new AnswerFact(
                UUID.randomUUID(), a1, UUID.randomUUID(), 1, QuestionType.QUESTION_SET, TOAN, ItemOutcome.CORRECT, T0, T0, List.of()))
                .isInstanceOf(IllegalArgumentException.class);

        List<AnswerFact> children = List.of(
                answer(a1, TOAN, QuestionType.TRUE_FALSE, ItemOutcome.CORRECT),
                answer(a1, TOAN, QuestionType.TRUE_FALSE, ItemOutcome.PARTIAL),
                answer(a1, TOAN, QuestionType.TRUE_FALSE, ItemOutcome.WRONG));
        LabelSample sample = LabelSample.build(List.of(attempt(a1, TOAN, children)), null, KnowledgeAncestry.empty());
        List<QuestionTypeStats.Row> stats = QuestionTypeStats.compute(sample.forSubject(TOAN));

        assertThat(stats).hasSize(1);
        assertThat(stats.getFirst().questionType()).isEqualTo(QuestionType.TRUE_FALSE);
        assertThat(stats.getFirst().sampleQuestions()).isEqualTo(3);
        assertThat(stats.getFirst().missingQuestions()).isEqualTo(7);
    }

    @Test
    void ac85_typesAreNeverMergedAcrossSubjects() {
        UUID a1 = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            items.add(answer(a1, TOAN, QuestionType.SINGLE_CHOICE, ItemOutcome.CORRECT));
            items.add(answer(a1, VAN, QuestionType.SINGLE_CHOICE, ItemOutcome.CORRECT));
        }
        AttemptFact full = new AttemptFact(
                a1, UUID.randomUUID(), 1, "HSA Full", "HSA", "FULL", null, UUID.randomUUID(),
                AttemptState.SCORED, T0, null, null, null, Set.of(TOAN, VAN), items);

        LabelSample sample = LabelSample.build(List.of(full), null, KnowledgeAncestry.empty());
        List<QuestionTypeStats.Row> mathStats = QuestionTypeStats.compute(sample.forSubject(TOAN));
        List<QuestionTypeStats.Row> litStats = QuestionTypeStats.compute(sample.forSubject(VAN));

        assertThat(mathStats).hasSize(1);
        assertThat(mathStats.getFirst().sampleQuestions()).isEqualTo(6);
        assertThat(mathStats.getFirst().level().code()).isEqualTo("NOT_ENOUGH");

        assertThat(litStats).hasSize(1);
        assertThat(litStats.getFirst().sampleQuestions()).isEqualTo(6);
        assertThat(litStats.getFirst().level().code()).isEqualTo("NOT_ENOUGH");
    }

    @Test
    void r15_tieBreakFollowsFixedOrderNotEnumDeclarationOrder() {
        UUID a1 = UUID.randomUUID();
        // Insert in reverse order with identical count (2 each) so tie-breaker fully governs ordering.
        List<AnswerFact> items = new ArrayList<>();
        List<QuestionType> reverse = List.of(
                QuestionType.ESSAY,
                QuestionType.MATCHING,
                QuestionType.CLOZE,
                QuestionType.SHORT_ANSWER,
                QuestionType.TRUE_FALSE,
                QuestionType.MULTIPLE_CHOICE,
                QuestionType.SINGLE_CHOICE);
        for (QuestionType type : reverse) {
            items.add(answer(a1, TOAN, type, ItemOutcome.CORRECT));
            items.add(answer(a1, TOAN, type, ItemOutcome.WRONG));
        }

        LabelSample sample = LabelSample.build(List.of(attempt(a1, TOAN, items)), null, KnowledgeAncestry.empty());
        List<QuestionTypeStats.Row> stats = QuestionTypeStats.compute(sample.forSubject(TOAN));

        assertThat(stats)
                .extracting(QuestionTypeStats.Row::questionType)
                .containsExactly(
                        QuestionType.SINGLE_CHOICE,
                        QuestionType.MULTIPLE_CHOICE,
                        QuestionType.TRUE_FALSE,
                        QuestionType.SHORT_ANSWER,
                        QuestionType.CLOZE,
                        QuestionType.MATCHING,
                        QuestionType.ESSAY);
    }

    private static AnswerFact answer(UUID attemptId, UUID subjectId, QuestionType type, ItemOutcome outcome) {
        return new AnswerFact(UUID.randomUUID(), attemptId, UUID.randomUUID(), 1, type, subjectId, outcome, T0, T0, List.of());
    }

    private static AttemptFact attempt(UUID attemptId, UUID subjectId, List<AnswerFact> items) {
        return new AttemptFact(
                attemptId, UUID.randomUUID(), 1, "Exam", "HSA", "SUBJECT", subjectId, UUID.randomUUID(),
                AttemptState.SCORED, T0, null, null, null, Set.of(subjectId), items);
    }
}
