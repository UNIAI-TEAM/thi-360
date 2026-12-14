package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.correction.PublishedScoringRule;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.ExactRational;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicies;
import vn.unicom.thi360.attempt.domain.grading.GradingPolicy;
import vn.unicom.thi360.attempt.domain.grading.ItemGradeResult;
import vn.unicom.thi360.attempt.domain.grading.ItemGrader;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.AggregatedScore;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.ItemInput;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.PartInput;
import vn.unicom.thi360.attempt.domain.grading.ScoreAggregator.SectionInput;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.spi.EssayPendingEvent;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.spi.PublishedExamPort.PublishedVersion;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.metrics.Thi360Metrics;
import vn.unicom.thi360.shared.outbox.OutboxPublisher;

/**
 * Orchestrates idempotent auto-grading and score aggregation for finished attempts (LT §9.1).
 *
 * <p>Executes grading in {@code PROPAGATION_REQUIRES_NEW} so failures never taint the outbox relay
 * transaction (AC-20). Reuses locked re-aggregation for manual essay finalization/reopen in AT-5.
 */
@Service
public class AttemptGradingService {

    private final AttemptRepository attemptRepository;
    private final AttemptPartRepository attemptPartRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final QuestionSourcePort questionSourcePort;
    private final PublishedExamPort publishedExamPort;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;
    private final Thi360Metrics metrics;
    private final EssayAiDraftRepository essayAiDraftRepository;
    private final OutboxPublisher outboxPublisher;
    private final List<EssayPendingListener> essayPendingListeners;
    private final AttemptSignals attemptSignals;

