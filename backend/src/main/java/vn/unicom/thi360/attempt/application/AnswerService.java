package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.AttemptPosition;
import vn.unicom.thi360.attempt.api.FinalAnswerChange;
import vn.unicom.thi360.attempt.api.FinalAnswerResult;
import vn.unicom.thi360.attempt.api.FinalAnswerStatus;
import vn.unicom.thi360.attempt.api.FlagChange;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.api.SaveAnswersResponse;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.AttemptTiming;
import vn.unicom.thi360.attempt.domain.EndReason;
import vn.unicom.thi360.attempt.domain.PartCloseReason;
import vn.unicom.thi360.attempt.domain.PartState;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.metrics.Thi360Metrics.CloseSource;

/**
 * Handles draft answer saving ({@code PUT /answers}), flags, position persistence, and implements
 * {@link FinalAnswerWriter} for atomic final-answer writes inside {@link AttemptLifecycleService}
 * (LT §6.3, §7.1, F8, F9, AC-1..AC-11).
 */
@Service
public class AnswerService implements FinalAnswerWriter {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);
    private static final String REASON_NOT_IN_SCOPE = "NOT_IN_SCOPE";
    private static final String REASON_INVALID_ANSWER = "INVALID_ANSWER";
    private static final String REASON_PART_CLOSED = "PART_CLOSED";
    private static final String REASON_TIME_UP = "TIME_UP";

    private final AttemptAccessGate accessGate;
    private final AttemptRepository attemptRepository;
    private final AttemptPartRepository attemptPartRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final QuestionSourcePort questionSourcePort;
    private final AnswerValueValidator answerValueValidator;
    private final AttemptSaveRateLimiter attemptSaveRateLimiter;
    private final OverdueAttemptCloser overdueAttemptCloser;
    private final AttemptSessionChecker attemptSessionChecker;
    private final ObjectProvider<AttemptLifecycleService> lifecycleServiceProvider;
    private final TransactionTemplate txTemplate;
    private final Clock clock;

    public AnswerService(
            AttemptAccessGate accessGate,
            AttemptRepository attemptRepository,
            AttemptPartRepository attemptPartRepository,
            AttemptItemRepository attemptItemRepository,
            AttemptEventRepository attemptEventRepository,
            QuestionSourcePort questionSourcePort,
            AnswerValueValidator answerValueValidator,
            AttemptSaveRateLimiter attemptSaveRateLimiter,
            OverdueAttemptCloser overdueAttemptCloser,
            AttemptSessionChecker attemptSessionChecker,
            ObjectProvider<AttemptLifecycleService> lifecycleServiceProvider,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.accessGate = Objects.requireNonNull(accessGate);
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptPartRepository = Objects.requireNonNull(attemptPartRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.attemptEventRepository = Objects.requireNonNull(attemptEventRepository);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.answerValueValidator = Objects.requireNonNull(answerValueValidator);
        this.attemptSaveRateLimiter = Objects.requireNonNull(attemptSaveRateLimiter);
        this.overdueAttemptCloser = Objects.requireNonNull(overdueAttemptCloser);
        this.attemptSessionChecker = Objects.requireNonNull(attemptSessionChecker);
        this.lifecycleServiceProvider = Objects.requireNonNull(lifecycleServiceProvider);
        this.txTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
    }

    private record ChangeInput(UUID itemId, long seq, AnswerValue answer) {}

    /** Saves draft answers, flags, and viewing position for the active edit session (LT §7.1). */
    public SaveAnswersResponse saveAnswers(
            UUID attemptId, UUID sessionId, SaveAnswersRequest request) {
        UUID userId = accessGate.requireLearner();
        if (attemptId == null || !attemptRepository.existsByIdAndUserId(attemptId, userId)) {
            throw new NotFoundException("NOT_FOUND", null);
        }

        attemptSaveRateLimiter.checkLimit(attemptId);
        overdueAttemptCloser.closeIfOverdue(attemptId, clock.instant());

        SaveAnswersRequest normalized =
                request == null
                        ? new SaveAnswersRequest(List.of(), List.of(), null)
                        : request;

        try {
            return txTemplate.execute(
                    status -> executeSaveAnswers(attemptId, userId, sessionId, normalized));
        } catch (ConflictException ex) {
            overdueAttemptCloser.closeIfOverdue(attemptId, clock.instant());
            throw ex;
        }
    }

    private SaveAnswersResponse executeSaveAnswers(
            UUID attemptId, UUID userId, UUID sessionId, SaveAnswersRequest request) {
        Attempt attempt =
                attemptRepository
                        .findByIdForUpdate(attemptId)
                        .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
        if (!attempt.getUserId().equals(userId)) {
            throw new NotFoundException("NOT_FOUND", null);
        }
        attemptSessionChecker.requireEditSession(attempt, sessionId);

        List<AttemptPart> parts =
                attemptPartRepository.findByAttemptIdOrderByOrdAscForUpdate(attemptId);
        Instant lockNow = clock.instant();
        if (attempt.getState() == AttemptState.IN_PROGRESS) {
            lifecycleServiceProvider.getObject()
                    .advanceOverdueInLock(attempt, parts, lockNow, CloseSource.REQUEST);
        }

        Set<UUID> itemIdsToLock = new LinkedHashSet<>();
        for (AnswerChange change : request.changes()) {
            if (change.itemId() != null) {
                itemIdsToLock.add(change.itemId());
            }
        }
        for (FlagChange flag : request.flags()) {
            if (flag.itemId() != null) {
                itemIdsToLock.add(flag.itemId());
            }
        }

        Map<UUID, AttemptItem> itemsById = lockItemsById(attemptId, itemIdsToLock);
        Map<UUID, AttemptItem> parentsById = loadParentItems(itemsById.values(), itemsById);
        Map<UUID, AttemptPart> partsById = indexPartsById(parts);
        Set<AttemptItem> dirtyItems = new LinkedHashSet<>();

        List<ChangeInput> changeInputs =
                request.changes().stream()
                        .map(c -> new ChangeInput(c.itemId(), c.seq(), c.answer()))
                        .toList();
        List<FinalAnswerResult> results =
                applyAnswerChanges(
                        attempt,
                        null,
                        sessionId,
                        partsById,
                        itemsById,
                        parentsById,
                        dirtyItems,
                        changeInputs,
                        lockNow);

        if (attempt.getState() == AttemptState.IN_PROGRESS) {
            for (FlagChange flag : request.flags()) {
                if (flag.itemId() == null || flag.flagged() == null) {
                    continue;
                }
                AttemptItem item = itemsById.get(flag.itemId());
                if (!isItemInScope(item, itemsById, parentsById)) {
                    continue;
                }
                AttemptPart part = partsById.get(item.getPartId());
                boolean targetFlagged = flag.flagged();
                if (resolveClosedReason(attempt, part, lockNow) == null
                        && item.isFlagged() != targetFlagged) {
                    item.setFlagged(targetFlagged);
                    dirtyItems.add(item);
                }
            }

            if (request.position() != null) {
                updatePositionIfValid(
                        attempt, partsById, itemsById, parentsById, request.position(), lockNow);
            }
        }

        if (!dirtyItems.isEmpty()) {
            attemptItemRepository.saveAllAndFlush(dirtyItems);
        }
        return new SaveAnswersResponse(results, lockNow);
    }

    @Override
    public List<FinalAnswerResult> writeFinalAnswers(
            Attempt attempt,
            AttemptPart targetPart,
            List<FinalAnswerChange> changes,
            Instant receivedAt) {
        if (changes == null || changes.isEmpty()) {
            return List.of();
        }
        Objects.requireNonNull(attempt, "attempt must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");

        Set<UUID> itemIdsToLock = new LinkedHashSet<>();
        for (FinalAnswerChange change : changes) {
            if (change != null && change.itemId() != null) {
                itemIdsToLock.add(change.itemId());
            }
        }

        Map<UUID, AttemptPart> partsById =
                indexPartsById(attemptPartRepository.findByAttemptIdOrderByOrdAsc(attempt.getId()));
        Map<UUID, AttemptItem> itemsById = lockItemsById(attempt.getId(), itemIdsToLock);
        Map<UUID, AttemptItem> parentsById = loadParentItems(itemsById.values(), itemsById);
        Set<AttemptItem> dirtyItems = new LinkedHashSet<>();

        List<ChangeInput> changeInputs = new ArrayList<>(changes.size());
        for (FinalAnswerChange c : changes) {
            if (c != null) {
                changeInputs.add(new ChangeInput(c.itemId(), c.seq(), c.answer()));
            }
        }

        List<FinalAnswerResult> results =
                applyAnswerChanges(
                        attempt,
                        targetPart,
                        attempt.getEditSessionId(),
                        partsById,
                        itemsById,
                        parentsById,
                        dirtyItems,
                        changeInputs,
                        receivedAt);

        if (!dirtyItems.isEmpty()) {
            attemptItemRepository.saveAllAndFlush(dirtyItems);
        }
        return results;
    }

    private List<FinalAnswerResult> applyAnswerChanges(
            Attempt attempt,
            AttemptPart targetPart,
            UUID sessionId,
            Map<UUID, AttemptPart> partsById,
            Map<UUID, AttemptItem> itemsById,
            Map<UUID, AttemptItem> parentsById,
            Set<AttemptItem> dirtyItems,
            List<ChangeInput> changes,
            Instant receivedAt) {
        if (changes.isEmpty()) {
            return List.of();
        }

        List<AttemptItem> itemsNeedingSnapshots = new ArrayList<>();
        for (ChangeInput change : changes) {
            AttemptItem item = itemsById.get(change.itemId());
            if (!isItemInScope(item, itemsById, parentsById)) {
                continue;
            }
            if (targetPart != null && !item.getPartId().equals(targetPart.getId())) {
                continue;
            }
            AttemptPart part = partsById.get(item.getPartId());
            if (resolveClosedReason(attempt, part, receivedAt) != null) {
                continue;
            }
            if (change.seq() > item.getAnswerSeq()
                    && change.answer() != null
                    && requiresSnapshot(item.getQuestionType())) {
                itemsNeedingSnapshots.add(item);
            }
        }

        Map<VersionKey, JsonNode> snapshots =
                loadSnapshotsForValidation(itemsNeedingSnapshots, itemsById, parentsById);
        List<FinalAnswerResult> results = new ArrayList<>(changes.size());

        for (ChangeInput change : changes) {
            UUID itemId = change.itemId();
            long seq = change.seq();
            AttemptItem item = itemsById.get(itemId);

            if (!isItemInScope(item, itemsById, parentsById)) {
                UUID partId = item == null ? null : item.getPartId();
                recordSaveRejected(
                        attempt.getId(), sessionId, partId, receivedAt, itemId, seq, REASON_NOT_IN_SCOPE);
                results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.REJECTED, REASON_NOT_IN_SCOPE));
                continue;
            }

            AttemptPart part = partsById.get(item.getPartId());
            if (targetPart != null && !item.getPartId().equals(targetPart.getId())) {
                String wrongPartReason =
                        part != null
                                        && part.getState() == PartState.CLOSED
                                        && part.getCloseReason() == PartCloseReason.TIME_UP
                                ? REASON_TIME_UP
                                : REASON_PART_CLOSED;
                recordSaveRejected(
                        attempt.getId(),
                        sessionId,
                        item.getPartId(),
                        receivedAt,
                        itemId,
                        seq,
                        wrongPartReason);
                results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.REJECTED, wrongPartReason));
                continue;
            }

            String closedReason = resolveClosedReason(attempt, part, receivedAt);
            if (closedReason != null) {
                recordSaveRejected(
                        attempt.getId(),
                        sessionId,
                        item.getPartId(),
                        receivedAt,
                        itemId,
                        seq,
                        closedReason);
                results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.REJECTED, closedReason));
                continue;
            }

            if (seq <= 0) {
                recordSaveRejected(
                        attempt.getId(),
                        sessionId,
                        item.getPartId(),
                        receivedAt,
                        itemId,
                        seq,
                        REASON_INVALID_ANSWER);
                results.add(
                        new FinalAnswerResult(
                                itemId, seq, FinalAnswerStatus.REJECTED, REASON_INVALID_ANSWER));
                continue;
            }

            if (seq < item.getAnswerSeq()) {
                results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.STALE, null));
                continue;
            }

            if (seq == item.getAnswerSeq()) {
                results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.SAVED, null));
                continue;
            }

            JsonNode snapshot = null;
            if (change.answer() != null && requiresSnapshot(item.getQuestionType())) {
                snapshot =
                        snapshots.get(
                                new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
                if (snapshot == null) {
                    log.error(
                            "Missing question snapshot for attemptId={} itemId={} questionId={} versionNo={}",
                            attempt.getId(),
                            item.getId(),
                            item.getQuestionId(),
                            item.getQuestionVersionNo());
                    throw new IllegalStateException(
                            "Missing question snapshot for attempt item "
                                    + item.getId()
                                    + " question="
                                    + item.getQuestionId()
                                    + " v"
                                    + item.getQuestionVersionNo());
                }
            }
            AnswerValueValidator.ValidationResult validation =
                    answerValueValidator.validate(item.getQuestionType(), snapshot, change.answer());
            if (!validation.valid()) {
                recordSaveRejected(
                        attempt.getId(),
                        sessionId,
                        item.getPartId(),
                        receivedAt,
                        itemId,
                        seq,
                        REASON_INVALID_ANSWER);
                results.add(
                        new FinalAnswerResult(
                                itemId, seq, FinalAnswerStatus.REJECTED, REASON_INVALID_ANSWER));
                continue;
            }

            item.recordAnswer(validation.normalized(), seq, receivedAt);
            dirtyItems.add(item);
            results.add(new FinalAnswerResult(itemId, seq, FinalAnswerStatus.SAVED, null));
        }

        return results;
    }

    private void updatePositionIfValid(
            Attempt attempt,
            Map<UUID, AttemptPart> partsById,
            Map<UUID, AttemptItem> itemsById,
            Map<UUID, AttemptItem> parentsById,
            AttemptPosition position,
            Instant now) {
        UUID partId = position.partId();
        UUID itemId = position.itemId();
        if (partId == null && itemId == null) {
            return;
        }

        if (partId != null) {
            AttemptPart part = partsById.get(partId);
            if (part == null || resolveClosedReason(attempt, part, now) != null) {
                return;
            }
        }

        UUID resolvedPartId = partId;
        if (itemId != null) {
            AttemptItem posItem = itemsById.get(itemId);
            if (posItem == null) {
                posItem =
                        attemptItemRepository
                                .findById(itemId)
                                .filter(i -> i.getAttemptId().equals(attempt.getId()))
                                .orElse(null);
            }
            if (posItem == null || !posItem.isInScope()) {
                return;
            }
            if (posItem.getParentItemId() != null) {
                AttemptItem parent = itemsById.get(posItem.getParentItemId());
                if (parent == null) {
                    parent = parentsById.get(posItem.getParentItemId());
                }
                if (parent == null) {
                    parent =
                            attemptItemRepository
                                    .findById(posItem.getParentItemId())
                                    .filter(p -> p.getAttemptId().equals(attempt.getId()))
                                    .orElse(null);
                }
                if (parent != null && !parent.isInScope()) {
                    return;
                }
            }
            AttemptPart owningPart = partsById.get(posItem.getPartId());
            if (owningPart == null || resolveClosedReason(attempt, owningPart, now) != null) {
                return;
            }
            if (resolvedPartId != null && !posItem.getPartId().equals(resolvedPartId)) {
                return;
            }
            resolvedPartId = posItem.getPartId();
        }

        Map<String, Object> posMap = new LinkedHashMap<>();
        if (resolvedPartId != null) {
            posMap.put("partId", resolvedPartId.toString());
        }
        if (itemId != null) {
            posMap.put("itemId", itemId.toString());
        }
        if (!posMap.isEmpty()) {
            attempt.updateLastPosition(posMap, now);
            attemptRepository.saveAndFlush(attempt);
        }
    }

    private Map<UUID, AttemptItem> lockItemsById(UUID attemptId, Set<UUID> itemIds) {
        if (itemIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, AttemptItem> map = new LinkedHashMap<>();
        for (AttemptItem item :
                attemptItemRepository.findByAttemptIdAndIdInOrderByIdAscForUpdate(
                        attemptId, itemIds)) {
            map.put(item.getId(), item);
        }
        return map;
    }

    private Map<UUID, AttemptItem> loadParentItems(
            Collection<AttemptItem> items, Map<UUID, AttemptItem> itemsById) {
        Set<UUID> parentIds = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            UUID parentId = item.getParentItemId();
            if (parentId != null && !itemsById.containsKey(parentId)) {
                parentIds.add(parentId);
            }
        }
        if (parentIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, AttemptItem> parents = new LinkedHashMap<>();
        for (AttemptItem parent : attemptItemRepository.findAllById(parentIds)) {
            parents.put(parent.getId(), parent);
        }
        return parents;
    }

    private static boolean isItemInScope(
            AttemptItem item,
            Map<UUID, AttemptItem> itemsById,
            Map<UUID, AttemptItem> parentsById) {
        if (item == null || !item.isInScope()) {
            return false;
        }
        UUID parentId = item.getParentItemId();
        if (parentId == null) {
            return true;
        }
        AttemptItem parent = itemsById.get(parentId);
        if (parent == null) {
            parent = parentsById.get(parentId);
        }
        return parent == null || parent.isInScope();
    }

    private static boolean requiresSnapshot(QuestionType type) {
        return type != null
                && type != QuestionType.QUESTION_SET
                && type != QuestionType.SHORT_ANSWER
                && type != QuestionType.ESSAY;
    }

    private Map<VersionKey, JsonNode> loadSnapshotsForValidation(
            List<AttemptItem> items,
            Map<UUID, AttemptItem> itemsById,
            Map<UUID, AttemptItem> parentsById) {
        if (items.isEmpty()) {
            return Map.of();
        }
        Set<VersionKey> keys = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        }
        Map<VersionKey, JsonNode> map = new LinkedHashMap<>();
        loadVersionsInto(keys, map);

        // Fallback for QUESTION_SET child items whose snapshot is embedded under parent's body.children
        Set<UUID> missingParentItemIds = new LinkedHashSet<>();
        Set<VersionKey> parentKeys = new LinkedHashSet<>();
        for (AttemptItem item : items) {
            VersionKey key = new VersionKey(item.getQuestionId(), item.getQuestionVersionNo());
            UUID parentItemId = item.getParentItemId();
            if (!map.containsKey(key) && parentItemId != null) {
                AttemptItem parent = itemsById.get(parentItemId);
                if (parent == null) {
                    parent = parentsById.get(parentItemId);
                }
                if (parent != null) {
                    parentKeys.add(
                            new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
                } else {
                    missingParentItemIds.add(parentItemId);
                }
            }
        }
        if (!missingParentItemIds.isEmpty()) {
            for (AttemptItem parent : attemptItemRepository.findAllById(missingParentItemIds)) {
                parentKeys.add(
                        new VersionKey(parent.getQuestionId(), parent.getQuestionVersionNo()));
            }
        }
        if (!parentKeys.isEmpty()) {
            loadVersionsInto(parentKeys, map);
        }
        return map;
    }

    private void loadVersionsInto(Set<VersionKey> keys, Map<VersionKey, JsonNode> map) {
        for (Version version : questionSourcePort.loadVersions(List.copyOf(keys))) {
            map.put(version.key(), version.snapshot());
            JsonNode children = version.snapshot().path("body").path("children");
            if (children.isArray()) {
                for (JsonNode child : children) {
                    String idText = child.path("id").asText(null);
                    if (idText != null && !idText.isBlank()) {
                        try {
                            map.putIfAbsent(
                                    new VersionKey(
                                            UUID.fromString(idText.trim()),
                                            version.key().versionNo()),
                                    child);
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                }
            }
        }
    }

    private void recordSaveRejected(
            UUID attemptId,
            UUID sessionId,
            UUID partId,
            Instant at,
            UUID itemId,
            long seq,
            String reason) {
        // AC-18 / LT §4: never write answer content on attempt_event, strictly metadata/itemId+seq+reason.
        Map<String, Object> data = new LinkedHashMap<>();
        if (itemId != null) {
            data.put("itemId", itemId.toString());
        }
        data.put("seq", seq);
        data.put("reason", reason);
        attemptEventRepository.save(
                new AttemptEvent(
                        Ids.newId(),
                        attemptId,
                        AttemptEventType.SAVE_REJECTED,
                        sessionId,
                        partId,
                        at,
                        data));
    }

    private static String resolveClosedReason(Attempt attempt, AttemptPart part, Instant now) {
        if (attempt.getState() != AttemptState.IN_PROGRESS) {
            return attempt.getEndReason() == EndReason.TIME_UP
                    ? REASON_TIME_UP
                    : REASON_PART_CLOSED;
        }
        if (part == null || part.getState() != PartState.OPEN) {
            return part != null
                            && part.getState() == PartState.CLOSED
                            && part.getCloseReason() == PartCloseReason.TIME_UP
                    ? REASON_TIME_UP
                    : REASON_PART_CLOSED;
        }
        Instant effectiveDeadline =
                attempt.getTiming() == AttemptTiming.PER_PART
                        ? part.getDeadlineAt()
                        : attempt.getDeadlineAt();
        if (effectiveDeadline != null && !now.isBefore(effectiveDeadline)) {
            return REASON_TIME_UP;
        }
        return null;
    }

    private static Map<UUID, AttemptPart> indexPartsById(List<AttemptPart> parts) {
        Map<UUID, AttemptPart> map = new LinkedHashMap<>();
        for (AttemptPart part : parts) {
            map.put(part.getId(), part);
        }
        return map;
    }
}
