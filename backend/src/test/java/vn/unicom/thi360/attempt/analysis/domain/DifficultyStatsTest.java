package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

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

class DifficultyStatsTest {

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
    void ac91_ordersThVdUnassignedOmitsZeroRowsAndAppliesTenQuestionLevelThreshold() {
        UUID a1 = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        Map<UUID, LevelRef> levels = new HashMap<>();

        // 20 TH (14 correct -> 70%, FAIR)
        for (int i = 0; i < 20; i++) {
            UUID qid = UUID.randomUUID();
            levels.put(qid, TH);
            items.add(answer(a1, qid, i < 14 ? ItemOutcome.CORRECT : ItemOutcome.WRONG));
        }
        // 8 VD (2 correct -> 25%, NOT_ENOUGH since < 10)
        for (int i = 0; i < 8; i++) {
            UUID qid = UUID.randomUUID();
            levels.put(qid, VD);
            items.add(answer(a1, qid, i < 2 ? ItemOutcome.CORRECT : ItemOutcome.WRONG));
        }
        // 5 UNASSIGNED (1 correct -> 20%, NOT_ENOUGH since < 10)
        for (int i = 0; i < 5; i++) {
            items.add(answer(a1, UUID.randomUUID(), i < 1 ? ItemOutcome.CORRECT : ItemOutcome.WRONG));
        }

        LabelSample sample = LabelSample.build(List.of(attempt(a1, items)), null, KnowledgeAncestry.empty());
        List<DifficultyStats.Row> stats = DifficultyStats.compute(sample.forSubject(TOAN), levels);

        assertThat(stats).extracting(DifficultyStats.Row::levelCode).containsExactly("TH", "VD", "UNASSIGNED");

        DifficultyStats.Row thRow = stats.get(0);
        assertThat(thRow.levelItemId()).isEqualTo(TH.itemId());
        assertThat(thRow.sampleQuestions()).isEqualTo(20);
        assertThat(thRow.correct()).isEqualTo(14);
        assertThat(thRow.rate()).isCloseTo(0.7, within(1e-12));
        assertThat(thRow.level().code()).isEqualTo("FAIR");
        assertThat(thRow.level().wilsonLower()).isCloseTo(0.4810271799475211, within(1e-12));
        assertThat(thRow.level().wilsonUpper()).isCloseTo(0.8545227559784271, within(1e-12));

        DifficultyStats.Row vdRow = stats.get(1);
        assertThat(vdRow.sampleQuestions()).isEqualTo(8);
        assertThat(vdRow.correct()).isEqualTo(2);
        assertThat(vdRow.rate()).isCloseTo(0.25, within(1e-12));
        assertThat(vdRow.level().code()).isEqualTo("NOT_ENOUGH");
        assertThat(vdRow.level().rate()).isNull();

        DifficultyStats.Row unassignedRow = stats.get(2);
        assertThat(unassignedRow.levelItemId()).isNull();
        assertThat(unassignedRow.nameVi()).isEqualTo("Chưa gán mức độ");
        assertThat(unassignedRow.nameEn()).isEqualTo("Unassigned");
        assertThat(unassignedRow.sampleQuestions()).isEqualTo(5);
        assertThat(unassignedRow.correct()).isEqualTo(1);
        assertThat(unassignedRow.rate()).isCloseTo(0.2, within(1e-12));
        assertThat(unassignedRow.level().code()).isEqualTo("NOT_ENOUGH");
    }

    @Test
    void preservesFixedOrderNbThVdVdcUnassignedEvenWhenInputReversed() {
        UUID a1 = UUID.randomUUID();
        List<AnswerFact> items = new ArrayList<>();
        Map<UUID, LevelRef> levels = new HashMap<>();

        items.add(answer(a1, UUID.randomUUID(), ItemOutcome.CORRECT));
        for (LevelRef ref : List.of(VDC, VD, TH, NB)) {
            UUID qid = UUID.randomUUID();
            levels.put(qid, ref);
            items.add(answer(a1, qid, ItemOutcome.CORRECT));
        }

        LabelSample sample = LabelSample.build(List.of(attempt(a1, items)), null, KnowledgeAncestry.empty());
        List<DifficultyStats.Row> stats = DifficultyStats.compute(sample.forSubject(TOAN), levels);

        assertThat(stats).extracting(DifficultyStats.Row::levelCode)
                .containsExactly("NB", "TH", "VD", "VDC", "UNASSIGNED");
    }

    private static AnswerFact answer(UUID attemptId, UUID questionId, ItemOutcome outcome) {
        return new AnswerFact(
                UUID.randomUUID(), attemptId, questionId, 1, QuestionType.SINGLE_CHOICE, TOAN, outcome, T0, T0, List.of());
    }

    private static AttemptFact attempt(UUID attemptId, List<AnswerFact> items) {
        return new AttemptFact(
                attemptId, UUID.randomUUID(), 1, "Exam", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, T0, null, null, null, Set.of(TOAN), items);
    }
}
