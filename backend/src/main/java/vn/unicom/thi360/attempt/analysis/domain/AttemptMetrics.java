package vn.unicom.thi360.attempt.analysis.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;

public final class AttemptMetrics {

    public record Totals(
            int attemptCount,
            int countableCount,
            int answeredCount,
            int correctCount,
            int partialCount,
            int wrongCount,
            int blankCount,
            Double completionRate,
            Double accuracyRate) {

        public static final Totals EMPTY = new Totals(0, 0, 0, 0, 0, 0, 0, null, null);

        public static Totals of(
                int attemptCount,
                int countableCount,
                int correctCount,
                int partialCount,
                int wrongCount,
                int blankCount) {
            int answered = correctCount + partialCount + wrongCount;
            Double completion = countableCount == 0 ? null : (double) answered / countableCount;
            Double accuracy = answered == 0 ? null : (double) correctCount / answered;
            return new Totals(
                    attemptCount, countableCount, answered, correctCount, partialCount, wrongCount, blankCount,
                    completion, accuracy);
        }
    }

    public record FullExamScore(
            UUID attemptId,
            UUID examId,
            String examName,
            Instant finishedAt,
            BigDecimal displayScore,
            BigDecimal scaleMax) {}

    public record Snapshot(
            Totals overall,
            Map<UUID, Totals> bySubject,
            Map<UUID, Totals> byTopicInSubject,
            Map<UUID, KnowledgeNode> discoveredTopicNodes,
            Map<UUID, KnowledgeNode> discoveredTopicChapters,
            List<FullExamScore> fullExamScores,
            List<AttemptFact> attemptsInScope) {}

    private AttemptMetrics() {}

    public static Snapshot compute(
            List<AttemptFact> allValidAttemptsForKind,
            UUID subjectItemId,
            Instant rangeFrom,
            KnowledgeAncestry ancestry) {
        KnowledgeAncestry effectiveAncestry = ancestry == null ? KnowledgeAncestry.empty() : ancestry;
        List<AttemptFact> inRange = new ArrayList<>();
        for (AttemptFact attempt : allValidAttemptsForKind) {
            if (rangeFrom != null && attempt.finishedAt().isBefore(rangeFrom)) {
                continue;
            }
            if (!attempt.includesSubject(subjectItemId)) {
                continue;
            }
            inRange.add(attempt);
        }
        inRange.sort(AttemptFact.CHRONOLOGICAL_ORDER);

        int overallCountable = 0;
        int overallCorrect = 0;
        int overallPartial = 0;
        int overallWrong = 0;
        int overallBlank = 0;

        Map<UUID, MutableCounts> subjectCounts = new LinkedHashMap<>();
        Map<UUID, MutableCounts> topicCounts = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> discoveredTopics = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> discoveredChapters = new LinkedHashMap<>();
        List<FullExamScore> fullScores = new ArrayList<>();

        for (AttemptFact attempt : inRange) {
            if (subjectItemId == null && attempt.isFullScope() && attempt.displayScore() != null) {
                fullScores.add(new FullExamScore(
                        attempt.attemptId(),
                        attempt.examId(),
                        attempt.examName(),
                        attempt.finishedAt(),
                        attempt.displayScore(),
                        attempt.scaleMax() != null ? attempt.scaleMax() : attempt.maxScore()));
            }
            if (subjectItemId == null) {
                for (UUID subjId : attempt.inScopeSubjectItemIds()) {
                    subjectCounts.computeIfAbsent(subjId, ignored -> new MutableCounts()).attemptIds.add(attempt.attemptId());
                }
            }
            for (AnswerFact item : attempt.items()) {
                if (subjectItemId != null && !subjectItemId.equals(item.subjectItemId())) {
                    continue;
                }
                overallCountable++;
                switch (item.outcome()) {
                    case CORRECT -> overallCorrect++;
                    case PARTIAL -> overallPartial++;
                    case WRONG -> overallWrong++;
                    case BLANK -> overallBlank++;
                    case PENDING_REVIEW -> {}
                }
                if (subjectItemId == null && item.subjectItemId() != null) {
                    subjectCounts.computeIfAbsent(item.subjectItemId(), ignored -> new MutableCounts())
                            .add(attempt.attemptId(), item);
                }
                if (subjectItemId != null) {
                    Set<UUID> seenTopicsForItem = new LinkedHashSet<>();
                    for (UUID mapid : item.issuedMapidIds()) {
                        List<KnowledgeNode> chain = effectiveAncestry.chainOf(mapid);
                        KnowledgeNode chapter = null;
                        KnowledgeNode topic = null;
                        for (KnowledgeNode node : chain) {
                            if (node.depth() == KnowledgeAncestry.CHAPTER_DEPTH) {
                                chapter = node;
                            } else if (node.depth() == KnowledgeAncestry.TOPIC_DEPTH) {
                                topic = node;
                            }
                        }
                        if (topic != null && seenTopicsForItem.add(topic.id())) {
                            discoveredTopics.putIfAbsent(topic.id(), topic);
                            if (chapter != null) {
                                discoveredChapters.putIfAbsent(topic.id(), chapter);
                            }
                            topicCounts.computeIfAbsent(topic.id(), ignored -> new MutableCounts())
                                    .add(attempt.attemptId(), item);
                        }
                    }
                }
            }
        }

        Totals overall = Totals.of(
                inRange.size(), overallCountable, overallCorrect, overallPartial, overallWrong, overallBlank);
        Map<UUID, Totals> bySubject = new LinkedHashMap<>();
        subjectCounts.forEach((id, counts) -> bySubject.put(id, counts.toTotals()));
        Map<UUID, Totals> byTopic = new LinkedHashMap<>();
        topicCounts.forEach((id, counts) -> byTopic.put(id, counts.toTotals()));

        return new Snapshot(
                overall, bySubject, byTopic, discoveredTopics, discoveredChapters, List.copyOf(fullScores), List.copyOf(inRange));
    }

    public static Totals forAttemptInScope(AttemptFact attempt, UUID subjectItemId) {
        int countable = 0;
        int correct = 0;
        int partial = 0;
        int wrong = 0;
        int blank = 0;
        for (AnswerFact item : attempt.items()) {
            if (subjectItemId != null && !subjectItemId.equals(item.subjectItemId())) {
                continue;
            }
            countable++;
            switch (item.outcome()) {
                case CORRECT -> correct++;
                case PARTIAL -> partial++;
                case WRONG -> wrong++;
                case BLANK -> blank++;
                case PENDING_REVIEW -> {}
            }
        }
        return Totals.of(1, countable, correct, partial, wrong, blank);
    }

    private static final class MutableCounts {
        final Set<UUID> attemptIds = new LinkedHashSet<>();
        int countable;
        int correct;
        int partial;
        int wrong;
        int blank;

        void add(UUID attemptId, AnswerFact item) {
            attemptIds.add(attemptId);
            countable++;
            switch (item.outcome()) {
                case CORRECT -> correct++;
                case PARTIAL -> partial++;
                case WRONG -> wrong++;
                case BLANK -> blank++;
                case PENDING_REVIEW -> {}
            }
        }

        Totals toTotals() {
            return Totals.of(attemptIds.size(), countable, correct, partial, wrong, blank);
        }
    }
}
