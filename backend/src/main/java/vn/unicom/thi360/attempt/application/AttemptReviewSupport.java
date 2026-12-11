package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Shared review gate, parent/child visibility filtering, and issued version snapshot loading
 * for attempt review and solution-asset authorization.
 */
final class AttemptReviewSupport {

    private AttemptReviewSupport() {}

    sealed interface ReviewGate permits ReviewGate.NotFinished, ReviewGate.Reviewable {
        record NotFinished() implements ReviewGate {}

        record Reviewable(List<AttemptItem> visibleItems, boolean partialPending) implements ReviewGate {
            boolean exposesSolution(AttemptItem item) {
                boolean partialSetContainer = partialPending
                        && item.getQuestionType() == QuestionType.QUESTION_SET
                        && (item.getOutcome() == null || item.getOutcome() == ItemOutcome.PENDING_REVIEW);
                return !partialSetContainer && item.getOutcome() != ItemOutcome.PENDING_REVIEW;
            }
        }
    }

    static boolean isReviewableState(AttemptState state) {
        return state == AttemptState.SCORED || state == AttemptState.PENDING_REVIEW;
    }

    static ReviewGate evaluateReviewGate(Attempt attempt, List<AttemptItem> allItems) {
        return evaluateReviewGate(attempt, allItems, Set.of());
    }

    static ReviewGate evaluateReviewGate(
            Attempt attempt, List<AttemptItem> allItems, Set<UUID> preliminaryItemIds) {
        if (!isReviewableState(attempt.getState())) {
            return new ReviewGate.NotFinished();
        }
        List<AttemptItem> inScope = filterStudentVisibleItems(allItems);
        boolean partialPending = attempt.getState() == AttemptState.PENDING_REVIEW;
        List<AttemptItem> visible = partialPending
                ? filterAutoGradedForPendingReview(inScope, preliminaryItemIds)
                : inScope;
        return new ReviewGate.Reviewable(visible, partialPending);
    }

    /**
     * Filters items matching {@code AttemptAssetService#isItemStudentVisible}: excludes out-of-scope
     * items, children whose parent {@code QUESTION_SET} is out of scope, and {@code QUESTION_SET}
     * parents whose children are all out of scope.
     */
    static List<AttemptItem> filterStudentVisibleItems(List<AttemptItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        Map<UUID, AttemptItem> byId = new HashMap<>(items.size() * 2);
        Set<UUID> parentsWithChildren = new HashSet<>();
        Set<UUID> parentsWithInScopeChildren = new HashSet<>();
        for (AttemptItem item : items) {
            byId.put(item.getId(), item);
            if (item.getParentItemId() != null) {
                parentsWithChildren.add(item.getParentItemId());
                if (item.isInScope()) {
                    parentsWithInScopeChildren.add(item.getParentItemId());
                }
            }
        }
        List<AttemptItem> visible = new ArrayList<>(items.size());
        for (AttemptItem item : items) {
            if (!item.isInScope()) {
                continue;
            }
            if (item.getParentItemId() != null) {
                AttemptItem parent = byId.get(item.getParentItemId());
                if (parent != null && !parent.isInScope()) {
                    continue;
                }
            }
            if (item.getQuestionType() == QuestionType.QUESTION_SET
                    && parentsWithChildren.contains(item.getId())
                    && !parentsWithInScopeChildren.contains(item.getId())) {
                continue;
            }
            visible.add(item);
        }
        return visible;
    }

    static List<AttemptItem> filterAutoGradedForPendingReview(List<AttemptItem> items) {
        return filterAutoGradedForPendingReview(items, Set.of());
    }

    static List<AttemptItem> filterAutoGradedForPendingReview(
            List<AttemptItem> items, Set<UUID> preliminaryItemIds) {
        Set<UUID> safePreliminaryIds = preliminaryItemIds == null ? Set.of() : preliminaryItemIds;
        Set<UUID> visibleParents = new HashSet<>();
        for (AttemptItem item : items) {
            if (item.getParentItemId() != null && isVisibleDuringPendingReview(item, safePreliminaryIds)) {
                visibleParents.add(item.getParentItemId());
            }
        }
        List<AttemptItem> filtered = new ArrayList<>(items.size());
        for (AttemptItem item : items) {
            if (item.getQuestionType() == QuestionType.QUESTION_SET) {
                if (visibleParents.contains(item.getId())) {
                    filtered.add(item);
                }
                continue;
            }
            if (isVisibleDuringPendingReview(item, safePreliminaryIds)) {
                filtered.add(item);
            }
        }
        return filtered;
    }

    private static boolean isVisibleDuringPendingReview(AttemptItem item, Set<UUID> preliminaryItemIds) {
        if (item.getOutcome() == null) {
            return false;
        }
        if (item.getOutcome() != ItemOutcome.PENDING_REVIEW) {
            return true;
        }
        return item.getQuestionType() == QuestionType.ESSAY
                && preliminaryItemIds.contains(item.getId());
    }

    static Map<VersionKey, JsonNode> loadSnapshots(
            List<AttemptItem> visibleItems,
            Map<UUID, AttemptItem> allItemsById,
            AttemptItemRepository attemptItemRepository,
            QuestionSourcePort questionSourcePort) {
        if (visibleItems == null || visibleItems.isEmpty()) {
            return Map.of();
        }
        Set<VersionKey> keys = new LinkedHashSet<>();
        for (AttemptItem item : visibleItems) {
            keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }
        Map<VersionKey, JsonNode> map = new LinkedHashMap<>(keys.size() * 2);
        loadVersionsInto(keys, map, questionSourcePort);

        Set<UUID> missingParentItemIds = new LinkedHashSet<>();
        Set<VersionKey> parentKeys = new LinkedHashSet<>();
        for (AttemptItem item : visibleItems) {
            VersionKey key = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
            if (!map.containsKey(key) && item.getParentItemId() != null) {
                AttemptItem parent = allItemsById != null ? allItemsById.get(item.getParentItemId()) : null;
                if (parent != null) {
                    parentKeys.add(new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
                } else {
                    missingParentItemIds.add(item.getParentItemId());
                }
            }
        }
        if (!missingParentItemIds.isEmpty()) {
            for (AttemptItem parent : attemptItemRepository.findAllById(missingParentItemIds)) {
                parentKeys.add(new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
            }
        }
        if (!parentKeys.isEmpty()) {
            loadVersionsInto(parentKeys, map, questionSourcePort);
        }
        return map;
    }

    private static void loadVersionsInto(
            Set<VersionKey> keys, Map<VersionKey, JsonNode> map, QuestionSourcePort questionSourcePort) {
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            if (version == null || version.snapshot() == null) {
                continue;
            }
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String idText = child.path("id").asText(null);
                    if (idText != null && !idText.isBlank()) {
                        try {
                            map.putIfAbsent(
                                    new VersionKey(UUID.fromString(idText.trim()), version.key().versionNo()),
                                    child);
                        } catch (IllegalArgumentException ignored) {
                            // Ignore malformed child UUID
                        }
                    }
                }
            }
        }
    }
}
