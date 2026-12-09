package vn.unicom.thi360.attempt.analysis.suggestion;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.attempt.analysis.domain.FocusList;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry;
import vn.unicom.thi360.attempt.analysis.domain.KnowledgeAncestry.KnowledgeNode;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Scope;
import vn.unicom.thi360.attempt.analysis.suggestion.PracticeSuggestion.Suggestions;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.spi.EntitlementPort.PreparableGrant;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.exam.spi.PublishedExamPort.RequiredGroup;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingExam;
import vn.unicom.thi360.exam.spi.PublishedExamPort.ServingPath;
import vn.unicom.thi360.exam.spi.PublishedExamPort.VersionKey;

@Service
public class PracticeSuggestionService {

    private final EntitlementPort entitlementPort;
    private final PublishedExamPort publishedExamPort;
    private final CatalogLookup catalogLookup;
    private final PracticeSuggestionRepository repository;

    public PracticeSuggestionService(
            EntitlementPort entitlementPort,
            PublishedExamPort publishedExamPort,
            CatalogLookup catalogLookup,
            PracticeSuggestionRepository repository) {
        this.entitlementPort = Objects.requireNonNull(entitlementPort);
        this.publishedExamPort = Objects.requireNonNull(publishedExamPort);
        this.catalogLookup = Objects.requireNonNull(catalogLookup);
        this.repository = Objects.requireNonNull(repository);
    }

    public List<Suggestions> suggestForFocusItems(
            UUID ownerId,
            String examKindCode,
            List<FocusList.FocusItem> focusItems,
            Map<UUID, String> subjectCodeById) {
        if (focusItems == null || focusItems.isEmpty()) {
            return List.of();
        }
        String normKind = TopicEvidence.normalizeCode(examKindCode);
        if (normKind == null) {
            return focusItems.stream().<Suggestions>map(ignored -> new Suggestions.Storefront("")).toList();
        }

        List<PreparableGrant> grants = entitlementPort.preparableGrants(ownerId);
        if (grants.isEmpty()) {
            return storefrontForAll(focusItems, normKind);
        }

        List<ExamCandidate> candidates = new ArrayList<>();
        for (PreparableGrant grant : grants) {
            ServingExam serving = publishedExamPort.findServing(grant.examId()).orElse(null);
            if (serving == null || serving.version() == null) {
                continue;
            }
            if (!normKind.equals(TopicEvidence.normalizeCode(serving.version().kindCode()))) {
                continue;
            }
            List<ServingPath> allowedPaths =
                    TopicEvidence.intersectServingPaths(serving.servingPaths(), grant.optionCodes());
            if (allowedPaths.isEmpty()) {
                continue;
            }
            Map<Integer, PublishedVersion> versionsByNo = loadAllowedVersions(serving, allowedPaths);
            PublishedVersion representative =
                    versionsByNo.getOrDefault(allowedPaths.getFirst().versionNo(), serving.version());
            Map<String, Set<Integer>> servingVersionsBySubject =
                    TopicEvidence.servingVersionsBySubject(allowedPaths, versionsByNo, subjectCodeById);
            if (servingVersionsBySubject.isEmpty()) {
                continue;
            }
            candidates.add(new ExamCandidate(
                    grant,
                    representative.name(),
                    Scope.parse(representative.scope()),
                    servingVersionsBySubject));
        }

        if (candidates.isEmpty()) {
            return storefrontForAll(focusItems, normKind);
        }

        List<UUID> candidateExamIds = candidates.stream().map(c -> c.grant().examId()).toList();
        Map<UUID, Integer> attemptsTakenByExam = repository.countValidAttemptsByExam(ownerId, candidateExamIds);

        Set<VersionKey> topicVersionKeys = new LinkedHashSet<>();
        for (FocusList.FocusItem item : focusItems) {
            if (item.kind() != FocusList.TargetKind.TOPIC) {
                continue;
            }
            String normSubject = TopicEvidence.normalizeCode(item.subjectCode());
            if (normSubject == null) {
                continue;
            }
            for (ExamCandidate candidate : candidates) {
                Set<Integer> versions = candidate.servingVersionsBySubject().get(normSubject);
                if (versions != null) {
                    for (Integer vNo : versions) {
                        topicVersionKeys.add(new VersionKey(candidate.grant().examId(), vNo));
                    }
                }
            }
        }

        Map<VersionKey, List<RequiredGroup>> groupsByVersion =
                topicVersionKeys.isEmpty() ? Map.of() : publishedExamPort.requiredGroups(topicVersionKeys);
        KnowledgeAncestry ancestry = loadAncestry(groupsByVersion);

        List<Suggestions> results = new ArrayList<>(focusItems.size());
        for (FocusList.FocusItem item : focusItems) {
            String normSubject = TopicEvidence.normalizeCode(item.subjectCode());
            if (normSubject == null) {
                results.add(new Suggestions.Storefront(normKind));
                continue;
            }
            List<PracticeSuggestion> eligible = new ArrayList<>();
            for (ExamCandidate candidate : candidates) {
                Set<Integer> versions = candidate.servingVersionsBySubject().get(normSubject);
                if (versions == null || versions.isEmpty()) {
                    continue;
                }
                if (item.kind() == FocusList.TargetKind.TOPIC
                        && !hasTopicEvidence(candidate.grant().examId(), versions, item.topicItemId(), normSubject, groupsByVersion, ancestry)) {
                    continue;
                }
                PreparableGrant grant = candidate.grant();
                eligible.add(new PracticeSuggestion(
                        grant.entitlementId(),
                        grant.examId(),
                        candidate.title(),
                        candidate.scope(),
                        grant.remainingAttempts(),
                        grant.expiresAt(),
                        attemptsTakenByExam.getOrDefault(grant.examId(), 0)));
            }
            results.add(PracticeSuggestionRanker.rank(eligible, normKind));
        }
        return List.copyOf(results);
    }

