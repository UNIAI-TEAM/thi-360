package vn.unicom.thi360.attempt.analysis.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.ProgressPoint.LabelMilestone;
import vn.unicom.thi360.attempt.analysis.domain.RequiredGroupDef.ExamVersionKey;
import vn.unicom.thi360.attempt.domain.ItemOutcome;

public final class ProgressCalculator {

    public record SubjectInfo(UUID id, String code, String nameVi, String nameEn) {}

    private ProgressCalculator() {}

    /**
     * Computes chronological progress points in range and exact incremental label-change milestones
     * in O(items + attempts * strands), where each attempt's labels reflect ONLY valid attempts
     * finished up to that attempt.
     */
    public static List<ProgressPoint> compute(
            List<AttemptFact> allValidAttemptsForKind,
            UUID scopeSubjectItemId,
            Instant rangeFrom,
            KnowledgeAncestry ancestry,
            List<RequiredGroupDef> requiredGroups,
            Map<UUID, SubjectInfo> subjectDirectory) {
        if (allValidAttemptsForKind == null || allValidAttemptsForKind.isEmpty()) {
            return List.of();
        }
        KnowledgeAncestry effectiveAncestry = ancestry == null ? KnowledgeAncestry.empty() : ancestry;
        List<AttemptFact> ordered = new ArrayList<>(allValidAttemptsForKind);
        ordered.sort(AttemptFact.CHRONOLOGICAL_ORDER);

        Map<ExamVersionKey, List<RequiredGroupDef>> groupsByVersion = new HashMap<>();
        if (requiredGroups != null) {
            for (RequiredGroupDef g : requiredGroups) {
                if (g != null && !g.nodeIds().isEmpty()) {
                    groupsByVersion.computeIfAbsent(g.examVersionKey(), ignored -> new ArrayList<>()).add(g);
                }
            }
        }

        Map<UUID, AnswerFact> firstAnswerByQuestion = new HashMap<>();
        Map<UUID, LabelSample.SampleItem> inRangeByQuestion = new HashMap<>();
        Map<UUID, Integer> subjectAttemptCountInRange = new HashMap<>();
        Map<UUID, SubjectTracker> subjectTrackers = new HashMap<>();
        Map<UUID, Map<UUID, SampleCounter>> topicCountersBySubject = new HashMap<>();
        Map<UUID, KnowledgeNode> topicDirectory = new HashMap<>();

        Map<UUID, Label.Code> lastSubjectLabel = new HashMap<>();
        Map<UUID, Label.Code> lastTopicLabel = new HashMap<>();

        List<ProgressPoint> points = new ArrayList<>();

        for (AttemptFact attempt : ordered) {
            boolean attemptInRange = rangeFrom == null || !attempt.finishedAt().isBefore(rangeFrom);
            ExamVersionKey versionKey = new ExamVersionKey(attempt.examId(), attempt.examVersionNo());
            Set<UUID> touchedSubjects = new LinkedHashSet<>();
            Set<UUID> touchedTopics = new LinkedHashSet<>();

            if (attemptInRange) {
                for (UUID subjId : attempt.inScopeSubjectItemIds()) {
                    subjectAttemptCountInRange.merge(subjId, 1, Integer::sum);
                    SubjectTracker tracker = subjectTrackers.computeIfAbsent(
                            subjId, id -> new SubjectTracker(subjectCodeOf(subjectDirectory, id)));
                    tracker.registerVersion(versionKey, groupsByVersion.getOrDefault(versionKey, List.of()));
                    touchedSubjects.add(subjId);
                }
            }

            for (AnswerFact item : attempt.items()) {
                if (!item.isAnswered()) {
                    continue;
                }
                AnswerFact existing = firstAnswerByQuestion.get(item.questionId());
                if (existing != null && AnswerFact.FIRST_ANSWER_ORDER.compare(item, existing) >= 0) {
                    continue;
                }
                firstAnswerByQuestion.put(item.questionId(), item);

                LabelSample.SampleItem oldInRange = inRangeByQuestion.remove(item.questionId());
                if (oldInRange != null) {
                    removeSample(oldInRange, subjectTrackers, topicCountersBySubject, touchedSubjects, touchedTopics);
                }

                boolean answerInRange = rangeFrom == null || !item.effectiveAnsweredAt().isBefore(rangeFrom);
                if (answerInRange) {
                    LabelSample.SampleItem sample = LabelSample.enrich(item, effectiveAncestry, null);
                    inRangeByQuestion.put(item.questionId(), sample);
                    UUID subjId = item.subjectItemId();
                    if (subjId != null) {
                        SubjectTracker tracker = subjectTrackers.computeIfAbsent(
                                subjId, id -> new SubjectTracker(subjectCodeOf(subjectDirectory, id)));
                        tracker.registerVersion(versionKey, groupsByVersion.getOrDefault(versionKey, List.of()));
                        tracker.add(sample);
                        touchedSubjects.add(subjId);

                        Map<UUID, SampleCounter> topicCounters =
                                topicCountersBySubject.computeIfAbsent(subjId, ignored -> new HashMap<>());
                        for (KnowledgeNode topic : sample.topics()) {
                            topicDirectory.putIfAbsent(topic.id(), topic);
                            topicCounters.computeIfAbsent(topic.id(), ignored -> new SampleCounter()).add(sample.answer());
                            touchedTopics.add(topic.id());
                        }
                    }
                }
            }

            if (!attemptInRange) {
                continue;
            }

            List<LabelMilestone> subjectMilestones = new ArrayList<>();
            List<LabelMilestone> topicMilestones = new ArrayList<>();

            List<UUID> subjectsToEvaluate = touchedSubjects.stream()
                    .filter(s -> scopeSubjectItemId == null || scopeSubjectItemId.equals(s))
                    .sorted()
                    .toList();

            for (UUID subjId : subjectsToEvaluate) {
                int subjAttempts = subjectAttemptCountInRange.getOrDefault(subjId, 0);
                SubjectTracker tracker = subjectTrackers.get(subjId);
                Label newLabel = tracker == null ? new Label.NoData() : tracker.evaluate(subjAttempts);
                Label.Code prev = lastSubjectLabel.get(subjId);
                SubjectInfo info = subjectDirectory.get(subjId);
                if (prev != null && prev != Label.Code.NO_DATA && prev != newLabel.code()) {
                    subjectMilestones.add(new LabelMilestone(
                            FocusList.TargetKind.SUBJECT,
                            subjId,
                            info != null ? info.code() : null,
                            info != null ? info.nameVi() : null,
                            info != null ? info.nameEn() : null,
                            prev,
                            newLabel.code()));
                }
                if (newLabel.code() != Label.Code.NO_DATA) {
                    lastSubjectLabel.put(subjId, newLabel.code());
                }
            }

            if (scopeSubjectItemId != null) {
                Map<UUID, SampleCounter> topicCounters =
                        topicCountersBySubject.getOrDefault(scopeSubjectItemId, Map.of());
                List<UUID> topicsToEval = touchedTopics.stream()
                        .filter(topicCounters::containsKey)
                        .sorted()
                        .toList();
                for (UUID topicId : topicsToEval) {
                    SampleCounter counter = topicCounters.get(topicId);
                    Label newLabel = LabelRules.evaluateTopic(
                            counter.distinctAttempts(),
                            counter.questions,
                            counter.distinctAttempts(),
                            counter.correct,
                            counter.partial);
                    Label.Code prev = lastTopicLabel.get(topicId);
                    KnowledgeNode tNode = topicDirectory.get(topicId);
                    if (prev != null && prev != Label.Code.NO_DATA && prev != newLabel.code()) {
                        topicMilestones.add(new LabelMilestone(
                                FocusList.TargetKind.TOPIC,
                                topicId,
                                tNode != null ? tNode.code() : null,
                                tNode != null ? tNode.nameVi() : null,
                                tNode != null ? tNode.nameEn() : null,
                                prev,
                                newLabel.code()));
                    }
                    if (newLabel.code() != Label.Code.NO_DATA) {
                        lastTopicLabel.put(topicId, newLabel.code());
                    }
                }
            }

            if (!attempt.includesSubject(scopeSubjectItemId)) {
                continue;
            }

            AttemptMetrics.Totals totals = AttemptMetrics.forAttemptInScope(attempt, scopeSubjectItemId);
            BigDecimal fullScore = scopeSubjectItemId == null && attempt.isFullScope() ? attempt.displayScore() : null;
            BigDecimal fullScaleMax = scopeSubjectItemId == null && attempt.isFullScope() && fullScore != null
                    ? (attempt.scaleMax() != null ? attempt.scaleMax() : attempt.maxScore())
                    : null;

            points.add(new ProgressPoint(
                    attempt.attemptId(),
                    attempt.examId(),
                    attempt.examName(),
                    attempt.scope(),
                    attempt.finishedAt(),
                    totals.countableCount(),
                    totals.answeredCount(),
                    totals.correctCount(),
                    totals.partialCount(),
                    totals.wrongCount(),
                    totals.blankCount(),
                    totals.completionRate(),
                    totals.accuracyRate(),
                    totals.answeredCount() == 0,
                    fullScore,
                    fullScaleMax,
                    subjectMilestones,
                    topicMilestones));
        }

        return List.copyOf(points);
    }

