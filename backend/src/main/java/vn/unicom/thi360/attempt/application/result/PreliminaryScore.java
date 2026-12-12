package vn.unicom.thi360.attempt.application.result;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.PreliminaryCriterionView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.PreliminaryItemView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.PreliminaryResultView;
import vn.unicom.thi360.attempt.api.AttemptResultResponse.PreliminaryTotalView;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.AggregatedScore;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.ItemInput;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public final class PreliminaryScore {

    private PreliminaryScore() {}

    public record PendingDrafts(
            List<AttemptItem> pendingEssays,
            Map<UUID, EssayAiDraft> showableByItemId,
            boolean hasGenerating) {
        public static final PendingDrafts EMPTY = new PendingDrafts(List.of(), Map.of(), false);
    }

    public record ScaledCriterion(String id, String name, BigDecimal max) {}

    public static Optional<PreliminaryResultView> of(
            Attempt attempt,
            List<AttemptItem> items,
            Collection<EssayAiDraftRecord> drafts,
            Map<VersionKey, JsonNode> snapshots,
            ScoreAggregator.Input baseScoreInput) {
        return of(classify(attempt, items, drafts), snapshots, baseScoreInput);
    }

    public static Optional<PreliminaryResultView> of(
            PendingDrafts pending,
            Map<VersionKey, JsonNode> snapshots,
            ScoreAggregator.Input baseScoreInput) {
        if (pending.showableByItemId().isEmpty()) {
            return Optional.empty();
        }
        List<PreliminaryItemView> itemViews = new ArrayList<>(pending.showableByItemId().size());
        for (AttemptItem item : pending.pendingEssays()) {
            EssayAiDraft draft = pending.showableByItemId().get(item.getId());
            if (draft == null) {
                continue;
            }
            JsonNode snapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
            itemViews.add(toItemView(item, draft, snapshot));
        }

        PreliminaryTotalView total = null;
        if (pending.showableByItemId().size() == pending.pendingEssays().size()) {
            ScoreAggregator.Input substituted = substitutePendingEssays(baseScoreInput, pending.showableByItemId());
            AggregatedScore aggregated = ScoreAggregator.aggregate(substituted);
            if (!aggregated.pendingReview()
                    && aggregated.rawScore() != null
                    && aggregated.displayScore() != null) {
                total = new PreliminaryTotalView(
                        aggregated.rawScore(),
                        aggregated.displayScore(),
                        aggregated.scaleMax());
            }
        }

        return Optional.of(new PreliminaryResultView(List.copyOf(itemViews), total));
    }

    public static PendingDrafts classify(
            Attempt attempt, List<AttemptItem> items, Collection<EssayAiDraftRecord> drafts) {
        if (!isEligibleAttempt(attempt) || drafts.isEmpty()) {
            return PendingDrafts.EMPTY;
        }
        List<AttemptItem> pendingEssays = pendingEssayItems(items);
        if (pendingEssays.isEmpty()) {
            return PendingDrafts.EMPTY;
        }
        return classifyPending(pendingEssays, drafts);
    }

    public static PendingDrafts classifyPending(
            List<AttemptItem> pendingEssays, Collection<EssayAiDraftRecord> drafts) {
        if (pendingEssays.isEmpty() || drafts.isEmpty()) {
            return PendingDrafts.EMPTY;
        }
        Map<UUID, EssayAiDraftRecord> draftsByItemId = indexByItemId(drafts);
        Map<UUID, EssayAiDraft> showableByItemId = new LinkedHashMap<>();
        boolean hasGenerating = false;
        for (AttemptItem item : pendingEssays) {
            EssayAiDraftRecord record = draftsByItemId.get(item.getId());
            if (record == null) {
                continue;
            }
            if (record.getState() == EssayAiState.GENERATING) {
                hasGenerating = true;
            } else if (isShowable(record)) {
                showableByItemId.put(item.getId(), record.getDraft());
            }
        }
        return new PendingDrafts(pendingEssays, showableByItemId, hasGenerating);
    }

    public static boolean isEligibleAttempt(Attempt attempt) {
        return attempt.getState() == AttemptState.PENDING_REVIEW && !attempt.isRegrading();
    }

    public static List<AttemptItem> pendingEssayItems(List<AttemptItem> items) {
        if (items.isEmpty()) {
            return List.of();
        }
        Set<UUID> outOfScopeParents = new HashSet<>();
        for (AttemptItem item : items) {
            if (!item.isInScope()) {
                outOfScopeParents.add(item.getId());
            }
        }
        List<AttemptItem> pending = new ArrayList<>();
        for (AttemptItem item : items) {
            if (!item.isInScope()) {
                continue;
            }
            if (item.getParentItemId() != null && outOfScopeParents.contains(item.getParentItemId())) {
                continue;
            }
            if (item.getQuestionType() == QuestionType.ESSAY
                    && item.getOutcome() == ItemOutcome.PENDING_REVIEW) {
                pending.add(item);
            }
        }
        return pending;
    }

    public static boolean isShowable(EssayAiDraftRecord record) {
        return record != null
                && record.getState() == EssayAiState.READY
                && record.getDraft() != null
                && record.getDraft().confidence() != EssayAiDraft.Confidence.LOW;
    }

    public static PreliminaryItemView toItemView(AttemptItem item, EssayAiDraft draft, JsonNode snapshot) {
        Map<String, ScaledCriterion> scaled = scaledCriteriaById(item.getPointsMax(), snapshot);
        List<PreliminaryCriterionView> criteria = new ArrayList<>(draft.criteria().size());
        for (EssayAiDraft.CriterionDraft criterion : draft.criteria()) {
            ScaledCriterion meta = scaled.get(criterion.id());
            criteria.add(new PreliminaryCriterionView(
                    criterion.id(),
                    meta != null ? meta.name() : null,
                    normalize(criterion.points()),
                    meta != null ? meta.max() : null,
                    criterion.reason()));
        }
        return new PreliminaryItemView(
                item.getId(),
                item.getDisplayNo(),
                normalize(draft.points()),
                normalize(item.getPointsMax()),
                List.copyOf(criteria),
                draft.summary());
    }

    public static Map<String, ScaledCriterion> scaledCriteriaById(BigDecimal pointsMax, JsonNode snapshot) {
        if (pointsMax == null || snapshot == null || snapshot.isMissingNode() || snapshot.isNull()) {
            return Map.of();
        }
        JsonNode rubricNode = snapshot.path("body").path("rubric");
        if (!rubricNode.isArray() || rubricNode.isEmpty()) {
            return Map.of();
        }
        List<String> ids = new ArrayList<>(rubricNode.size());
        List<String> names = new ArrayList<>(rubricNode.size());
        List<RubricScale.Weight> weights = new ArrayList<>(rubricNode.size());
        for (JsonNode entry : rubricNode) {
            String id = textOrNull(entry, "id");
            BigDecimal weight = decimalOrNull(entry.path("points"));
            if (id == null || id.isBlank() || weight == null || weight.signum() <= 0) {
                return Map.of();
            }
            ids.add(id);
            names.add(textOrNull(entry, "description"));
            weights.add(new RubricScale.Weight(weight));
        }
        RubricScale.Scale scale = RubricScale.of(pointsMax, weights);
        Map<String, ScaledCriterion> result = new LinkedHashMap<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            result.put(ids.get(i), new ScaledCriterion(ids.get(i), names.get(i), scale.max().get(i)));
        }
        return result;
    }

    private static Map<UUID, EssayAiDraftRecord> indexByItemId(Collection<EssayAiDraftRecord> drafts) {
        Map<UUID, EssayAiDraftRecord> map = new HashMap<>(drafts.size() * 2);
        for (EssayAiDraftRecord record : drafts) {
            map.put(record.getItemId(), record);
        }
        return map;
    }

    private static ScoreAggregator.Input substitutePendingEssays(
            ScoreAggregator.Input base, Map<UUID, EssayAiDraft> showableByItemId) {
        List<ItemInput> baseItems = base.items();
        List<ItemInput> replaced = new ArrayList<>(baseItems.size());
        for (ItemInput item : baseItems) {
            EssayAiDraft draft = showableByItemId.get(item.id());
            if (draft != null && item.outcome() == ItemOutcome.PENDING_REVIEW) {
                replaced.add(new ItemInput(
                        item.id(),
                        item.partId(),
                        item.parentItemId(),
                        item.subjectItemId(),
                        item.sectionId(),
                        item.componentCode(),
                        item.questionType(),
                        item.unitCount(),
                        item.inScope(),
                        item.pointsMax(),
                        draft.points(),
                        resolveOutcome(draft.points(), item.pointsMax()),
                        stripExactFraction(item.gradingDetail())));
            } else {
                replaced.add(item);
            }
        }
        return new ScoreAggregator.Input(
                base.examKindCode(),
                base.practiceScoring(),
                base.referenceMax(),
                base.parts(),
                replaced,
                base.sections(),
                base.scoring());
    }

    private static ItemOutcome resolveOutcome(BigDecimal points, BigDecimal pointsMax) {
        if (pointsMax != null && points.compareTo(pointsMax) >= 0) {
            return ItemOutcome.CORRECT;
        }
        if (points.compareTo(BigDecimal.ZERO) <= 0) {
            return ItemOutcome.WRONG;
        }
        return ItemOutcome.PARTIAL;
    }

    // Strip any stale exactFraction so ScoreAggregator uses ExactRational.of(aiPoints) while keeping exactMaxFraction.
    private static Map<String, Object> stripExactFraction(Map<String, Object> detail) {
        if (detail == null || !detail.containsKey("exactFraction")) {
            return detail;
        }
        Map<String, Object> copy = new LinkedHashMap<>(detail);
        copy.remove("exactFraction");
        return copy;
    }

    private static BigDecimal normalize(BigDecimal value) {
        if (value == null) {
            return null;
        }
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || !node.hasNonNull(field)) {
            return null;
        }
        return node.get(field).asText();
    }

    private static BigDecimal decimalOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isTextual()) {
            try {
                return new BigDecimal(node.asText().trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