    private boolean hasTopicEvidence(
            UUID examId,
            Set<Integer> versions,
            UUID topicItemId,
            String normSubject,
            Map<VersionKey, List<RequiredGroup>> groupsByVersion,
            KnowledgeAncestry ancestry) {
        List<RequiredGroup> groups = new ArrayList<>();
        for (Integer versionNo : versions) {
            List<RequiredGroup> versionGroups = groupsByVersion.get(new VersionKey(examId, versionNo));
            if (versionGroups != null) {
                groups.addAll(versionGroups);
            }
        }
        return TopicEvidence.hasRequiredTopicEvidence(topicItemId, normSubject, groups, ancestry);
    }

    private Map<Integer, PublishedVersion> loadAllowedVersions(ServingExam serving, List<ServingPath> allowedPaths) {
        Map<Integer, PublishedVersion> byVersion = new HashMap<>();
        PublishedVersion base = serving.version();
        byVersion.put(base.versionNo(), base);
        for (ServingPath path : allowedPaths) {
            byVersion.computeIfAbsent(
                    path.versionNo(),
                    vNo -> publishedExamPort.loadVersion(serving.examId(), vNo).orElse(null));
        }
        return byVersion;
    }

    private KnowledgeAncestry loadAncestry(Map<VersionKey, List<RequiredGroup>> groupsByVersion) {
        if (groupsByVersion.isEmpty()) {
            return KnowledgeAncestry.empty();
        }
        Set<UUID> nodeIds = new LinkedHashSet<>();
        for (List<RequiredGroup> groups : groupsByVersion.values()) {
            for (RequiredGroup group : groups) {
                nodeIds.addAll(group.nodeIds());
            }
        }
        if (nodeIds.isEmpty()) {
            return KnowledgeAncestry.empty();
        }
        Map<UUID, List<CatalogLookup.CatalogNode>> raw = catalogLookup.ancestry(nodeIds);
        Map<UUID, List<KnowledgeNode>> domain = new HashMap<>(raw.size() * 2);
        raw.forEach((id, chain) -> domain.put(
                id,
                chain.stream()
                        .map(n -> new KnowledgeNode(n.id(), n.code(), n.nameVi(), n.nameEn(), n.depth()))
                        .toList()));
        return new KnowledgeAncestry(domain);
    }

    private static List<Suggestions> storefrontForAll(List<FocusList.FocusItem> items, String kindCode) {
        Suggestions storefront = new Suggestions.Storefront(kindCode);
        return items.stream().map(ignored -> storefront).toList();
    }

    private record ExamCandidate(
            PreparableGrant grant,
            String title,
            Scope scope,
            Map<String, Set<Integer>> servingVersionsBySubject) {}
}
