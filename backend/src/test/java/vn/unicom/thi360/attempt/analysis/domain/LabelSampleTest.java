package vn.unicom.thi360.attempt.analysis.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

class LabelSampleTest {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final UUID TOAN = UUID.fromString("00000000-0000-7000-8200-000000000201");

    @Test
    void ac38_firstValidAnswerWinsInSampleWhileAttemptMetricsCountAllThree() {
        UUID qX = UUID.randomUUID();
        Instant t1 = Instant.parse("2026-12-01T08:00:00Z");
        Instant t2 = Instant.parse("2026-12-02T08:00:00Z");
        Instant t3 = Instant.parse("2026-12-03T08:00:00Z");

        AttemptFact a1 = singleItemAttempt(qX, ItemOutcome.WRONG, t1, t1, List.of());
        AttemptFact a2 = singleItemAttempt(qX, ItemOutcome.CORRECT, t2, t2, List.of());
        AttemptFact a3 = singleItemAttempt(qX, ItemOutcome.CORRECT, t3, t3, List.of());

        LabelSample sample = LabelSample.build(List.of(a3, a1, a2), null, KnowledgeAncestry.empty());
        assertThat(sample.forSubject(TOAN)).hasSize(1);
        assertThat(sample.forSubject(TOAN).getFirst().answer().outcome()).isEqualTo(ItemOutcome.WRONG);
        assertThat(sample.forSubject(TOAN).getFirst().answer().attemptId()).isEqualTo(a1.attemptId());

        AttemptMetrics.Snapshot metrics = AttemptMetrics.compute(List.of(a1, a2, a3), TOAN, null, KnowledgeAncestry.empty());
        assertThat(metrics.overall().attemptCount()).isEqualTo(3);
        assertThat(metrics.overall().answeredCount()).isEqualTo(3);
        assertThat(metrics.overall().correctCount()).isEqualTo(2);
    }

    @Test
    void ac41_questionWithTwoTopicsEntersBothTopicsAndCountsOnceInSubjectWhileNullMapidEntersSubjectOnly() {
        UUID ch = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        UUID b2 = UUID.randomUUID();
        UUID l1 = UUID.randomUUID();
        UUID l2 = UUID.randomUUID();
        KnowledgeNode chNode = new KnowledgeNode(ch, "CH", "Chương", "Ch", (short) 1);
        KnowledgeNode b1Node = new KnowledgeNode(b1, "B1", "Bài 1", "L1", (short) 2);
        KnowledgeNode b2Node = new KnowledgeNode(b2, "B2", "Bài 2", "L2", (short) 2);
        KnowledgeNode l1Node = new KnowledgeNode(l1, "L1", "Lá 1", "Leaf 1", (short) 3);
        KnowledgeNode l2Node = new KnowledgeNode(l2, "L2", "Lá 2", "Leaf 2", (short) 3);
        KnowledgeAncestry ancestry = new KnowledgeAncestry(Map.of(
                l1, List.of(chNode, b1Node, l1Node),
                l2, List.of(chNode, b2Node, l2Node)));

        Instant t = Instant.parse("2026-12-05T08:00:00Z");
        AttemptFact twoTopics = singleItemAttempt(UUID.randomUUID(), ItemOutcome.CORRECT, t, t, List.of(l1, l2));
        AttemptFact noMapid = singleItemAttempt(UUID.randomUUID(), ItemOutcome.WRONG, t.plusSeconds(10), t.plusSeconds(10), List.of());

        LabelSample sample = LabelSample.build(List.of(twoTopics, noMapid), null, ancestry);
        assertThat(sample.forSubject(TOAN)).hasSize(2);
        assertThat(sample.topicsForSubject(TOAN).get(b1)).hasSize(1);
        assertThat(sample.topicsForSubject(TOAN).get(b2)).hasSize(1);
    }

    @Test
    void ac45_thirtyDayRangeExcludesQuestionFirstAnsweredFortyDaysAgoAndHonorsVnMidnightBoundary() {
        Instant now = ZonedDateTime.of(2026, 12, 30, 14, 0, 0, 0, VN).toInstant();
        Instant from30 = AnalysisRange.D30.fromInstant(now); // 2026-12-01 00:00 +07:00

        UUID qOld = UUID.randomUUID();
        Instant fortyDaysAgo = ZonedDateTime.of(2026, 11, 20, 10, 0, 0, 0, VN).toInstant();
        Instant tenDaysAgo = ZonedDateTime.of(2026, 12, 20, 10, 0, 0, 0, VN).toInstant();

        Instant boundaryOut = ZonedDateTime.of(2026, 11, 30, 23, 59, 0, 0, VN).toInstant();
        Instant boundaryIn = ZonedDateTime.of(2026, 12, 1, 23, 59, 0, 0, VN).toInstant();

        AttemptFact oldFirst = singleItemAttempt(qOld, ItemOutcome.WRONG, fortyDaysAgo, fortyDaysAgo, List.of());
        AttemptFact recentRepeat = singleItemAttempt(qOld, ItemOutcome.CORRECT, tenDaysAgo, tenDaysAgo, List.of());
        AttemptFact justBefore = singleItemAttempt(UUID.randomUUID(), ItemOutcome.CORRECT, boundaryOut, boundaryOut, List.of());
        AttemptFact firstDay = singleItemAttempt(UUID.randomUUID(), ItemOutcome.CORRECT, boundaryIn, boundaryIn, List.of());

        List<AttemptFact> all = List.of(oldFirst, recentRepeat, justBefore, firstDay);

        LabelSample sample = LabelSample.build(all, from30, KnowledgeAncestry.empty());
        assertThat(sample.forSubject(TOAN)).hasSize(1);
        assertThat(sample.forSubject(TOAN).getFirst().answer().attemptId()).isEqualTo(firstDay.attemptId());

        AttemptMetrics.Snapshot metrics = AttemptMetrics.compute(all, TOAN, from30, KnowledgeAncestry.empty());
        assertThat(metrics.overall().attemptCount()).isEqualTo(2); // recentRepeat + firstDay
    }

