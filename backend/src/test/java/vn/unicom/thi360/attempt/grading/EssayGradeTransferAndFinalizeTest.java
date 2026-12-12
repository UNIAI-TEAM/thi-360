package vn.unicom.thi360.attempt.grading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.domain.EssayCriterionScore;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;

class EssayGradeTransferAndFinalizeTest {

    @Test
    void transferToKeepsDraftScoresCriteriaAndCommentForNewHolder() {
        UUID itemId = UUID.randomUUID();
        UUID holderB = UUID.randomUUID();
        UUID holderA = UUID.randomUUID();
        Instant t0 = Instant.parse("2026-12-12T01:00:00Z");
        Instant t1 = Instant.parse("2026-12-12T01:10:00Z");
        Instant t2 = Instant.parse("2026-12-12T01:20:00Z");

        EssayGrade draft = EssayGrade.claim(UUID.randomUUID(), itemId, holderB, 2, t0);
        List<EssayCriterionScore> criteria = List.of(
                new EssayCriterionScore("c1", new BigDecimal("3"), "Tốt"),
                new EssayCriterionScore("c2", new BigDecimal("2"), "Khá"));
        draft.saveDraft(criteria, new BigDecimal("5"), "Nháp B", t1);

        UUID transferredId = UUID.randomUUID();
        EssayGrade transferred = draft.transferTo(transferredId, holderA, t2);
        assertThat(transferred.getId()).isEqualTo(transferredId);
        assertThat(transferred.getId()).isNotEqualTo(draft.getId());
        assertThat(transferred.getAttemptItemId()).isEqualTo(itemId);
        assertThat(transferred.getGraderId()).isEqualTo(holderA);
        assertThat(transferred.getState()).isEqualTo(EssayGradeState.DRAFT);
        assertThat(transferred.getPoints()).isEqualByComparingTo("5");
        assertThat(transferred.getComment()).isEqualTo("Nháp B");
        assertThat(transferred.getCriteria()).containsExactlyElementsOf(criteria);
        assertThat(transferred.getGradingGuideVersion()).isEqualTo(2);
        assertThat(transferred.getClaimedAt()).isEqualTo(t2);
        assertThat(transferred.getLastActivityAt()).isEqualTo(t2);

        draft.markSuperseded(transferred.getId(), t2);
        assertThatThrownBy(() -> draft.transferTo(UUID.randomUUID(), holderA, t2))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void finalizeGradePersistsImmutableRoundSlaAndAiMetadata() {
        Instant t0 = Instant.parse("2026-12-12T01:00:00Z");
        Instant slaStart = Instant.parse("2026-12-11T01:00:00Z");
        Instant dueAt = Instant.parse("2026-12-16T01:00:00Z");
        UUID prevFinalId = UUID.randomUUID();
        UUID aiOutputId = UUID.randomUUID();

        EssayGrade grade = EssayGrade.claim(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), 1, t0);
        EssayGrade.FinalizationMetadata meta = new EssayGrade.FinalizationMetadata(
                GradingRound.FIRST,
                null,
                slaStart,
                dueAt,
                prevFinalId,
                aiOutputId,
                new BigDecimal("7.0000"),
                Boolean.FALSE);

        grade.finalizeGrade(
                List.of(new EssayCriterionScore("c1", new BigDecimal("6"), null)),
                new BigDecimal("6"),
                "Chốt",
                meta,
                t0.plusSeconds(30));

        assertThat(grade.getState()).isEqualTo(EssayGradeState.FINAL);
        assertThat(grade.getRound()).isEqualTo(GradingRound.FIRST);
        assertThat(grade.getRegradeCaseId()).isNull();
        assertThat(grade.getSlaStartAt()).isEqualTo(slaStart);
        assertThat(grade.getDueAt()).isEqualTo(dueAt);
        assertThat(grade.getPreviousFinalId()).isEqualTo(prevFinalId);
        assertThat(grade.getAiOutputId()).isEqualTo(aiOutputId);
        assertThat(grade.getAiPoints()).isEqualByComparingTo("7.0000");
        assertThat(grade.getMatchesAi()).isFalse();
    }
}
