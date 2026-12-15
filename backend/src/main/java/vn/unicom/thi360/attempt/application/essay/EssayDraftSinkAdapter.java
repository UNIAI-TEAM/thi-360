package vn.unicom.thi360.attempt.application.essay;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.application.essay.EssayDraftSourceAdapter.RawCriterion;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.CriterionDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;
import vn.unicom.thi360.attempt.domain.grading.EssayCriteriaRules;
import vn.unicom.thi360.attempt.domain.grading.EssayCriteriaRules.CriterionScore;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.spi.DraftAutoDecision;
import vn.unicom.thi360.attempt.spi.DraftResult;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;

@Service
public class EssayDraftSinkAdapter implements EssayDraftSink {

    private static final Set<String> ALLOWED_FAILURES =
            Set.of("TIMEOUT", "PROVIDER_ERROR", "INVALID_RESULT", "SOURCE_UNAVAILABLE");

    private final EssayAiDraftRepository essayAiDraftRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptRepository attemptRepository;
    private final QuestionSourcePort questionSourcePort;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final AttemptSignals attemptSignals;

    public EssayDraftSinkAdapter(
            EssayAiDraftRepository essayAiDraftRepository,
            AttemptItemRepository attemptItemRepository,
            AttemptRepository attemptRepository,
            QuestionSourcePort questionSourcePort,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            AttemptSignals attemptSignals) {
        this.essayAiDraftRepository = Objects.requireNonNull(essayAiDraftRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.clock = Objects.requireNonNull(clock);
        this.attemptSignals = Objects.requireNonNull(attemptSignals);
    }

    @Override
    @Transactional
    public boolean recordAutoDecision(UUID itemId, DraftAutoDecision decision) {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(decision, "decision must not be null");
        Timestamp now = Timestamp.from(Instant.now(clock));
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO attempt.essay_ai_draft (
                    item_id, auto_decision, auto_decided_at, state, version, updated_at
                ) VALUES (?, ?, ?, 'NONE', 0, ?)
                ON CONFLICT (item_id) DO NOTHING
                """,
                itemId,
                decision.name(),
                now,
                now);
        return inserted > 0;
    }

    @Override
    @Transactional
    public void markGenerating(UUID itemId, String resultKey) {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
        Instant now = Instant.now(clock);
        EssayAiDraftRecord record = essayAiDraftRepository.findById(itemId)
                .orElseGet(() -> EssayAiDraftRecord.empty(itemId, now));
        record.markGenerating(resultKey, now);
        essayAiDraftRepository.saveAndFlush(record);
        emitAttemptForItem(itemId);
    }

    @Override
    @Transactional
    public void markFailed(UUID itemId, String resultKey, String failure) {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
        Instant now = Instant.now(clock);
        EssayAiDraftRecord record = essayAiDraftRepository.findById(itemId).orElse(null);
        if (record == null
                || record.getState() != EssayAiState.GENERATING
                || !Objects.equals(record.getResultKey(), resultKey)) {
            return;
        }
        record.markFailed(normalizeFailure(failure), now);
        essayAiDraftRepository.saveAndFlush(record);
        emitAttemptForItem(itemId);
    }

    @Override
    @Transactional
    public void publish(UUID itemId, String resultKey, DraftResult result, UUID outputId) {
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(outputId, "outputId must not be null");

        Instant now = Instant.now(clock);
        EssayAiDraftRecord record = essayAiDraftRepository.findById(itemId).orElse(null);
        if (record == null
                || record.getState() != EssayAiState.GENERATING
                || !Objects.equals(record.getResultKey(), resultKey)) {
            return;
        }

        if (!isValidAgainstIssuedRubric(itemId, result)) {
            record.markFailed("INVALID_RESULT", now);
            essayAiDraftRepository.saveAndFlush(record);
            emitAttemptForItem(itemId);
            return;
        }

        EssayAiDraft draft = toDomainDraft(result);
        record.publish(draft, outputId, now);
        essayAiDraftRepository.saveAndFlush(record);
        emitAttemptForItem(itemId);
    }

    private void emitAttemptForItem(UUID itemId) {
        attemptItemRepository.findAttemptIdById(itemId)
                .flatMap(attemptRepository::findById)
                .ifPresent(attempt -> attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId()));
    }

    private boolean isValidAgainstIssuedRubric(UUID itemId, DraftResult result) {
        AttemptItem item = attemptItemRepository.findById(itemId).orElse(null);
        if (item == null || item.getPointsMax() == null) {
            return false;
        }
        BigDecimal points = result.points();
        if (points == null || points.signum() < 0 || points.compareTo(item.getPointsMax()) > 0) {
            return false;
        }
        AttemptItem parent = item.getParentItemId() != null
                ? attemptItemRepository.findById(item.getParentItemId()).orElse(null)
                : null;
        Map<VersionKey, JsonNode> snapshots =
                EssayDraftSourceAdapter.loadSnapshots(item, parent, questionSourcePort);
        JsonNode snapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        if (snapshot == null) {
            return false;
        }

        List<RawCriterion> rawCriteria = EssayDraftSourceAdapter.parseRawCriteria(snapshot.path("body"));
        List<RubricScale.Weight> weights = rawCriteria.stream()
                .map(c -> new RubricScale.Weight(c.weight()))
                .toList();
        RubricScale.Scale scale = RubricScale.of(item.getPointsMax(), weights);
        if (points.remainder(scale.unit()).signum() != 0) {
            return false;
        }

        List<String> rubricIds = rawCriteria.stream().map(RawCriterion::id).toList();
        List<CriterionScore> scores = result.criteria().stream()
                .map(c -> new CriterionScore(c.id(), c.points()))
                .toList();
        return EssayCriteriaRules.checkFinal(scores, points, scale, rubricIds).isEmpty();
    }

    private static EssayAiDraft toDomainDraft(DraftResult result) {
        List<CriterionDraft> criteria = result.criteria().stream()
                .map(c -> new CriterionDraft(c.id(), c.points(), c.reason()))
                .toList();
        Confidence confidence = switch (result.confidence()) {
            case HIGH -> Confidence.HIGH;
            case MEDIUM -> Confidence.MEDIUM;
            case LOW -> Confidence.LOW;
        };
        return new EssayAiDraft(criteria, result.points(), result.summary(), confidence);
    }

    private static String normalizeFailure(String failure) {
        if (failure == null || failure.isBlank()) {
            return "PROVIDER_ERROR";
        }
        String normalized = failure.trim().toUpperCase(java.util.Locale.ROOT);
        if ("PROVIDER_UNAVAILABLE".equals(normalized)) {
            return "PROVIDER_ERROR";
        }
        return ALLOWED_FAILURES.contains(normalized) ? normalized : "PROVIDER_ERROR";
    }
}