    private static String subjectCodeOf(Map<UUID, SubjectInfo> dir, UUID subjId) {
        SubjectInfo info = dir.get(subjId);
        return info == null || info.code() == null ? "" : info.code().trim().toUpperCase(Locale.ROOT);
    }

    private static void removeSample(
            LabelSample.SampleItem old,
            Map<UUID, SubjectTracker> subjectTrackers,
            Map<UUID, Map<UUID, SampleCounter>> topicCountersBySubject,
            Set<UUID> touchedSubjects,
            Set<UUID> touchedTopics) {
        UUID subjId = old.answer().subjectItemId();
        if (subjId == null) {
            return;
        }
        SubjectTracker tracker = subjectTrackers.get(subjId);
        if (tracker != null) {
            tracker.remove(old);
            touchedSubjects.add(subjId);
        }
        Map<UUID, SampleCounter> topicCounters = topicCountersBySubject.get(subjId);
        if (topicCounters != null) {
            for (KnowledgeNode topic : old.topics()) {
                SampleCounter counter = topicCounters.get(topic.id());
                if (counter != null) {
                    counter.remove(old.answer());
                    touchedTopics.add(topic.id());
                }
            }
        }
    }

    private static final class SampleCounter {
        int questions;
        int correct;
        int partial;
        final Map<UUID, Integer> attemptRefCounts = new HashMap<>();

