package vn.unicom.thi360.attempt.application.grading;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.api.AssignGradingItemsResponse;
import vn.unicom.thi360.attempt.api.AssignGradingItemsResponse.AssignmentItemResult;
import vn.unicom.thi360.attempt.api.AssignGradingItemsResponse.Outcome;
import vn.unicom.thi360.attempt.api.GraderOptionView;
import vn.unicom.thi360.attempt.api.UpdateGradingDueResponse;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.grading.WorkingDayDeadline;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.GraderCandidate;
import vn.unicom.thi360.identity.spi.GraderDirectory;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

@Service
public class EssayAssignmentService {

    private static final int GRADER_SEARCH_LIMIT = 20;

    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final EssayGradeRepository essayGradeRepository;
    private final EssayAssignmentRepository essayAssignmentRepository;
    private final GraderDirectory graderDirectory;
    private final GradingSettingsService gradingSettingsService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final EntityManager entityManager;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;
    private final AttemptSignals attemptSignals;

    public EssayAssignmentService(
            AttemptRepository attemptRepository,
            AttemptItemRepository attemptItemRepository,
            EssayGradeRepository essayGradeRepository,
            EssayAssignmentRepository essayAssignmentRepository,
            GraderDirectory graderDirectory,
            GradingSettingsService gradingSettingsService,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            EntityManager entityManager,
            PlatformTransactionManager transactionManager,
            Clock clock,
            AttemptSignals attemptSignals) {
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.essayGradeRepository = Objects.requireNonNull(essayGradeRepository);
        this.essayAssignmentRepository = Objects.requireNonNull(essayAssignmentRepository);
        this.graderDirectory = Objects.requireNonNull(graderDirectory);
        this.gradingSettingsService = Objects.requireNonNull(gradingSettingsService);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.entityManager = Objects.requireNonNull(entityManager);
        this.clock = Objects.requireNonNull(clock);
        this.attemptSignals = Objects.requireNonNull(attemptSignals);
        TransactionTemplate tt = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        tt.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tt;
    }

    @Transactional(readOnly = true)
    public List<GraderOptionView> listGraders(String query) {
        List<GraderCandidate> candidates = graderDirectory.search(query, GRADER_SEARCH_LIMIT);
        List<GraderOptionView> result = new ArrayList<>(candidates.size());
        for (GraderCandidate c : candidates) {
            result.add(new GraderOptionView(c.userId(), c.fullName(), c.email()));
        }
        return result;
    }

    public AssignGradingItemsResponse assign(List<UUID> itemIds, UUID assigneeId, Instant dueAt) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        if (assigneeId != null && !graderDirectory.isEligible(assigneeId)) {
            throw new BusinessRuleException("GRADER_NOT_ELIGIBLE", null);
        }

        Set<UUID> uniqueIds = new LinkedHashSet<>(itemIds);
        Map<UUID, Outcome> outcomeByItem = new HashMap<>(uniqueIds.size());
        for (UUID itemId : uniqueIds) {
            Outcome outcome = requiresNewTx.execute(status -> assignSingleInTx(actor, itemId, assigneeId, dueAt));
            outcomeByItem.put(itemId, outcome);
        }

