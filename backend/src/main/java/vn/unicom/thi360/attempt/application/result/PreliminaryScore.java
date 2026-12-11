package vn.unicom.thi360.attempt.application.result;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

    public record Preliminary(List<PreliminaryItemView> items, PreliminaryTotalView total) {
        public Preliminary {
            items = items == null ? List.of() : List.copyOf(items);
        }

        public PreliminaryResultView toView() {
            return new PreliminaryResultView(items, total);
        }
    }

    public record ScaledCriterion(String id, String name, BigDecimal max) {}

    public static Optional<Preliminary> of(
            Attempt attempt,
            List<AttemptItem> items,
            Collection<EssayAiDraftRecord> drafts,
            Map<VersionKey, JsonNode> snapshots,
            ScoreAggregator.Input baseScoreInput) {
        if (!isEligibleAttempt(attempt) || drafts == null || drafts.isEmpty()) {
            return Optional.empty();
        }
        List<AttemptItem> pendingEssays = pendingEssayItems(items);
        if (pendingEssays.isEmpty()) {
            return Optional.empty();
        }

        Map<UUID, EssayAiDraftRecord> draftsByItemId = indexByItemId(drafts);
        Map<UUID, EssayAiDraft> showableByItemId = new LinkedHashMap<>();
        List<PreliminaryItemView> itemViews = new ArrayList<>(pendingEssays.size());
        for (AttemptItem item : pendingEssays) {
            EssayAiDraftRecord record = draftsByItemId.get(item.getId());
            if (!isShowable(record)) {
                continue;
            }
            EssayAiDraft draft = record.getDraft();
            showableByItemId.put(item.getId(), draft);
            JsonNode snapshot = snapshots == null
                    ? null
                    : snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
            itemViews.add(toItemView(item, draft, snapshot));
        }

        if (itemViews.isEmpty()) {
            return Optional.empty();
        }

        PreliminaryTotalView total = null;
        if (showableByItemId.size() == pendingEssays.size() && baseScoreInput != null) {
            ScoreAggregator.Input substituted = substitutePendingEssays(baseScoreInput, showableByItemId);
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

        return Optional.of(new Preliminary(itemViews, total));
    }

    public static boolean hasGeneratingDraft(
            Attempt attempt, List<AttemptItem> items, Collection<EssayAiDraftRecord> drafts) {
        if (!isEligibleAttempt(attempt) || drafts == null || drafts.isEmpty()) {
            return false;
        }
        Set<UUID> pendingIds = new HashSet<>();
        for (AttemptItem item : pendingEssayItems(items)) {
            pendingIds.add(item.getId());
        }
        if (pendingIds.isEmpty()) {
            return false;
        }
        for (EssayAiDraftRecord record : drafts) {
            if (record != null
                    && record.getState() == EssayAiState.GENERATING
                    && pendingIds.contains(record.getItemId())) {
                return true;
            }
        }
        return false;
    }

    public static Set<UUID> showablePendingEssayIds(
            Attempt attempt, List<AttemptItem> items, Collection<EssayAiDraftRecord> drafts) {
        if (!isEligibleAttempt(attempt) || drafts == null || drafts.isEmpty()) {
            return Set.of();
        }
        List<AttemptItem> pendingEssays = pendingEssayItems(items);
        if (pendingEssays.isEmpty()) {
            return Set.of();
        }
        Map<UUID, EssayAiDraftRecord> draftsByItemId = indexByItemId(drafts);
        Set<UUID> ids = new LinkedHashSet<>();
        for (AttemptItem item : pendingEssays) {
            if (isShowable(draftsByItemId.get(item.getId()))) {
                ids.add(item.getId());
            }
        }
        return ids;
    }

    public static List<AttemptItem> pendingEssayItems(List<AttemptItem> items) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        Set<UUID> outOfScopeParents = new HashSet<>();
        for (AttemptItem item : items) {
            if (!item.isInScope() && item.getId() != null) {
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

    private static boolean isEligibleAttempt(Attempt attempt) {
        return attempt != null
                && attempt.getState() == AttemptState.PENDING_REVIEW
                && !attempt.isRegrading();
    }

    private static Map<UUID, EssayAiDraftRecord> indexByItemId(Collection<EssayAiDraftRecord> drafts) {
        Map<UUID, EssayAiDraftRecord> map = new HashMap<>(drafts.size() * 2);
        for (EssayAiDraftRecord record : drafts) {
            if (record != null && record.getItemId() != null) {
                map.put(record.getItemId(), record);
            }
        }
        return map;
    }

    private static ScoreAggregator.Input substitutePendingEssays(
            ScoreAggregator.Input base, Map<UUID, EssayAiDraft> showableByItemId) {
        List<ItemInput> baseItems = base.items() == null ? List.of() : base.items();
        List<ItemInput> replaced = new ArrayList<>(baseItems.size());
        for (ItemInput item : baseItems) {
            EssayAiDraft draft = item.id() != null ? showableByItemId.get(item.id()) : null;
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