        void add(AnswerFact answer) {
            questions++;
            if (answer.outcome() == ItemOutcome.CORRECT) {
                correct++;
            } else if (answer.outcome() == ItemOutcome.PARTIAL) {
                partial++;
            }
            attemptRefCounts.merge(answer.attemptId(), 1, Integer::sum);
        }

        void remove(AnswerFact answer) {
            questions--;
            if (answer.outcome() == ItemOutcome.CORRECT) {
                correct--;
            } else if (answer.outcome() == ItemOutcome.PARTIAL) {
                partial--;
            }
            attemptRefCounts.computeIfPresent(answer.attemptId(), (k, v) -> v <= 1 ? null : v - 1);
        }

        int distinctAttempts() {
            return attemptRefCounts.size();
        }
    }

    private static final class SubjectTracker {
        private final String normSubjectCode;
        private final SampleCounter counter = new SampleCounter();
        private final Set<ExamVersionKey> seenVersions = new LinkedHashSet<>();
        private final Map<String, RequiredStrandState> requiredStrands = new TreeMap<>();
        private final Map<UUID, ChapterStrandState> chapterStrands = new TreeMap<>();
        private final List<LabelSample.SampleItem> sampleItems = new ArrayList<>();

        SubjectTracker(String normSubjectCode) {
            this.normSubjectCode = normSubjectCode;
        }

