package vn.unicom.thi360.attempt.analysis.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.domain.RequiredGroupDef.ExamVersionKey;

public final class StrandResolver {

    public record Resolution(List<Strand> strands, boolean coverageUnknown) {
        public Resolution {
            strands = strands == null ? List.of() : List.copyOf(strands);
        }
    }

    private StrandResolver() {}

    /**
     * D-11: merges REQUIRED groups for {@code subjectCode} across all exam versions used in scope,
     * deduplicating by exact MAPID node-id set. Falls back to Chapters in sample only when no exam
     * version in scope defines REQUIRED groups for that subject.
     */
    public static Resolution resolve(
            String subjectCode,
            Set<ExamVersionKey> versionsInScope,
            List<RequiredGroupDef> requiredGroups,
            List<LabelSample.SampleItem> subjectSample) {
        String normSubject = subjectCode == null ? "" : subjectCode.trim().toUpperCase(Locale.ROOT);
        List<RequiredGroupDef> matching = new ArrayList<>();
        if (requiredGroups != null && versionsInScope != null && !versionsInScope.isEmpty()) {
            for (RequiredGroupDef group : requiredGroups) {
                if (group == null || group.nodeIds().isEmpty()) {
                    continue;
                }
                if (!versionsInScope.contains(group.examVersionKey())) {
                    continue;
                }
                if (normSubject.equals(group.subjectCode().trim().toUpperCase(Locale.ROOT))) {
                    matching.add(group);
                }
            }
        }

        if (!matching.isEmpty()) {
            // Deterministic sort so identical node-id sets always pick the same canonical name regardless of query order.
            matching.sort(Comparator
                    .comparing(RequiredGroupDef::examVersionKey)
                    .thenComparing(g -> g.name() == null ? "" : g.name()));

            Map<String, RequiredGroupDef> mergedByKey = new TreeMap<>();
            for (RequiredGroupDef group : matching) {
                String key = canonicalKey(group.nodeIds());
                mergedByKey.merge(key, group, (existing, candidate) -> {
                    boolean existingBlank = existing.name() == null || existing.name().isBlank();
                    boolean candidatePresent = candidate.name() != null && !candidate.name().isBlank();
                    return existingBlank && candidatePresent ? candidate : existing;
                });
            }

            List<Strand> strands = new ArrayList<>(mergedByKey.size());
            for (Map.Entry<String, RequiredGroupDef> entry : mergedByKey.entrySet()) {
                RequiredGroupDef def = entry.getValue();
                int count = countMatching(subjectSample, def.nodeIds());
                strands.add(new Strand(
                        entry.getKey(),
                        def.name() == null || def.name().isBlank() ? entry.getKey() : def.name().trim(),
                        Strand.Source.REQUIRED_GROUP,
                        def.nodeIds(),
                        count,
                        LabelRules.STRAND_MIN_QUESTIONS));
            }
            return new Resolution(strands, false);
        }

        Map<UUID, KnowledgeNode> chapters = new LinkedHashMap<>();
        if (subjectSample != null) {
            for (LabelSample.SampleItem item : subjectSample) {
                for (KnowledgeNode chapter : item.chapters()) {
                    chapters.putIfAbsent(chapter.id(), chapter);
                }
            }
        }
        if (chapters.isEmpty()) {
            return new Resolution(List.of(), true);
        }

        List<KnowledgeNode> orderedChapters = chapters.values().stream()
                .sorted(Comparator.comparing(KnowledgeNode::id))
                .toList();
        int sampleSize = subjectSample == null ? 0 : subjectSample.size();
        List<Strand> strands = new ArrayList<>(orderedChapters.size());
        for (KnowledgeNode chapter : orderedChapters) {
            Set<UUID> nodeSet = Set.of(chapter.id());
            int count = countMatching(subjectSample, nodeSet);
            if (!LabelRules.meetsChapterStrandMinShare(count, sampleSize)) {
                continue;
            }
            strands.add(new Strand(
                    chapter.id().toString(),
                    chapter.nameVi() != null && !chapter.nameVi().isBlank() ? chapter.nameVi() : chapter.code(),
                    Strand.Source.CHAPTER,
                    nodeSet,
                    count,
                    LabelRules.STRAND_MIN_QUESTIONS));
        }
        return new Resolution(strands, false);
    }

    public static String canonicalKey(Set<UUID> nodeIds) {
        return nodeIds.stream()
                .sorted()
                .map(UUID::toString)
                .collect(Collectors.joining(","));
    }

    private static int countMatching(List<LabelSample.SampleItem> sample, Set<UUID> nodeIds) {
        if (sample == null || sample.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (LabelSample.SampleItem item : sample) {
            for (UUID target : nodeIds) {
                if (item.ancestorIds().contains(target)) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }
}
