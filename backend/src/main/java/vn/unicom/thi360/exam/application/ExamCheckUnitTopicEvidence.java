package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.solver.CountingUnit;
import vn.unicom.thi360.exam.domain.solver.GroupQuota;
import vn.unicom.thi360.exam.domain.solver.PathResult;
import vn.unicom.thi360.exam.domain.solver.SectionOnPath;
import vn.unicom.thi360.exam.domain.solver.TopicQuota;

/** An upper bound from complete source pools can prove an individual topic quota impossible. */
final class ExamCheckUnitTopicEvidence {
    private ExamCheckUnitTopicEvidence() { }

    /** {@code cutShort}: some pool read stopped at the deadline or the candidate limit, so issues may be missing. */
    record Found(List<ObjectNode> issues, boolean cutShort) { }

    static Found issues(PathResult result, ExamStructureDocument document,
            SolverInputBuilder.SolverCandidates candidates, ExamCheckRules rules,
            Clock clock, Instant deadline, int maxCandidates) {
        Map<String, SectionOnPath> sections = new LinkedHashMap<>();
        result.path().sections().forEach(section -> sections.putIfAbsent(section.sectionId(), section));
        result.path().picks().forEach(tuple -> tuple.forEach(pick -> pick.resolvedSections()
                .forEach(section -> sections.putIfAbsent(section.sectionId(), section))));
        List<ExamCheckRules.TopicQuotaEvidence> evidence = new ArrayList<>();
        boolean cutShort = false;
        for (var section : sections.values()) {
            String partId = partId(document, section.sectionId());
            if (partId == null) continue;
            for (var quota : section.subjectQuota().topicQuotas()) {
                cutShort |= !add(evidence, section, partId, null, quota, section.groups(), candidates, clock, deadline, maxCandidates);
            }
            Map<String, List<GroupQuota>> groups = new LinkedHashMap<>();
            for (var group : section.groups()) {
                String id = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
                groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(group);
            }
            for (var entry : groups.entrySet()) {
                var first = entry.getValue().getFirst();
                var quotas = first.slotParent() == null ? first.topicQuotas() : first.slotParent().topicQuotas();
                for (var quota : quotas) {
                    cutShort |= !add(evidence, section, partId, entry.getKey(), quota, entry.getValue(), candidates, clock, deadline, maxCandidates);
                }
            }
        }
        return new Found(rules.topicQuotaIssues(evidence), cutShort);
    }

    /** Returns false when the deadline or the candidate limit cut the source read short: the bound is then unknown. */
    private static boolean add(List<ExamCheckRules.TopicQuotaEvidence> evidence, SectionOnPath section,
            String partId, String blockId, TopicQuota quota, List<GroupQuota> groups,
            SolverInputBuilder.SolverCandidates candidates, Clock clock, Instant deadline, int maxCandidates) {
        long upperBound = 0;
        for (var group : groups) {
            String groupId = group.slotParent() == null ? group.groupId() : group.slotParent().parentGroupId();
            if (!quota.groupIds().isEmpty() && !quota.groupIds().contains(groupId)) continue;
            if (!clock.instant().isBefore(deadline)) return false;
            var pool = candidates.candidatesFor(group);
            if (pool.size() > maxCandidates || !clock.instant().isBefore(deadline)) return false;
            boolean perSet = quota.mapid() && group.countsMapidPerSet();
            for (var candidate : pool) {
                for (var unit : candidate.units()) {
                    if (matches(quota, unit)) {
                        upperBound++;
                        if (perSet) break;
                    }
                }
            }
        }
        if (upperBound < quota.count()) {
            var location = new ExamCheckRules.EvidenceLocation(partId, section.sectionId(), section.subjectCode(),
                    blockId, null, null, null, List.of());
            evidence.add(new ExamCheckRules.TopicQuotaEvidence(location, quota.id(), quota.count(), upperBound));
        }
        return true;
    }

    private static boolean matches(TopicQuota quota, CountingUnit unit) {
        return (quota.gradeCodes().isEmpty() || listed(quota.gradeCodes(), unit.gradeCode()))
                && (quota.difficultyCodes().isEmpty() || listed(quota.difficultyCodes(), unit.difficultyCode()))
                && unit.mapidIds().stream().anyMatch(quota.nodeIds()::contains);
    }

    /** A unit without a grade or difficulty is in no list; the quota lists are immutable and reject {@code contains(null)}. */
    private static boolean listed(List<String> codes, String code) {
        return code != null && codes.contains(code);
    }

    private static String partId(ExamStructureDocument document, String sectionId) {
        for (ExamPart part : document.parts()) {
            if (part.sections().stream().anyMatch(section -> sectionId.equals(section.id()))
                    || part.subjectPool().stream().anyMatch(section -> sectionId.equals(section.id()))
                    || part.options().stream().flatMap(option -> option.sections().stream())
                            .anyMatch(section -> sectionId.equals(section.id()))) return part.id();
        }
        return null;
    }
}