    @Test
    void ac47a_answerTimestampSplitsAcrossMidnightAndEarlierAnswerInLaterSubmissionWins() {
        Instant dayD2358 = ZonedDateTime.of(2026, 12, 1, 23, 58, 0, 0, VN).toInstant();
        Instant dayDPlus10005 = ZonedDateTime.of(2026, 12, 2, 0, 5, 0, 0, VN).toInstant();
        Instant cutoffDayDPlus1 = ZonedDateTime.of(2026, 12, 2, 0, 0, 0, 0, VN).toInstant();

        AttemptFact midnightSpan = singleItemAttempt(UUID.randomUUID(), ItemOutcome.CORRECT, dayD2358, dayDPlus10005, List.of());
        assertThat(LabelSample.build(List.of(midnightSpan), cutoffDayDPlus1, KnowledgeAncestry.empty()).allItems())
                .isEmpty();
        assertThat(AttemptMetrics.compute(List.of(midnightSpan), TOAN, cutoffDayDPlus1, KnowledgeAncestry.empty())
                .overall().attemptCount())
                .isEqualTo(1);

        UUID qX = UUID.randomUUID();
        Instant t1000 = ZonedDateTime.of(2026, 12, 5, 10, 0, 0, 0, VN).toInstant();
        Instant t1030 = ZonedDateTime.of(2026, 12, 5, 10, 30, 0, 0, VN).toInstant();
        Instant t1040 = ZonedDateTime.of(2026, 12, 5, 10, 40, 0, 0, VN).toInstant();
        Instant t1100 = ZonedDateTime.of(2026, 12, 5, 11, 0, 0, 0, VN).toInstant();

        AttemptFact attemptA = singleItemAttempt(qX, ItemOutcome.WRONG, t1000, t1100, List.of());
        AttemptFact attemptB = singleItemAttempt(qX, ItemOutcome.CORRECT, t1030, t1040, List.of());

        LabelSample sample = LabelSample.build(List.of(attemptB, attemptA), null, KnowledgeAncestry.empty());
        assertThat(sample.forSubject(TOAN)).hasSize(1);
        assertThat(sample.forSubject(TOAN).getFirst().answer().attemptId()).isEqualTo(attemptA.attemptId());
        assertThat(sample.forSubject(TOAN).getFirst().answer().outcome()).isEqualTo(ItemOutcome.WRONG);
    }

    @Test
    void ac47b_currentTreeControlsTopicMappingWhenLeafMovesOrIsDeleted() {
        UUID ch = UUID.randomUUID();
        UUID b1 = UUID.randomUUID();
        UUID b2 = UUID.randomUUID();
        UUID leaf = UUID.randomUUID();
        KnowledgeNode chNode = new KnowledgeNode(ch, "CH", "Chương", "Ch", (short) 1);
        KnowledgeNode b1Node = new KnowledgeNode(b1, "B1", "Bài 1", "B1", (short) 2);
        KnowledgeNode b2Node = new KnowledgeNode(b2, "B2", "Bài 2", "B2", (short) 2);
        KnowledgeNode leafNode = new KnowledgeNode(leaf, "L", "Lá", "Leaf", (short) 3);

        Instant t = Instant.parse("2026-12-05T08:00:00Z");
        AttemptFact attempt = singleItemAttempt(UUID.randomUUID(), ItemOutcome.CORRECT, t, t, List.of(leaf));

        LabelSample underB1 = LabelSample.build(List.of(attempt), null, new KnowledgeAncestry(Map.of(leaf, List.of(chNode, b1Node, leafNode))));
        assertThat(underB1.topicsForSubject(TOAN)).containsOnlyKeys(b1);

        LabelSample underB2 = LabelSample.build(List.of(attempt), null, new KnowledgeAncestry(Map.of(leaf, List.of(chNode, b2Node, leafNode))));
        assertThat(underB2.topicsForSubject(TOAN)).containsOnlyKeys(b2);

        LabelSample deleted = LabelSample.build(List.of(attempt), null, KnowledgeAncestry.empty());
        assertThat(deleted.topicsForSubject(TOAN)).isEmpty();
        assertThat(deleted.forSubject(TOAN)).hasSize(1);
    }

    private static AttemptFact singleItemAttempt(
            UUID questionId, ItemOutcome outcome, Instant answeredAt, Instant finishedAt, List<UUID> mapids) {
        UUID attemptId = UUID.randomUUID();
        AnswerFact fact = new AnswerFact(
                UUID.randomUUID(), attemptId, questionId, 1, QuestionType.SINGLE_CHOICE, TOAN, outcome, answeredAt, finishedAt, mapids);
        return new AttemptFact(
                attemptId, UUID.randomUUID(), 1, "Exam", "HSA", "SUBJECT", TOAN, UUID.randomUUID(),
                AttemptState.SCORED, finishedAt, null, null, null, Set.of(TOAN), List.of(fact));
    }
}