        List<AssignmentItemResult> results = new ArrayList<>(itemIds.size());
        for (UUID itemId : itemIds) {
            results.add(new AssignmentItemResult(itemId, outcomeByItem.get(itemId)));
        }
        return new AssignGradingItemsResponse(results);
    }

    @Transactional
    public UpdateGradingDueResponse changeDue(UUID itemId, Instant dueAt, long expectedVersion) {
        Objects.requireNonNull(dueAt, "dueAt must not be null");
        UUID attemptId = attemptItemRepository.findAttemptIdById(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        Attempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        AttemptItem item = attemptItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        if (!GradingPolicySupport.isEligibleEssayItem(attempt, item)) {
            throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
        }

        Optional<EssayGrade> activeGrade = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId);
        EssayAssignment assignment = essayAssignmentRepository.findByItemIdForUpdate(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        if (!Objects.equals(assignment.getVersion(), expectedVersion)) {
            throw new ConflictException("VERSION_CONFLICT", null);
        }

        Instant oldDueAt = assignment.getDueAt();
        assignment.changeDue(dueAt);
        if (dueAt.equals(oldDueAt)) {
            entityManager.lock(assignment, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
        }
        EssayAssignment saved = essayAssignmentRepository.saveAndFlush(assignment);
        attemptSignals.gradingQueueChanged();

        auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_DUE_CHANGED")
                .target("ATTEMPT_ITEM", itemId.toString(), attempt.getExamName())
                .before(Map.of("dueAt", oldDueAt.toString()))
                .after(Map.of(
                        "attemptId", attempt.getId().toString(),
                        "dueAt", saved.getDueAt().toString()))
                .build());

        Instant now = clock.instant();
        EssayGradeState gradeState = activeGrade.map(EssayGrade::getState).orElse(null);
        boolean overdue = GradingPolicySupport.isOverdue(item.getOutcome(), gradeState, saved.getDueAt(), now);
        return new UpdateGradingDueResponse(saved.getDueAt(), overdue, saved.getVersion());
    }

    private Outcome assignSingleInTx(CurrentUser actor, UUID itemId, UUID assigneeId, Instant dueAt) {
        Optional<UUID> attemptIdOpt = attemptItemRepository.findAttemptIdById(itemId);
        if (attemptIdOpt.isEmpty()) {
            return Outcome.GRADING_ITEM_NOT_FOUND;
        }
        Optional<Attempt> attemptOpt = attemptRepository.findByIdForUpdate(attemptIdOpt.get());
        if (attemptOpt.isEmpty()) {
            return Outcome.GRADING_ITEM_NOT_FOUND;
        }
        Optional<AttemptItem> itemOpt = attemptItemRepository.findByIdForUpdate(itemId);
        if (itemOpt.isEmpty()) {
            return Outcome.GRADING_ITEM_NOT_FOUND;
        }
        Attempt attempt = attemptOpt.get();
        AttemptItem item = itemOpt.get();
        if (!GradingPolicySupport.isEligibleEssayItem(attempt, item)) {
            return Outcome.GRADING_ITEM_NOT_FOUND;
        }

        Optional<EssayGrade> activeGradeOpt = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId);
        if (item.getOutcome() != ItemOutcome.PENDING_REVIEW
                || (activeGradeOpt.isPresent() && activeGradeOpt.get().getState() == EssayGradeState.FINAL)) {
            return Outcome.ESSAY_ALREADY_FINALIZED;
        }

        Instant now = clock.instant();
        Optional<EssayAssignment> existingOpt = essayAssignmentRepository.findByItemIdForUpdate(itemId);
        boolean createdRow = existingOpt.isEmpty();
        EssayAssignment assignment = existingOpt.orElseGet(() -> {
            Instant slaStart = attempt.getFinishedAt() != null ? attempt.getFinishedAt() : now;
            int workingDays = gradingSettingsService.getDefaultWorkingDays();
            Instant defaultDue = WorkingDayDeadline.due(slaStart, workingDays, GradingPolicySupport.VN_ZONE);
            return EssayAssignment.openFirstRound(itemId, slaStart, defaultDue);
        });

        UUID previousAssigneeId = assignment.getAssigneeId();
        Instant previousDueAt = assignment.getDueAt();

        if (assigneeId != null) {
            assignment.assign(assigneeId, actor.id(), now, dueAt);
            essayAssignmentRepository.saveAndFlush(assignment);

            boolean draftTransferred = false;
            if (activeGradeOpt.isPresent()) {
                EssayGrade active = activeGradeOpt.get();
                if (active.getState() == EssayGradeState.DRAFT && !active.getGraderId().equals(assigneeId)) {
                    UUID newGradeId = Ids.newId();
                    EssayGrade transferred = active.transferTo(newGradeId, assigneeId, now);
                    active.markSuperseded(newGradeId, now);
                    essayGradeRepository.saveAndFlush(active);
                    essayGradeRepository.saveAndFlush(transferred);
                    draftTransferred = true;
                }
            }

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("assigneeId", previousAssigneeId != null ? previousAssigneeId.toString() : null);
            before.put("dueAt", previousDueAt != null ? previousDueAt.toString() : null);

            Map<String, Object> after = new LinkedHashMap<>();
            after.put("attemptId", attempt.getId().toString());
            after.put("assigneeId", assigneeId.toString());
            after.put("dueAt", assignment.getDueAt().toString());
            after.put("draftTransferred", draftTransferred);

            auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_ASSIGNED")
                    .target("ATTEMPT_ITEM", itemId.toString(), attempt.getExamName())
                    .before(before)
                    .after(after)
                    .build());
            attemptSignals.gradingQueueChanged();

            return Outcome.ASSIGNED;
        }

        assignment.unassign();
        if (dueAt != null) {
            assignment.changeDue(dueAt);
        }
        essayAssignmentRepository.saveAndFlush(assignment);
        boolean queueChanged = createdRow
                || previousAssigneeId != null
                || !Objects.equals(previousDueAt, assignment.getDueAt());

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("assigneeId", previousAssigneeId != null ? previousAssigneeId.toString() : null);
        before.put("dueAt", previousDueAt != null ? previousDueAt.toString() : null);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("attemptId", attempt.getId().toString());
        after.put("assigneeId", null);
        after.put("dueAt", assignment.getDueAt().toString());

        auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_UNASSIGNED")
                .target("ATTEMPT_ITEM", itemId.toString(), attempt.getExamName())
                .before(before)
                .after(after)
                .build());
        if (queueChanged) {
            attemptSignals.gradingQueueChanged();
        }

        return Outcome.UNASSIGNED;
    }
}
