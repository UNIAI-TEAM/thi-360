package vn.unicom.thi360.attempt.analysis.suggestion;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Combination;
import vn.unicom.thi360.exam.spi.PublishedExamPort.CombinationSubject;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Option;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Part;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PathChoice;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.RequiredGroup;
import vn.unicom.thi360.exam.spi.PublishedExamPort.Section;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;

public final class TopicEvidence {

    private TopicEvidence() {}

    /** Same option-intersection rule as AttemptPathResolver.intersectServingPaths. */
    public static List<ServingPath> intersectServingPaths(
            List<ServingPath> servingPaths, List<String> grantedOptionCodes) {
        if (servingPaths == null || servingPaths.isEmpty()) {
            return List.of();
        }
        if (grantedOptionCodes == null || grantedOptionCodes.isEmpty()) {
            return List.copyOf(servingPaths);
        }
        Set<String> granted = new LinkedHashSet<>();
        for (String code : grantedOptionCodes) {
            String norm = normalizeCode(code);
            if (norm != null) {
                granted.add(norm);
            }
        }
        if (granted.isEmpty()) {
            return List.of();
        }
        List<ServingPath> matched = new ArrayList<>();
        for (ServingPath path : servingPaths) {
            if (path.choices() == null || path.choices().isEmpty()) {
                matched.add(path);
                continue;
            }
            boolean allGranted = path.choices().stream()
                    .map(PathChoice::code)
                    .map(TopicEvidence::normalizeCode)
                    .allMatch(c -> c != null && granted.contains(c));
            if (allGranted) {
                matched.add(path);
            }
        }
        return List.copyOf(matched);
    }

    public static Map<String, Set<Integer>> servingVersionsBySubject(
            List<ServingPath> allowedPaths,
            Map<Integer, PublishedVersion> versionsByNo,
            Map<UUID, String> subjectCodeById) {
        if (allowedPaths == null || allowedPaths.isEmpty()) {
            return Map.of();
        }
        Map<String, Set<Integer>> bySubject = new LinkedHashMap<>();
        for (ServingPath path : allowedPaths) {
            PublishedVersion version = versionsByNo.get(path.versionNo());
            if (version == null) {
                continue;
            }
            Set<String> pathSubjects = subjectsOnPath(path, version, subjectCodeById);
            for (String code : pathSubjects) {
                bySubject.computeIfAbsent(code, ignored -> new LinkedHashSet<>()).add(path.versionNo());
            }
        }
        Map<String, Set<Integer>> immutable = new LinkedHashMap<>();
        bySubject.forEach((code, versions) -> immutable.put(code, Set.copyOf(versions)));
        return Map.copyOf(immutable);
    }

    public static boolean hasRequiredTopicEvidence(
            UUID topicItemId,
            String subjectCode,
            Collection<RequiredGroup> requiredGroups,
            KnowledgeAncestry ancestry) {
        if (topicItemId == null || requiredGroups == null || requiredGroups.isEmpty() || ancestry == null) {
            return false;
        }
        String normSubject = normalizeCode(subjectCode);
        if (normSubject == null) {
            return false;
        }
        for (RequiredGroup group : requiredGroups) {
            if (group == null || group.nodeIds() == null || group.nodeIds().isEmpty()) {
                continue;
            }
            if (!normSubject.equals(normalizeCode(group.subjectCode()))) {
                continue;
            }
            boolean allUnderTopic = true;
            for (UUID nodeId : group.nodeIds()) {
                if (nodeId == null || !ancestry.ancestorIdsOf(nodeId).contains(topicItemId)) {
                    allUnderTopic = false;
                    break;
                }
            }
            if (allUnderTopic) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> subjectsOnPath(
            ServingPath path, PublishedVersion version, Map<UUID, String> subjectCodeById) {
        Set<String> subjects = new LinkedHashSet<>();

        if ("SUBJECT".equalsIgnoreCase(version.scope()) && version.subjectItemId() != null && subjectCodeById != null) {
            addSubject(subjects, subjectCodeById.get(version.subjectItemId()));
        }

        Map<String, Set<String>> chosenOptionIdsByPart = new LinkedHashMap<>();
        Map<String, Set<String>> chosenCodesByPart = new LinkedHashMap<>();
        if (path.choices() != null) {
            for (PathChoice choice : path.choices()) {
                if (choice.partId() == null) {
                    continue;
                }
                if (choice.optionId() != null) {
                    chosenOptionIdsByPart
                            .computeIfAbsent(choice.partId(), ignored -> new LinkedHashSet<>())
                            .add(choice.optionId());
                }
                String normCode = normalizeCode(choice.code());
                if (normCode != null) {
                    chosenCodesByPart
                            .computeIfAbsent(choice.partId(), ignored -> new LinkedHashSet<>())
                            .add(normCode);
                }
            }
        }

        Set<String> combinationParts = new LinkedHashSet<>();
        if (path.combinations() != null) {
            for (Combination comb : path.combinations()) {
                if (comb.partId() != null) {
                    combinationParts.add(comb.partId());
                }
                addCombinationSubjects(subjects, comb);
            }
        }
        if (version.combinations() != null) {
            for (Combination comb : version.combinations()) {
                if (comb.partId() != null) {
                    combinationParts.add(comb.partId());
                }
                Set<String> chosenCodes = chosenCodesByPart.getOrDefault(comb.partId(), Set.of());
                String normCombCode = normalizeCode(comb.code());
                if (normCombCode != null && chosenCodes.contains(normCombCode)) {
                    addCombinationSubjects(subjects, comb);
                }
            }
        }

        if (version.parts() != null) {
            for (Part part : version.parts()) {
                addSectionSubjects(subjects, part.sections());

                boolean hasOptions = part.options() != null && !part.options().isEmpty();
                boolean hasCombinations = combinationParts.contains(part.id());
                if (hasOptions) {
                    Set<String> chosenIds = chosenOptionIdsByPart.getOrDefault(part.id(), Set.of());
                    Set<String> chosenCodes = chosenCodesByPart.getOrDefault(part.id(), Set.of());
                    for (Option option : part.options()) {
                        boolean selected = (option.id() != null && chosenIds.contains(option.id()))
                                || (normalizeCode(option.code()) != null
                                        && chosenCodes.contains(normalizeCode(option.code())));
                        if (selected) {
                            addSectionSubjects(subjects, option.sections());
                        }
                    }
                }
                if (!hasOptions && !hasCombinations) {
                    addSectionSubjects(subjects, part.subjectPool());
                }
            }
        }

        return subjects;
    }

    private static void addCombinationSubjects(Set<String> sink, Combination combination) {
        if (combination == null || combination.subjects() == null) {
            return;
        }
        for (CombinationSubject cs : combination.subjects()) {
            if (cs != null) {
                addSubject(sink, cs.code());
            }
        }
    }

    private static void addSectionSubjects(Set<String> sink, List<Section> sections) {
        if (sections == null) {
            return;
        }
        for (Section section : sections) {
            if (section != null) {
                addSubject(sink, section.subjectCode());
            }
        }
    }

    private static void addSubject(Set<String> sink, String rawCode) {
        String norm = normalizeCode(rawCode);
        if (norm != null) {
            sink.add(norm);
        }
    }

    public static String normalizeCode(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
