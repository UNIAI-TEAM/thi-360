package vn.unicom.thi360.attempt.result;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.PreliminaryResultView;
import vn.unicom.thi360.attempt.application.result.PreliminaryScore;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.NavigationMode;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.CriterionDraft;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.AggregatedScore;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.ItemInput;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.PartInput;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class PreliminaryScoreTest {

    private static final Instant NOW = Instant.parse("2026-12-12T03:00:00Z");
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Test
    void ac4_linearScalingMatchesScoreAggregatorDirectly() {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("LINEAR", new BigDecimal("150"), new BigDecimal("50"));

        AttemptItem mcq = gradedMcq(attempt.getId(), partId, 1, new BigDecimal("30"), new BigDecimal("30"));
        AttemptItem essay1 = pendingEssay(attempt.getId(), partId, 2, new BigDecimal("10"));
        AttemptItem essay2 = pendingEssay(attempt.getId(), partId, 3, new BigDecimal("10"));

        EssayAiDraftRecord d1 = readyDraft(essay1.getId(), new BigDecimal("7"), Confidence.HIGH, List.of(), "Tốt");
        EssayAiDraftRecord d2 = readyDraft(essay2.getId(), new BigDecimal("6"), Confidence.MEDIUM, List.of(), "Khá");

        List<AttemptItem> items = List.of(mcq, essay1, essay2);
        ScoreAggregator.Input baseInput = scoreInput(attempt, partId, new BigDecimal("50"), items);

        PreliminaryScore.PendingDrafts pending =
                PreliminaryScore.classify(attempt, items, ids -> List.of(d1, d2));
        Optional<PreliminaryResultView> prelimOpt = PreliminaryScore.of(pending, Map.of(), baseInput);
        assertThat(prelimOpt).isPresent();
        PreliminaryResultView prelim = prelimOpt.get();
        assertThat(prelim.items()).hasSize(2);
        assertThat(prelim.total()).isNotNull();

        ScoreAggregator.Input expectedDirectInput = new ScoreAggregator.Input(
                attempt.getExamKindCode(),
                "LINEAR",
                new BigDecimal("150"),
                baseInput.parts(),
                List.of(
                        itemInput(mcq, new BigDecimal("30"), ItemOutcome.CORRECT),
                        itemInput(essay1, new BigDecimal("7"), ItemOutcome.PARTIAL),
                        itemInput(essay2, new BigDecimal("6"), ItemOutcome.PARTIAL)),
                List.of(),
                null);
        AggregatedScore expected = ScoreAggregator.aggregate(expectedDirectInput);

        assertThat(prelim.total().rawScore()).isEqualByComparingTo("43");
        assertThat(prelim.total().rawScore()).isEqualByComparingTo(expected.rawScore());
        assertThat(prelim.total().displayScore()).isEqualByComparingTo("129");
        assertThat(prelim.total().displayScore()).isEqualByComparingTo(expected.displayScore());
        assertThat(prelim.total().scaleMax()).isEqualByComparingTo("150");
        assertThat(prelim.total().scaleMax()).isEqualByComparingTo(expected.scaleMax());
    }

    @Test
    void linearFractionalScalingMatchesScoreAggregatorWithoutDrift() {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("LINEAR", new BigDecimal("100"), new BigDecimal("60"));

        AttemptItem mcq = gradedMcq(attempt.getId(), partId, 1, new BigDecimal("40"), new BigDecimal("35"));
        AttemptItem essay = pendingEssay(attempt.getId(), partId, 2, new BigDecimal("20"));
        EssayAiDraftRecord draft = readyDraft(essay.getId(), new BigDecimal("6"), Confidence.HIGH, List.of(), "Ổn");

        List<AttemptItem> items = List.of(mcq, essay);
        ScoreAggregator.Input baseInput = scoreInput(attempt, partId, new BigDecimal("60"), items);

        PreliminaryScore.PendingDrafts pending =
                PreliminaryScore.classify(attempt, items, ids -> List.of(draft));
        PreliminaryResultView prelim = PreliminaryScore.of(pending, Map.of(), baseInput).orElseThrow();

        AggregatedScore direct = ScoreAggregator.aggregate(new ScoreAggregator.Input(
                attempt.getExamKindCode(),
                "LINEAR",
                new BigDecimal("100"),
                baseInput.parts(),
                List.of(
                        itemInput(mcq, new BigDecimal("35"), ItemOutcome.PARTIAL),
                        itemInput(essay, new BigDecimal("6"), ItemOutcome.PARTIAL)),
                List.of(),
                null));

        assertThat(prelim.total().rawScore()).isEqualByComparingTo(direct.rawScore());
        assertThat(prelim.total().displayScore()).isEqualByComparingTo(direct.displayScore());
        assertThat(prelim.total().scaleMax()).isEqualByComparingTo(direct.scaleMax());
    }

    @Test
    void lowConfidenceExcludedAndSuppressesTotal() {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("RAW", null, new BigDecimal("50"));
        AttemptItem mcq = gradedMcq(attempt.getId(), partId, 1, new BigDecimal("30"), new BigDecimal("30"));
        AttemptItem essay1 = pendingEssay(attempt.getId(), partId, 2, new BigDecimal("10"));
        AttemptItem essay2 = pendingEssay(attempt.getId(), partId, 3, new BigDecimal("10"));

        EssayAiDraftRecord d1 = readyDraft(essay1.getId(), new BigDecimal("7"), Confidence.HIGH, List.of(), "OK");
        EssayAiDraftRecord d2 = readyDraft(essay2.getId(), new BigDecimal("6"), Confidence.LOW, List.of(), "Uncertain");

        List<AttemptItem> items = List.of(mcq, essay1, essay2);
        PreliminaryScore.PendingDrafts pending =
                PreliminaryScore.classify(attempt, items, ids -> List.of(d1, d2));
        PreliminaryResultView prelim = PreliminaryScore.of(
                        pending, Map.of(), scoreInput(attempt, partId, new BigDecimal("50"), items))
                .orElseThrow();

        assertThat(prelim.items()).hasSize(1);
        assertThat(prelim.items().getFirst().itemId()).isEqualTo(essay1.getId());
        assertThat(prelim.total()).isNull();
    }

    @Test
    void regradingAttemptReturnsEmptyAndNotGenerating() {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("RAW", null, new BigDecimal("10"));
        attempt.applyGradingResult(
                false,
                new BigDecimal("10"),
                new BigDecimal("8"),
                new BigDecimal("8"),
                Map.of(),
                NOW,
                NOW);
        attempt.reopenForRegrading(NOW);

        AttemptItem essay = pendingEssay(attempt.getId(), partId, 1, new BigDecimal("10"));
        EssayAiDraftRecord ready = readyDraft(essay.getId(), new BigDecimal("7"), Confidence.HIGH, List.of(), "AI");
        EssayAiDraftRecord generating = EssayAiDraftRecord.forAutoDecision(
                essay.getId(), EssayAiAutoDecision.REQUESTED, NOW);
        generating.markGenerating("rk-gen", NOW);

        PreliminaryScore.PendingDrafts classifiedReady =
                PreliminaryScore.classify(attempt, List.of(essay), ids -> List.of(ready));
        PreliminaryScore.PendingDrafts classifiedGenerating =
                PreliminaryScore.classify(attempt, List.of(essay), ids -> List.of(generating));

        assertThat(PreliminaryScore.of(
                        classifiedReady,
                        Map.of(),
                        scoreInput(attempt, partId, new BigDecimal("10"), List.of(essay))))
                .isEmpty();
        assertThat(classifiedGenerating.hasGenerating()).isFalse();
        assertThat(classifiedReady.showableByItemId()).isEmpty();
    }

    @Test
    void scaledCriteriaUsesRubricScaleForHundredthAndTenThousandth() throws Exception {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("RAW", null, new BigDecimal("0.125"));
        AttemptItem essay = pendingEssay(attempt.getId(), partId, 1, new BigDecimal("0.1250"));

        JsonNode snap = MAPPER.readTree("""
                {
                  "body": {
                    "rubric": [
                      {"id": "c1", "description": "Tiêu chí 1", "points": 1},
                      {"id": "c2", "description": "Tiêu chí 2", "points": 2}
                    ]
                  }
                }
                """);
        EssayAiDraftRecord draft = readyDraft(
                essay.getId(),
                new BigDecimal("0.125"),
                Confidence.HIGH,
                List.of(
                        new CriterionDraft("c1", new BigDecimal("0.0417"), "Lý do 1"),
                        new CriterionDraft("c2", new BigDecimal("0.0833"), "Lý do 2")),
                "Tốt");

        PreliminaryScore.PendingDrafts pending =
                PreliminaryScore.classify(attempt, List.of(essay), ids -> List.of(draft));
        PreliminaryResultView prelim = PreliminaryScore.of(
                        pending,
                        Map.of(new VersionKey(essay.getQuestionId(), essay.getQuestionVersionNo()), snap),
                        scoreInput(attempt, partId, new BigDecimal("0.125"), List.of(essay)))
                .orElseThrow();

        var criteria = prelim.items().getFirst().criteria();
        assertThat(criteria).hasSize(2);
        assertThat(criteria.get(0).name()).isEqualTo("Tiêu chí 1");
        assertThat(criteria.get(0).points()).isEqualByComparingTo("0.0417");
        assertThat(criteria.get(0).max()).isEqualByComparingTo("0.0417");
        assertThat(criteria.get(1).name()).isEqualTo("Tiêu chí 2");
        assertThat(criteria.get(1).points()).isEqualByComparingTo("0.0833");
        assertThat(criteria.get(1).max()).isEqualByComparingTo("0.0833");
        assertThat(prelim.total().rawScore()).isEqualByComparingTo("0.125");
    }

    @Test
    void hasGeneratingDraftIgnoresFinalizedEssay() {
        UUID partId = UUID.randomUUID();
        Attempt attempt = pendingAttempt("RAW", null, new BigDecimal("20"));
        AttemptItem finalized = pendingEssay(attempt.getId(), partId, 1, new BigDecimal("10"));
        finalized.recordGrading(new BigDecimal("8"), ItemOutcome.PARTIAL, Map.of());
        AttemptItem pending = pendingEssay(attempt.getId(), partId, 2, new BigDecimal("10"));

        EssayAiDraftRecord genOnFinalized = EssayAiDraftRecord.forAutoDecision(
                finalized.getId(), EssayAiAutoDecision.REQUESTED, NOW);
        genOnFinalized.markGenerating("rk-1", NOW);

        EssayAiDraftRecord readyOnPending = readyDraft(
                pending.getId(), new BigDecimal("6"), Confidence.HIGH, List.of(), "Xong");

        assertThat(PreliminaryScore.classify(
                        attempt, List.of(finalized, pending), ids -> List.of(genOnFinalized, readyOnPending)).hasGenerating())
                .isFalse();

        EssayAiDraftRecord genOnPending = EssayAiDraftRecord.forAutoDecision(
                pending.getId(), EssayAiAutoDecision.REQUESTED, NOW);
        genOnPending.markGenerating("rk-2", NOW);

        assertThat(PreliminaryScore.classify(
                        attempt, List.of(finalized, pending), ids -> List.of(genOnFinalized, genOnPending)).hasGenerating())
                .isTrue();
    }

    private static Attempt pendingAttempt(String practiceScoring, BigDecimal referenceMax, BigDecimal maxScore) {
        Attempt attempt = Attempt.start(
                UUID.randomUUID(),
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                UUID.randomUUID(),
                UUID.randomUUID(),
                "Bài thi tự luận",
                UUID.randomUUID(),
                "HSA",
                "FULL",
                null,
                null,
                AttemptTiming.SHARED,
                NavigationMode.FREE,
                Map.of(),
                1L,
                UUID.randomUUID(),
                practiceScoring,
                referenceMax,
                maxScore,
                "idem-" + UUID.randomUUID(),
                NOW);
        attempt.open(1, NOW, NOW.plusSeconds(3600));
        attempt.close(EndReason.SUBMITTED, NOW.plusSeconds(600), NOW.plusSeconds(600));
        attempt.applyGradingResult(true, maxScore, null, null, Map.of(), null, NOW.plusSeconds(601));
        return attempt;
    }

    private static AttemptItem gradedMcq(
            UUID attemptId, UUID partId, int ord, BigDecimal max, BigDecimal earned) {
        AttemptItem item = AttemptItem.create(
                UUID.randomUUID(),
                attemptId,
                partId,
                UUID.randomUUID(),
                "sec-1",
                null,
                "blk-1",
                null,
                ord,
                ord,
                1,
                UUID.randomUUID(),
                1,
                QuestionType.SINGLE_CHOICE,
                max,
                List.of("a", "b"));
        item.recordGrading(earned, earned.compareTo(max) == 0 ? ItemOutcome.CORRECT : ItemOutcome.PARTIAL, Map.of());
        return item;
    }

    private static AttemptItem pendingEssay(UUID attemptId, UUID partId, int ord, BigDecimal max) {
        AttemptItem item = AttemptItem.create(
                UUID.randomUUID(),
                attemptId,
                partId,
                UUID.randomUUID(),
                "sec-1",
                null,
                "blk-essay",
                null,
                ord,
                ord,
                1,
                UUID.randomUUID(),
                1,
                QuestionType.ESSAY,
                max,
                null);
        item.recordGrading(null, ItemOutcome.PENDING_REVIEW, Map.of("wordCount", 25));
        return item;
    }

    private static EssayAiDraftRecord readyDraft(
            UUID itemId, BigDecimal points, Confidence confidence, List<CriterionDraft> criteria, String summary) {
        EssayAiDraftRecord rec = EssayAiDraftRecord.forAutoDecision(itemId, EssayAiAutoDecision.REQUESTED, NOW);
        rec.markGenerating("rk-" + itemId, NOW);
        rec.publish(new EssayAiDraft(criteria, points, summary, confidence), UUID.randomUUID(), NOW);
        return rec;
    }

    private static ScoreAggregator.Input scoreInput(
            Attempt attempt, UUID partId, BigDecimal maxPoints, List<AttemptItem> items) {
        PartInput part = new PartInput(partId, "P1", "Phần 1", 0, PartState.CLOSED, maxPoints, items.size());
        List<ItemInput> itemInputs = items.stream()
                .map(i -> itemInput(i, i.getEarnedPoints(), i.getOutcome()))
                .toList();
        return new ScoreAggregator.Input(
                attempt.getExamKindCode(),
                attempt.getPracticeScoring(),
                attempt.getReferenceMax(),
                List.of(part),
                itemInputs,
                List.of(),
                attempt.getScoringSettings());
    }

    private static ItemInput itemInput(AttemptItem i, BigDecimal earned, ItemOutcome outcome) {
        return new ItemInput(
                i.getId(),
                i.getPartId(),
                i.getParentItemId(),
                i.getSubjectItemId(),
                i.getSectionId(),
                i.getComponentCode(),
                i.getQuestionType(),
                i.getUnitCount(),
                i.isInScope(),
                i.getPointsMax(),
                earned,
                outcome,
                i.getGradingDetail());
    }
}