        void registerVersion(ExamVersionKey versionKey, List<RequiredGroupDef> versionGroups) {
            if (!seenVersions.add(versionKey) || versionGroups.isEmpty()) {
                return;
            }
            for (RequiredGroupDef g : versionGroups) {
                if (!normSubjectCode.equals(g.subjectCode().trim().toUpperCase(Locale.ROOT))) {
                    continue;
                }
                String key = StrandResolver.canonicalKey(g.nodeIds());
                if (!requiredStrands.containsKey(key)) {
                    int initialCount = 0;
                    for (LabelSample.SampleItem existing : sampleItems) {
                        if (matches(existing, g.nodeIds())) {
                            initialCount++;
                        }
                    }
                    String name = (g.name() == null || g.name().isBlank()) ? key : g.name().trim();
                    requiredStrands.put(key, new RequiredStrandState(key, name, g.nodeIds(), initialCount));
                }
            }
        }

        void add(LabelSample.SampleItem sample) {
            sampleItems.add(sample);
            counter.add(sample.answer());
            for (RequiredStrandState strand : requiredStrands.values()) {
                if (matches(sample, strand.nodeIds)) {
                    strand.count++;
                }
            }
            for (KnowledgeNode ch : sample.chapters()) {
                ChapterStrandState state = chapterStrands.computeIfAbsent(
                        ch.id(),
                        id -> new ChapterStrandState(
                                id,
                                ch.nameVi() != null && !ch.nameVi().isBlank() ? ch.nameVi() : ch.code()));
                state.count++;
            }
        }

        void remove(LabelSample.SampleItem sample) {
            sampleItems.remove(sample);
            counter.remove(sample.answer());
            for (RequiredStrandState strand : requiredStrands.values()) {
                if (matches(sample, strand.nodeIds)) {
                    strand.count--;
                }
            }
            for (KnowledgeNode ch : sample.chapters()) {
                ChapterStrandState state = chapterStrands.get(ch.id());
                if (state != null) {
                    state.count--;
                    if (state.count <= 0) {
                        chapterStrands.remove(ch.id());
                    }
                }
            }
        }

        Label evaluate(int attemptCountInScope) {
            List<Strand> strands;
            boolean coverageUnknown;
            if (!requiredStrands.isEmpty()) {
                strands = new ArrayList<>(requiredStrands.size());
                for (RequiredStrandState s : requiredStrands.values()) {
                    strands.add(new Strand(
                            s.key, s.name, Strand.Source.REQUIRED_GROUP, s.nodeIds, s.count, LabelRules.STRAND_MIN_QUESTIONS));
                }
                coverageUnknown = false;
            } else if (!chapterStrands.isEmpty()) {
                strands = new ArrayList<>(chapterStrands.size());
                for (ChapterStrandState c : chapterStrands.values()) {
                    if (!LabelRules.meetsChapterStrandMinShare(c.count, counter.questions)) {
                        continue;
                    }
                    strands.add(new Strand(
                            c.id.toString(), c.name, Strand.Source.CHAPTER, Set.of(c.id), c.count, LabelRules.STRAND_MIN_QUESTIONS));
                }
                coverageUnknown = false;
            } else {
                strands = List.of();
                coverageUnknown = true;
            }
            return LabelRules.evaluateSubject(
                    attemptCountInScope,
                    counter.questions,
                    counter.distinctAttempts(),
                    counter.correct,
                    counter.partial,
                    strands,
                    coverageUnknown);
        }

        private static boolean matches(LabelSample.SampleItem sample, Set<UUID> nodeIds) {
            for (UUID target : nodeIds) {
                if (sample.ancestorIds().contains(target)) {
                    return true;
                }
            }
            return false;
        }

        private static final class RequiredStrandState {
            final String key;
            final String name;
            final Set<UUID> nodeIds;
            int count;

            RequiredStrandState(String key, String name, Set<UUID> nodeIds, int count) {
                this.key = key;
                this.name = name;
                this.nodeIds = nodeIds;
                this.count = count;
            }
        }

        private static final class ChapterStrandState {
            final UUID id;
            final String name;
            int count;

            ChapterStrandState(UUID id, String name) {
                this.id = id;
                this.name = name;
            }
        }
    }
}