    @Autowired
    public AttemptGradingService(
            AttemptRepository attemptRepository,
            AttemptPartRepository attemptPartRepository,
            AttemptItemRepository attemptItemRepository,
            AttemptEventRepository attemptEventRepository,
            QuestionSourcePort questionSourcePort,
            PublishedExamPort publishedExamPort,
            PlatformTransactionManager transactionManager,
            Clock clock,
            Thi360Metrics metrics,
            EssayAiDraftRepository essayAiDraftRepository,
            OutboxPublisher outboxPublisher,
            List<EssayPendingListener> essayPendingListeners,
            AttemptSignals attemptSignals) {
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptPartRepository = Objects.requireNonNull(attemptPartRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.attemptEventRepository = Objects.requireNonNull(attemptEventRepository);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.publishedExamPort = Objects.requireNonNull(publishedExamPort);
        this.clock = Objects.requireNonNull(clock);
        this.metrics = Objects.requireNonNull(metrics);
        this.essayAiDraftRepository = essayAiDraftRepository;
        this.outboxPublisher = outboxPublisher;
        this.essayPendingListeners = essayPendingListeners == null ? List.of() : List.copyOf(essayPendingListeners);
        this.attemptSignals = attemptSignals == null ? AttemptSignals.noop() : attemptSignals;
        TransactionTemplate tx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
    }

    AttemptGradingService(
            AttemptRepository attemptRepository,
            AttemptPartRepository attemptPartRepository,
            AttemptItemRepository attemptItemRepository,
            AttemptEventRepository attemptEventRepository,
            QuestionSourcePort questionSourcePort,
            PublishedExamPort publishedExamPort,
            PlatformTransactionManager transactionManager,
            Clock clock,
            Thi360Metrics metrics) {
        this(
                attemptRepository,
                attemptPartRepository,
                attemptItemRepository,
                attemptEventRepository,
                questionSourcePort,
                publishedExamPort,
                transactionManager,
                clock,
                metrics,
                null,
                null,
                List.of(),
                AttemptSignals.noop());
    }

    /** Grades a finished attempt idempotently inside a dedicated {@code REQUIRES_NEW} transaction. */
    public void gradeFinishedAttempt(UUID attemptId) {
        long startNanos = System.nanoTime();
        Boolean graded = requiresNewTx.execute(status -> {
            Attempt attempt = attemptRepository.findByIdForUpdate(attemptId).orElse(null);
            if (attempt == null) {
                return false;
            }
            if (attempt.getState() == AttemptState.SCORED
                    || attempt.getState() == AttemptState.PENDING_REVIEW) {
                return false;
            }
            if (attempt.getState() != AttemptState.GRADING
                    && attempt.getState() != AttemptState.GRADING_ERROR) {
                return false;
            }
            gradeAndAggregateLocked(attempt, false);
            return true;
        });
        if (Boolean.TRUE.equals(graded)) {
            metrics.gradingCompleted(Duration.ofNanos(System.nanoTime() - startNanos));
        }
    }

    /** Re-grades an attempt from its stored immutable question versions while keeping FINAL essays (AC-16, AC-18). */
    public void regradeAttempt(UUID attemptId) {
        requiresNewTx.executeWithoutResult(status -> {
            Attempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                    .orElseThrow(() -> new NotFoundException("ATTEMPT_NOT_FOUND", "Attempt not found: " + attemptId));
            if (attempt.getState() == AttemptState.STARTING
                    || attempt.getState() == AttemptState.IN_PROGRESS
                    || attempt.getState() == AttemptState.ABORTED) {
                throw new ConflictException("ATTEMPT_NOT_FINISHED", null);
            }
            gradeAndAggregateLocked(attempt, true);
        });
    }

    /** Re-grades an already {@code FOR UPDATE}-locked {@link Attempt} in the caller's transaction (AT-5, AC-12). */
    public AggregatedScore regradeLockedAttempt(Attempt attempt) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("regradeLockedAttempt requires an active transaction");
        }
        Objects.requireNonNull(attempt, "attempt must not be null");
        if (attempt.getState() == AttemptState.STARTING
                || attempt.getState() == AttemptState.IN_PROGRESS
                || attempt.getState() == AttemptState.ABORTED) {
            throw new ConflictException("ATTEMPT_NOT_FINISHED", null);
        }
        return gradeAndAggregateLocked(attempt, true);
    }

    /** Marks the attempt {@code GRADING_ERROR} in a dedicated {@code REQUIRES_NEW} transaction when retries exhaust. */
    public void markGradingError(UUID attemptId, String errorMessage) {
        requiresNewTx.executeWithoutResult(status -> {
            Attempt attempt = attemptRepository.findByIdForUpdate(attemptId).orElse(null);
            if (attempt == null) {
                return;
            }
            if (attempt.getState() != AttemptState.GRADING
                    && attempt.getState() != AttemptState.GRADING_ERROR) {
                return;
            }
            Instant now = Instant.now(clock);
            attempt.markGradingError(errorMessage, now);
            attemptRepository.save(attempt);
            attemptEventRepository.save(new AttemptEvent(
                    Ids.newId(),
                    attemptId,
                    AttemptEventType.GRADING_FAILED,
                    null,
                    null,
                    now,
                    Map.of("error", safeError(errorMessage))));
            attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        });
    }

    /**
     * Re-aggregates scores on an already {@code FOR UPDATE}-locked {@link Attempt} (used by AT-4 and AT-5).
     */
    public AggregatedScore reaggregateLockedAttempt(Attempt attempt, Instant now) {
        return reaggregateLockedAttempt(attempt, now, "ESSAY_FINAL");
    }

    private AggregatedScore reaggregateLockedAttempt(Attempt attempt, Instant now, String publicationKind) {
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        List<AttemptItem> items = loadItemsInPaperOrder(attempt.getId(), parts);
        rollUpAndPersistQuestionSetsIfChanged(items);
        List<SectionInput> sections = loadSectionMetadata(attempt);

        AggregatedScore aggregated = ScoreAggregator.aggregate(toScoreInput(attempt, parts, items, sections, Map.of()));
        boolean firstGrade = attempt.getGradedAt() == null && attempt.getDisplayScore() == null && !attempt.isRegrading();
        attempt.applyGradingResult(
                aggregated.pendingReview(),
                aggregated.rawMaxScore(),
                aggregated.rawScore(),
                aggregated.displayScore(),
                aggregated.toResultJson(),
                now,
                now);
        attemptRepository.saveAndFlush(attempt);
        if (!aggregated.pendingReview()) {
            attemptRepository.captureOfficialGrade(attempt.getId(), Ids.newId(), publicationKind, firstGrade, null);
        }
        attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        return aggregated;
    }

    private void rollUpAndPersistQuestionSetsIfChanged(List<AttemptItem> items) {
        Map<UUID, List<ItemGradeResult>> childResultsByParentId = new LinkedHashMap<>();
        List<AttemptItem> setParents = new ArrayList<>();
        for (AttemptItem item : items) {
            if (!item.isInScope()) {
                continue;
            }
            if (item.getQuestionType() == QuestionType.QUESTION_SET) {
                setParents.add(item);
            } else if (item.getParentItemId() != null) {
                childResultsByParentId
                        .computeIfAbsent(item.getParentItemId(), ignored -> new ArrayList<>())
                        .add(toCurrentItemGradeResult(item));
            }
        }
        if (setParents.isEmpty()) {
            return;
        }
        List<AttemptItem> updatedParents = new ArrayList<>();
        for (AttemptItem parent : setParents) {
            List<ItemGradeResult> children = childResultsByParentId.getOrDefault(parent.getId(), List.of());
            ItemGradeResult rolledUp = ItemGrader.rollUpQuestionSet(children, parent.getPointsMax());
            if (!decimalEquals(parent.getEarnedPoints(), rolledUp.earnedPoints())
                    || parent.getOutcome() != rolledUp.outcome()
                    || !Objects.equals(parent.getGradingDetail(), rolledUp.gradingDetail())) {
                parent.recordGrading(rolledUp.earnedPoints(), rolledUp.outcome(), rolledUp.gradingDetail());
                updatedParents.add(parent);
            }
        }
        if (!updatedParents.isEmpty()) {
            attemptItemRepository.saveAll(updatedParents);
        }
    }

    private static boolean decimalEquals(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.compareTo(b) == 0;
    }

    private AggregatedScore gradeAndAggregateLocked(Attempt attempt, boolean regrade) {
        List<AttemptPart> parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        List<AttemptItem> items = loadItemsInPaperOrder(attempt.getId(), parts);

        List<AttemptItem> inScopeItems = items.stream().filter(AttemptItem::isInScope).toList();
        Map<VersionKey, JsonNode> snapshots = loadSnapshots(inScopeItems);
        GradingPolicy policy = GradingPolicies.forKind(attempt.getExamKindCode());

        Map<UUID, List<ItemGradeResult>> childResultsByParentId = new LinkedHashMap<>();
        List<AttemptItem> setParents = new ArrayList<>();

        for (AttemptItem item : inScopeItems) {
            if (item.getQuestionType() == QuestionType.QUESTION_SET) {
                setParents.add(item);
                continue;
            }

            ItemGradeResult gradeResult;
            if (item.isFinalizedManualEssay()) {
                gradeResult = toCurrentItemGradeResult(item);
            } else {
                JsonNode snapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
                if (snapshot == null && item.getQuestionType() != QuestionType.ESSAY) {
                    throw new IllegalStateException(
                            "Missing issued question snapshot for "
                                    + item.getQuestionId()
                                    + " v"
                                    + item.getQuestionVersionNo());
                }
                gradeResult = ItemGrader.gradeWithRule(
                        item.getQuestionType(),
                        snapshot,
                        item.getAnswer(),
                        item.getScoringRule(),
                        item.getPointsMax(),
                        policy);
                item.recordGrading(gradeResult.earnedPoints(), gradeResult.outcome(), gradeResult.gradingDetail());
            }

            if (item.getParentItemId() != null) {
                childResultsByParentId
                        .computeIfAbsent(item.getParentItemId(), ignored -> new ArrayList<>())
                        .add(gradeResult);
            }
        }

        for (AttemptItem parent : setParents) {
            List<ItemGradeResult> children = childResultsByParentId.getOrDefault(parent.getId(), List.of());
            ItemGradeResult rolledUp = ItemGrader.rollUpQuestionSet(children, parent.getPointsMax());
            parent.recordGrading(rolledUp.earnedPoints(), rolledUp.outcome(), rolledUp.gradingDetail());
        }

        if (!items.isEmpty()) {
            attemptItemRepository.saveAll(items);
        }

        Instant now = Instant.now(clock);
        AggregatedScore aggregated = reaggregateLockedAttempt(attempt, now, "AUTOMATIC");

        attemptEventRepository.save(new AttemptEvent(
                Ids.newId(),
                attempt.getId(),
                regrade ? AttemptEventType.REGRADED : AttemptEventType.GRADED,
                null,
                null,
                now,
                Map.of(
                        "state", attempt.getState().name(),
                        "pendingReview", aggregated.pendingReview())));

        notifyPendingEssaysIfUntracked(attempt, inScopeItems, aggregated, now);
        if (aggregated.pendingReview()) {
            attemptSignals.gradingQueueChanged();
        }
        return aggregated;
    }

    private void notifyPendingEssaysIfUntracked(
            Attempt attempt,
            List<AttemptItem> inScopeItems,
            AggregatedScore aggregated,
            Instant now) {
        if (!aggregated.pendingReview()
                || attempt.isRegrading()
                || essayAiDraftRepository == null
                || outboxPublisher == null) {
            return;
        }
        List<AttemptItem> pendingEssays = inScopeItems.stream()
                .filter(item -> item.getQuestionType() == QuestionType.ESSAY
                        && item.getOutcome() == ItemOutcome.PENDING_REVIEW)
                .toList();
        if (pendingEssays.isEmpty()) {
            return;
        }
        List<UUID> candidateIds = pendingEssays.stream().map(AttemptItem::getId).toList();
        Set<UUID> existingDraftIds = Set.copyOf(essayAiDraftRepository.findExistingItemIds(candidateIds));
        List<AttemptItem> untracked = pendingEssays.stream()
                .filter(item -> !existingDraftIds.contains(item.getId()))
                .toList();
        if (untracked.isEmpty()) {
            return;
        }
        List<AttemptItem> immutableUntracked = List.copyOf(untracked);
        for (EssayPendingListener listener : essayPendingListeners) {
            listener.onPending(attempt, immutableUntracked, now);
        }
        List<UUID> itemIds = immutableUntracked.stream().map(AttemptItem::getId).toList();
        outboxPublisher.publish(
                EssayPendingEvent.ESSAY_PENDING_TOPIC,
                new EssayPendingEvent(attempt.getId(), itemIds));
    }

    private List<AttemptItem> loadItemsInPaperOrder(UUID attemptId, List<AttemptPart> parts) {
        List<AttemptItem> items = new ArrayList<>(attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(attemptId));
        Map<UUID, Integer> partOrdById = new HashMap<>(parts.size());
        for (AttemptPart part : parts) {
            partOrdById.put(part.getId(), part.getOrd());
        }
        items.sort(Comparator
                .comparingInt((AttemptItem item) -> partOrdById.getOrDefault(item.getPartId(), Integer.MAX_VALUE))
                .thenComparingInt(AttemptItem::getOrd));
        return items;
    }

    private Map<VersionKey, JsonNode> loadSnapshots(List<AttemptItem> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        Set<VersionKey> keysToLoad = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            keysToLoad.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }
        List<Version> loaded = questionSourcePort.loadVersions(List.copyOf(keysToLoad));
        Map<VersionKey, JsonNode> map = new HashMap<>(loaded.size() * 2);
        for (Version version : loaded) {
            if (version == null || version.snapshot() == null) {
                continue;
            }
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String childIdText = child.path("id").asText(null);
                    if (childIdText != null && !childIdText.isBlank()) {
                        try {
                            map.putIfAbsent(
                                    new VersionKey(UUID.fromString(childIdText.trim()), version.key().versionNo()),
                                    child);
                        } catch (IllegalArgumentException ignored) {
                            // Ignore malformed child UUID
                        }
                    }
                }
            }
        }
        return map;
    }

    private static ItemGradeResult toCurrentItemGradeResult(AttemptItem item) {
        ItemOutcome outcome = item.getOutcome();
        if (outcome == null || outcome == ItemOutcome.PENDING_REVIEW) {
            return ItemGradeResult.pendingReview(item.getPointsMax(), item.getGradingDetail());
        }
        BigDecimal earned = item.getEarnedPoints() != null ? item.getEarnedPoints() : BigDecimal.ZERO;
        ExactRational exact = ExactRational.of(earned);
        if (item.getGradingDetail() != null && item.getGradingDetail().get("exactFraction") instanceof String s) {
            try {
                exact = ExactRational.parse(s);
            } catch (RuntimeException ignored) {
                // Keep decimal value
            }
        }
        return ItemGradeResult.graded(exact, item.getPointsMax(), outcome, item.getGradingDetail());
    }

    private List<SectionInput> loadSectionMetadata(Attempt attempt) {
        if (!"VACT".equals(attempt.getExamKindCode())) {
            return List.of();
        }
        Optional<PublishedVersion> published =
                publishedExamPort.loadVersion(attempt.getExamId(), attempt.getExamVersionNo());
        if (published.isEmpty() || published.get().parts() == null) {
            return List.of();
        }
        List<SectionInput> sections = new ArrayList<>();
        for (PublishedExamPort.Part part : published.get().parts()) {
            if (part.sections() == null) {
                continue;
            }
            for (PublishedExamPort.Section sec : part.sections()) {
                sections.add(new SectionInput(sec.id(), sec.subjectCode(), sec.questionCount()));
            }
        }
        return sections;
    }

    private static ScoreAggregator.Input toScoreInput(
            Attempt attempt,
            List<AttemptPart> parts,
            List<AttemptItem> items,
            List<SectionInput> sections,
            Map<UUID, ItemGradeResult> changes) {
        List<PartInput> partInputs = parts.stream()
                .map(p -> new PartInput(
                        p.getId(),
                        p.getPartCode(),
                        p.getPartName(),
                        p.getOrd(),
                        p.getState(),
                        p.getMaxPoints(),
                        p.getQuestionCountRequired()))
                .toList();
        List<ItemInput> itemInputs = items.stream()
                .map(i -> new ItemInput(
                        i.getId(),
                        i.getPartId(),
                        i.getParentItemId(),
                        i.getSubjectItemId(),
                        i.getSectionId(),
                        i.getComponentCode(),
                        i.getQuestionType(),
                        i.getUnitCount(),
                        i.isInScope(),
                        i.getPointsMax(),
                        changes.containsKey(i.getId()) ? changes.get(i.getId()).earnedPoints() : i.getEarnedPoints(),
                        changes.containsKey(i.getId()) ? changes.get(i.getId()).outcome() : i.getOutcome(),
                        changes.containsKey(i.getId()) ? changes.get(i.getId()).gradingDetail() : i.getGradingDetail()))
                .toList();
        return new ScoreAggregator.Input(
                attempt.getExamKindCode(),
                attempt.getPracticeScoring(),
                attempt.getReferenceMax(),
                partInputs,
                itemInputs,
                sections,
                attempt.getScoringSettings());
    }

    public record CorrectionProjection(AggregatedScore score, Map<UUID, ItemGradeResult> changes, String ruleDigest) {
        public CorrectionProjection {
            changes = Map.copyOf(changes);
        }
    }

    public CorrectionProjection projectCorrection(Attempt attempt, UUID question, int issuedVersion, int ruleVersion) {
        if (attempt.getState() != AttemptState.SCORED || attempt.isRegrading()) {
            throw new ConflictException("CORRECTION_RESULT_CHANGED");
        }
        var parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId());
        var items = loadItemsInPaperOrder(attempt.getId(), parts);
        var issued = new VersionKey(question, issuedVersion);
        var rule = new VersionKey(question, ruleVersion);
        var snapshots = new HashMap<VersionKey, JsonNode>();
        for (var v : questionSourcePort.loadPublishedVersions(List.of(issued, rule))) snapshots.put(v.key(), v.snapshot());
        if (!snapshots.containsKey(issued) || !snapshots.containsKey(rule)) {
            throw new ConflictException("CORRECTION_RULE_UNAVAILABLE");
        }
        var changes = new HashMap<UUID, ItemGradeResult>();
        Set<UUID> parents = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            if (!item.isInScope() || !question.equals(item.getQuestionId()) || item.getQuestionVersionNo() != issuedVersion) continue;
            JsonNode body = PublishedScoringRule.apply(item.getQuestionType(), snapshots.get(issued), snapshots.get(rule));
            changes.put(item.getId(), ItemGrader.grade(item.getQuestionType(), body, item.getAnswer(), item.getPointsMax(),
                    GradingPolicies.forKind(attempt.getExamKindCode())));
            if (item.getParentItemId() != null) parents.add(item.getParentItemId());
        }
        if (changes.isEmpty()) throw new ConflictException("CORRECTION_SCOPE_CHANGED");
        for (AttemptItem parent : items) {
            if (!parents.contains(parent.getId())) continue;
            var children = items.stream().filter(i -> i.isInScope() && parent.getId().equals(i.getParentItemId()))
                    .map(i -> changes.containsKey(i.getId()) ? changes.get(i.getId()) : toCurrentItemGradeResult(i)).toList();
            changes.put(parent.getId(), ItemGrader.rollUpQuestionSet(children, parent.getPointsMax()));
        }
        var score = ScoreAggregator.aggregate(toScoreInput(attempt, parts, items, loadSectionMetadata(attempt), changes));
        if (score.pendingReview()) throw new ConflictException("CORRECTION_RESULT_CHANGED");
        return new CorrectionProjection(score, changes, correctionDigest(snapshots.get(issued), snapshots.get(rule)));
    }

    private static String correctionDigest(JsonNode issued, JsonNode rule) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            digest.update(issued.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            digest.update((byte) 0);
            return java.util.HexFormat.of().formatHex(digest.digest(rule.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public void publishCorrection(Attempt locked, CorrectionProjection projection, Instant now) {
        var items = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(locked.getId());
        for (var item : items) {
            var grade = projection.changes().get(item.getId());
            if (grade != null) item.recordGrading(grade.earnedPoints(), grade.outcome(), grade.gradingDetail());
        }
        var score = projection.score();
        locked.applyGradingResult(false, score.rawMaxScore(), score.rawScore(), score.displayScore(), score.toResultJson(), now, now);
        attemptRepository.saveAndFlush(locked);
        attemptSignals.attemptChanged(locked.getId(), locked.getUserId());
    }

    private static String safeError(String errorMessage) {
        if (errorMessage == null || errorMessage.isBlank()) {
            return "GRADING_FAILED";
        }
        return errorMessage.length() > 500 ? errorMessage.substring(0, 500) : errorMessage;
    }
}
