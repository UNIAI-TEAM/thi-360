package vn.unicom.thi360.attempt.analysis.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;

public final class LabelSample {

    public record SampleItem(
            AnswerFact answer,
            List<KnowledgeNode> topics,
            List<KnowledgeNode> chapters,
            List<KnowledgeNode> leaves,
            Set<UUID> ancestorIds) {

        public SampleItem {
            topics = List.copyOf(topics);
            chapters = List.copyOf(chapters);
            leaves = List.copyOf(leaves);
            ancestorIds = Set.copyOf(ancestorIds);
        }
    }

    private final List<SampleItem> allItems;
    private final Map<UUID, List<SampleItem>> bySubject;
    private final Map<UUID, Map<UUID, List<SampleItem>>> bySubjectAndTopic;
    private final Map<UUID, KnowledgeNode> topicNodes;
    private final Map<UUID, KnowledgeNode> topicChapterByTopicId;

    private LabelSample(
            List<SampleItem> allItems,
            Map<UUID, List<SampleItem>> bySubject,
            Map<UUID, Map<UUID, List<SampleItem>>> bySubjectAndTopic,
            Map<UUID, KnowledgeNode> topicNodes,
            Map<UUID, KnowledgeNode> topicChapterByTopicId) {
        this.allItems = List.copyOf(allItems);
        this.bySubject = bySubject;
        this.bySubjectAndTopic = bySubjectAndTopic;
        this.topicNodes = topicNodes;
        this.topicChapterByTopicId = topicChapterByTopicId;
    }

    /**
     * D-4: deduplicates across the full attempt history of the exam kind by earliest valid answer
     * {@code (answeredAt, attemptFinishedAt, itemId)}, then filters to {@code rangeFrom} (inclusive)
     * and maps each retained answer onto the current knowledge tree.
     */
    public static LabelSample build(
            List<AttemptFact> allValidAttemptsForKind,
            Instant rangeFrom,
            KnowledgeAncestry ancestry) {
        KnowledgeAncestry effectiveAncestry = ancestry == null ? KnowledgeAncestry.empty() : ancestry;
        List<AnswerFact> answered = new ArrayList<>();
        for (AttemptFact attempt : allValidAttemptsForKind) {
            for (AnswerFact item : attempt.items()) {
                if (item.isAnswered()) {
                    answered.add(item);
                }
            }
        }
        answered.sort(AnswerFact.FIRST_ANSWER_ORDER);

        Map<UUID, AnswerFact> firstByQuestion = new LinkedHashMap<>();
        for (AnswerFact fact : answered) {
            firstByQuestion.putIfAbsent(fact.questionId(), fact);
        }

        List<SampleItem> retained = new ArrayList<>();
        Map<UUID, List<SampleItem>> bySubject = new LinkedHashMap<>();
        Map<UUID, Map<UUID, List<SampleItem>>> bySubjectAndTopic = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> topicNodes = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> topicChapter = new HashMap<>();

        for (AnswerFact fact : firstByQuestion.values()) {
            if (rangeFrom != null && fact.effectiveAnsweredAt().isBefore(rangeFrom)) {
                continue;
            }
            SampleItem sample = enrich(fact, effectiveAncestry, topicChapter);
            retained.add(sample);
            if (fact.subjectItemId() != null) {
                bySubject.computeIfAbsent(fact.subjectItemId(), ignored -> new ArrayList<>()).add(sample);
                Map<UUID, List<SampleItem>> subjectTopics =
                        bySubjectAndTopic.computeIfAbsent(fact.subjectItemId(), ignored -> new LinkedHashMap<>());
                for (KnowledgeNode topic : sample.topics()) {
                    topicNodes.putIfAbsent(topic.id(), topic);
                    subjectTopics.computeIfAbsent(topic.id(), ignored -> new ArrayList<>()).add(sample);
                }
            }
        }

        return new LabelSample(retained, bySubject, bySubjectAndTopic, topicNodes, topicChapter);
    }

    public static SampleItem enrich(
            AnswerFact fact,
            KnowledgeAncestry ancestry,
            Map<UUID, KnowledgeNode> topicChapterSink) {
        Map<UUID, KnowledgeNode> topics = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> chapters = new LinkedHashMap<>();
        Map<UUID, KnowledgeNode> leaves = new LinkedHashMap<>();
        Set<UUID> ancestorIds = new LinkedHashSet<>();

        for (UUID mapid : fact.issuedMapidIds()) {
            List<KnowledgeNode> chain = ancestry.chainOf(mapid);
            if (chain.isEmpty()) {
                continue;
            }
            KnowledgeNode chapter = null;
            KnowledgeNode topic = null;
            for (KnowledgeNode node : chain) {
                ancestorIds.add(node.id());
                if (node.depth() == KnowledgeAncestry.CHAPTER_DEPTH) {
                    chapter = node;
                    chapters.putIfAbsent(node.id(), node);
                } else if (node.depth() == KnowledgeAncestry.TOPIC_DEPTH) {
                    topic = node;
                    topics.putIfAbsent(node.id(), node);
                }
            }
            if (topic != null && chapter != null && topicChapterSink != null) {
                topicChapterSink.putIfAbsent(topic.id(), chapter);
            }
            KnowledgeNode leaf = chain.getLast();
            leaves.putIfAbsent(leaf.id(), leaf);
        }

        return new SampleItem(
                fact,
                List.copyOf(topics.values()),
                List.copyOf(chapters.values()),
                List.copyOf(leaves.values()),
                ancestorIds);
    }

    public List<SampleItem> allItems() {
        return allItems;
    }

    public List<SampleItem> forSubject(UUID subjectItemId) {
        return bySubject.getOrDefault(subjectItemId, List.of());
    }

    public Map<UUID, List<SampleItem>> topicsForSubject(UUID subjectItemId) {
        return bySubjectAndTopic.getOrDefault(subjectItemId, Map.of());
    }

    public KnowledgeNode topicNode(UUID topicId) {
        return topicNodes.get(topicId);
    }

    public KnowledgeNode chapterOfTopic(UUID topicId) {
        return topicChapterByTopicId.get(topicId);
    }
}
