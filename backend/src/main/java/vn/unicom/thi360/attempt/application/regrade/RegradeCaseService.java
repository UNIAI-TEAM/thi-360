package vn.unicom.thi360.attempt.application.regrade;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.attempt.api.AppealCaseView;
import vn.unicom.thi360.attempt.api.AppealView;
import vn.unicom.thi360.attempt.api.CreateRegradeRequest;
import vn.unicom.thi360.attempt.api.GradingAssigneeRef;
import vn.unicom.thi360.attempt.api.RegradeCaseView;
import vn.unicom.thi360.attempt.api.RegradeCaseView.RegradeCaseItemView;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest;
import vn.unicom.thi360.attempt.api.RegradeDecisionRequest.Decision;
import vn.unicom.thi360.attempt.api.SubmitAppealRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.AttemptSignals;
import vn.unicom.thi360.attempt.application.EssayGradingService;
import vn.unicom.thi360.attempt.application.grading.GradingPolicySupport;
import vn.unicom.thi360.attempt.application.grading.GradingSettingsService;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.RegradeCaseItem;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.attempt.domain.grading.WorkingDayDeadline;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseItemRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseRepository;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.GraderDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

@Service
public class RegradeCaseService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int STAFF_REASON_MIN = 10;
    private static final int APPEAL_REASON_MIN = 20;
    private static final int REASON_MAX = 1000;
    private static final int IDEMPOTENCY_KEY_MAX = 128;

    private static final Set<RegradeState> STAFF_STATES = Set.of(
            RegradeState.PENDING, RegradeState.APPROVED, RegradeState.REJECTED, RegradeState.RESOLVED);
    private static final Set<RegradeState> APPEAL_STATES = Set.of(
            RegradeState.SUBMITTED, RegradeState.APPROVED, RegradeState.REJECTED, RegradeState.RESOLVED);

    private final AttemptRepository attemptRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final EssayGradeRepository essayGradeRepository;
    private final EssayAssignmentRepository essayAssignmentRepository;
    private final RegradeCaseRepository regradeCaseRepository;
    private final RegradeCaseItemRepository regradeCaseItemRepository;
    private final AttemptGradingService attemptGradingService;
    private final GradingSettingsService gradingSettingsService;
    private final AttemptAppealStatusQuery appealStatusQuery;
    private final StudentNotificationWriter studentNotificationWriter;
    private final GraderDirectory graderDirectory;
    private final UserDirectory userDirectory;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final EntityManager entityManager;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final AttemptSignals attemptSignals;

    public RegradeCaseService(
            AttemptRepository attemptRepository,
            AttemptItemRepository attemptItemRepository,
            EssayGradeRepository essayGradeRepository,
            EssayAssignmentRepository essayAssignmentRepository,
            RegradeCaseRepository regradeCaseRepository,
            RegradeCaseItemRepository regradeCaseItemRepository,
            AttemptGradingService attemptGradingService,
            GradingSettingsService gradingSettingsService,
            AttemptAppealStatusQuery appealStatusQuery,
            StudentNotificationWriter studentNotificationWriter,
            GraderDirectory graderDirectory,
            UserDirectory userDirectory,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            EntityManager entityManager,
            NamedParameterJdbcTemplate jdbc,
            Clock clock,
            AttemptSignals attemptSignals) {
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.essayGradeRepository = Objects.requireNonNull(essayGradeRepository);
        this.essayAssignmentRepository = Objects.requireNonNull(essayAssignmentRepository);
        this.regradeCaseRepository = Objects.requireNonNull(regradeCaseRepository);
        this.regradeCaseItemRepository = Objects.requireNonNull(regradeCaseItemRepository);
        this.attemptGradingService = Objects.requireNonNull(attemptGradingService);
        this.gradingSettingsService = Objects.requireNonNull(gradingSettingsService);
        this.appealStatusQuery = Objects.requireNonNull(appealStatusQuery);
        this.studentNotificationWriter = Objects.requireNonNull(studentNotificationWriter);
        this.graderDirectory = Objects.requireNonNull(graderDirectory);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.entityManager = Objects.requireNonNull(entityManager);
        this.jdbc = Objects.requireNonNull(jdbc);
        this.clock = Objects.requireNonNull(clock);
        this.attemptSignals = Objects.requireNonNull(attemptSignals);
    }

    @Transactional
    public RegradeCaseView requestStaff(CreateRegradeRequest request) {
        if (request == null || request.attemptId() == null) {
            throw new BusinessRuleException("REGRADE_ITEM_INVALID", null);
        }
        List<UUID> sortedItemIds = normalizeItemIds(request.itemIds(), "REGRADE_ITEM_INVALID");
        String trimmedReason = validateReason(request.reason(), STAFF_REASON_MIN, REASON_MAX, "REGRADE_REASON_INVALID");

        CurrentUser actor = currentUserProvider.requireCurrentUser();
        Attempt attempt = attemptRepository.findByIdForUpdate(request.attemptId())
                .orElseThrow(() -> new NotFoundException("ATTEMPT_NOT_FOUND", null));

        List<AttemptItem> lockedItems = attemptItemRepository.findByAttemptIdAndIdInOrderByIdAscForUpdate(
                attempt.getId(), sortedItemIds);
        List<UUID> lockedIds = lockedItems.stream().map(AttemptItem::getId).toList();
        Map<UUID, EssayAssignment> assignmentsByItemId = new HashMap<>();
        if (!lockedIds.isEmpty()) {
            for (EssayAssignment assignment : essayAssignmentRepository.findAllByItemIdIn(lockedIds)) {
                assignmentsByItemId.put(assignment.getItemId(), assignment);
            }
        }
        for (AttemptItem item : lockedItems) {
            if (!GradingPolicySupport.accessOf(actor, assignmentsByItemId.get(item.getId())).canRead()) {
                throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
            }
        }

        if (regradeCaseRepository.findOpenByAttemptId(attempt.getId()).isPresent()) {
            throw new ConflictException("REGRADE_ALREADY_OPEN", null);
        }
        if (attempt.getState() != AttemptState.SCORED || attempt.isRegrading()) {
            throw new ConflictException("REGRADE_NOT_ALLOWED", null);
        }
        if (lockedItems.size() != sortedItemIds.size()) {
            throw new BusinessRuleException("REGRADE_ITEM_INVALID", null);
        }

        Map<UUID, EssayGrade> activeGrades = indexActiveGrades(sortedItemIds);
        for (AttemptItem item : lockedItems) {
            requireFinalizedEssayItem(item, activeGrades.get(item.getId()), "REGRADE_ITEM_INVALID");
        }

        Instant now = clock.instant();
        UUID caseId = Ids.newId();
        RegradeCase regradeCase = RegradeCase.openStaffRequest(
                caseId, attempt.getId(), actor.id(), trimmedReason, now);
        RegradeCase savedCase = regradeCaseRepository.saveAndFlush(regradeCase);

        for (AttemptItem item : lockedItems) {
            EssayGrade baseFinal = activeGrades.get(item.getId());
            regradeCaseItemRepository.saveAndFlush(new RegradeCaseItem(caseId, item.getId(), baseFinal.getId()));
        }
        attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        attemptSignals.gradingQueueChanged();

        auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_REOPEN_REQUESTED")
                .target("REGRADE_CASE", caseId.toString(), attempt.getExamName())
                .after(Map.of(
                        "attemptId", attempt.getId().toString(),
                        "caseId", caseId.toString(),
                        "source", RegradeSource.STAFF.name(),
                        "state", RegradeState.PENDING.name(),
                        "itemIds", sortedItemIds.stream().map(UUID::toString).toList()))
                .reason(trimmedReason)
                .build());

        List<RegradeCaseItemView> itemViews = toCaseItemViews(lockedItems, activeGrades);
        GradingAssigneeRef requester = resolveRequesterRef(actor.id());
        return new RegradeCaseView(
                savedCase.getId(),
                shortAttemptCode(attempt.getId()),
                attempt.getExamName(),
                itemViews,
                requester,
                savedCase.getReason(),
                savedCase.getSubmittedAt(),
                savedCase.getState().name(),
                savedCase.getVersion() != null ? savedCase.getVersion() : 0L);
    }

    @Transactional
    public AppealView submitAppeal(
            UUID ownerId, UUID attemptId, SubmitAppealRequest request, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new ValidationException(
                    "IDEMPOTENCY_KEY_REQUIRED",
                    null,
                    List.of(new FieldError("Idempotency-Key", "IDEMPOTENCY_KEY_REQUIRED", "Missing Idempotency-Key")));
        }
        String trimmedKey = idempotencyKey.trim();
        if (trimmedKey.length() > IDEMPOTENCY_KEY_MAX) {
            throw new ValidationException(
                    "VALIDATION_FAILED",
                    null,
                    List.of(new FieldError("Idempotency-Key", "SIZE", "Idempotency-Key exceeds maximum length")));
        }

        Attempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new NotFoundException("ATTEMPT_NOT_FOUND", null));
        if (!attempt.getUserId().equals(ownerId)) {
            throw new NotFoundException("ATTEMPT_NOT_FOUND", null);
        }

        Optional<RegradeCase> replayed =
                regradeCaseRepository.findByAttemptIdAndIdempotencyKey(attemptId, trimmedKey);
        if (replayed.isPresent()) {
            RegradeCase existing = replayed.get();
            return new AppealView(existing.getState().name(), existing.getSubmittedAt());
        }

        if (request == null) {
            throw new BusinessRuleException("APPEAL_ITEM_INVALID", null);
        }
        List<UUID> sortedItemIds = normalizeItemIds(request.itemIds(), "APPEAL_ITEM_INVALID");
        String trimmedReason = validateReason(request.reason(), APPEAL_REASON_MIN, REASON_MAX, "APPEAL_REASON_INVALID");

        if (regradeCaseRepository.findOpenByAttemptId(attemptId).isPresent()) {
            throw new ConflictException("REGRADE_ALREADY_OPEN", null);
        }
        if (attempt.getState() != AttemptState.SCORED || attempt.isRegrading()) {
            throw new ConflictException("REGRADE_NOT_ALLOWED", null);
        }

        List<RegradeCase> existingCases = regradeCaseRepository.findByAttemptIdOrderBySubmittedAtAsc(attemptId);
        Instant firstOfficialAt = appealStatusQuery.findFirstOfficialAt(attemptId);
        AppealWindow window = AppealWindow.of(
                firstOfficialAt,
                existingCases.stream().map(AttemptAppealStatusQuery::toSnapshot).toList());
        Instant now = clock.instant();
        if (window.remaining() <= 0) {
            throw new ConflictException("APPEAL_LIMIT_REACHED", null);
        }
        if (!window.inWindow(now)) {
            throw new BusinessRuleException("APPEAL_WINDOW_CLOSED", null);
        }

        List<AttemptItem> lockedItems = attemptItemRepository.findByAttemptIdAndIdInOrderByIdAscForUpdate(
                attemptId, sortedItemIds);
        if (lockedItems.size() != sortedItemIds.size()) {
            throw new BusinessRuleException("APPEAL_ITEM_INVALID", null);
        }

        Map<UUID, EssayGrade> activeGrades = indexActiveGrades(sortedItemIds);
        for (AttemptItem item : lockedItems) {
            requireFinalizedEssayItem(item, activeGrades.get(item.getId()), "APPEAL_ITEM_INVALID");
        }

        UUID caseId = Ids.newId();
        RegradeCase appeal = RegradeCase.openAppeal(
                caseId, attemptId, ownerId, trimmedReason, now, trimmedKey);
        RegradeCase saved = regradeCaseRepository.saveAndFlush(appeal);

        for (AttemptItem item : lockedItems) {
            EssayGrade baseFinal = activeGrades.get(item.getId());
            regradeCaseItemRepository.saveAndFlush(new RegradeCaseItem(caseId, item.getId(), baseFinal.getId()));
        }
        attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        attemptSignals.gradingQueueChanged();

        auditRecorder.record(AuditEvent.builder("attempt", "APPEAL_SUBMITTED")
                .target("REGRADE_CASE", caseId.toString(), attempt.getExamName())
                .after(Map.of(
                        "attemptId", attemptId.toString(),
                        "caseId", caseId.toString(),
                        "source", RegradeSource.APPEAL.name(),
                        "state", RegradeState.SUBMITTED.name(),
                        "itemIds", sortedItemIds.stream().map(UUID::toString).toList()))
                .reason(trimmedReason)
                .build());

        return new AppealView(saved.getState().name(), saved.getSubmittedAt());
    }

    @Transactional(readOnly = true)
    public PageResponse<RegradeCaseView> listStaffRequests(String state, Integer page, Integer size) {
        RegradeState filterState = parseStateFilter(state, STAFF_STATES);
        CasePage pageData = loadCasePage(RegradeSource.STAFF, filterState, page, size);
        if (pageData.rows().isEmpty()) {
            return new PageResponse<>(List.of(), pageData.page(), pageData.size(), pageData.totalItems(), pageData.totalPages());
        }

        Map<UUID, List<RegradeCaseItemView>> itemsByCase = loadItemViewsByCaseIds(pageData.caseIds());
        Set<UUID> requesterIds = new LinkedHashSet<>();
        for (CaseRow row : pageData.rows()) {
            requesterIds.add(row.requestedBy());
        }
        Map<UUID, UserDetailSummary> usersById = userDirectory.findDetailsByIds(requesterIds);

        List<RegradeCaseView> views = new ArrayList<>(pageData.rows().size());
        for (CaseRow row : pageData.rows()) {
            views.add(new RegradeCaseView(
                    row.id(),
                    shortAttemptCode(row.attemptId()),
                    row.examName(),
                    itemsByCase.getOrDefault(row.id(), List.of()),
                    toAssigneeRef(row.requestedBy(), usersById),
                    row.reason(),
                    row.submittedAt(),
                    row.state(),
                    row.version()));
        }
        return new PageResponse<>(views, pageData.page(), pageData.size(), pageData.totalItems(), pageData.totalPages());
    }

    @Transactional(readOnly = true)
    public PageResponse<AppealCaseView> listAppeals(String state, Integer page, Integer size) {
        RegradeState filterState = parseStateFilter(state, APPEAL_STATES);
        CasePage pageData = loadCasePage(RegradeSource.APPEAL, filterState, page, size);
        if (pageData.rows().isEmpty()) {
            return new PageResponse<>(List.of(), pageData.page(), pageData.size(), pageData.totalItems(), pageData.totalPages());
        }

        Map<UUID, List<RegradeCaseItemView>> itemsByCase = loadItemViewsByCaseIds(pageData.caseIds());
        List<AppealCaseView> views = new ArrayList<>(pageData.rows().size());
        for (CaseRow row : pageData.rows()) {
            views.add(new AppealCaseView(
                    row.id(),
                    shortAttemptCode(row.attemptId()),
                    row.examName(),
                    itemsByCase.getOrDefault(row.id(), List.of()),
                    row.reason(),
                    row.submittedAt(),
                    row.state(),
                    row.version()));
        }
        return new PageResponse<>(views, pageData.page(), pageData.size(), pageData.totalItems(), pageData.totalPages());
    }

    @Transactional
    public RegradeCaseView decideStaff(UUID caseId, RegradeDecisionRequest request) {
        DecidedCase decided = decideInternal(caseId, RegradeSource.STAFF, request);
        GradingAssigneeRef requester = resolveRequesterRef(decided.regradeCase().getRequestedBy());
        return new RegradeCaseView(
                decided.regradeCase().getId(),
                shortAttemptCode(decided.attempt().getId()),
                decided.attempt().getExamName(),
                decided.itemViews(),
                requester,
                decided.regradeCase().getReason(),
                decided.regradeCase().getSubmittedAt(),
                decided.regradeCase().getState().name(),
                decided.regradeCase().getVersion() != null ? decided.regradeCase().getVersion() : 0L);
    }

    @Transactional
    public AppealCaseView decideAppeal(UUID caseId, RegradeDecisionRequest request) {
        DecidedCase decided = decideInternal(caseId, RegradeSource.APPEAL, request);
        return new AppealCaseView(
                decided.regradeCase().getId(),
                shortAttemptCode(decided.attempt().getId()),
                decided.attempt().getExamName(),
                decided.itemViews(),
                decided.regradeCase().getReason(),
                decided.regradeCase().getSubmittedAt(),
                decided.regradeCase().getState().name(),
                decided.regradeCase().getVersion() != null ? decided.regradeCase().getVersion() : 0L);
    }

    private record CaseHeader(UUID attemptId, RegradeSource source) {}

    private record DecidedCase(
            Attempt attempt, RegradeCase regradeCase, List<RegradeCaseItemView> itemViews) {}

    private DecidedCase decideInternal(
            UUID caseId, RegradeSource expectedSource, RegradeDecisionRequest request) {
        if (request == null || request.decision() == null || request.version() == null) {
            throw new ValidationException(
                    "VALIDATION_FAILED",
                    null,
                    List.of(new FieldError("decision", "NOT_NULL", "decision and version are required")));
        }

        CaseHeader header = lookupCaseHeader(caseId)
                .orElseThrow(() -> new NotFoundException("REGRADE_CASE_NOT_FOUND", null));
        if (header.source() != expectedSource) {
            throw new NotFoundException("REGRADE_CASE_NOT_FOUND", null);
        }

        String rejectReason = null;
        if (request.decision() == Decision.APPROVE) {
            if (request.regraderId() == null || !graderDirectory.isEligible(request.regraderId())) {
                throw new BusinessRuleException("GRADER_NOT_ELIGIBLE", null);
            }
        } else {
            if (request.reason() == null
                    || request.reason().trim().isEmpty()
                    || request.reason().trim().length() > REASON_MAX) {
                throw new BusinessRuleException("REGRADE_REASON_INVALID", null);
            }
            rejectReason = request.reason().trim();
        }

        // B3 lock order: attempt -> attempt_item (id asc) -> essay_grade -> essay_assignment -> regrade_case
        Attempt attempt = attemptRepository.findByIdForUpdate(header.attemptId())
                .orElseThrow(() -> new NotFoundException("REGRADE_CASE_NOT_FOUND", null));

        List<RegradeCaseItem> caseItems = regradeCaseItemRepository.findByCaseIdOrderByItemIdAsc(caseId);
        List<UUID> itemIds = caseItems.stream().map(RegradeCaseItem::getItemId).toList();
        List<AttemptItem> lockedItems = itemIds.isEmpty()
                ? List.of()
                : attemptItemRepository.findByAttemptIdAndIdInOrderByIdAscForUpdate(attempt.getId(), itemIds);
        Map<UUID, AttemptItem> itemsById = new HashMap<>(lockedItems.size());
        for (AttemptItem item : lockedItems) {
            itemsById.put(item.getId(), item);
        }

        Map<UUID, EssayGrade> activeGrades = indexActiveGrades(itemIds);
        Map<UUID, EssayAssignment> lockedAssignments = new HashMap<>(itemIds.size());
        for (UUID itemId : itemIds) {
            essayAssignmentRepository.findByItemIdForUpdate(itemId)
                    .ifPresent(a -> lockedAssignments.put(itemId, a));
        }

        RegradeCase regradeCase = entityManager.find(RegradeCase.class, caseId, LockModeType.PESSIMISTIC_WRITE);
        if (regradeCase == null || regradeCase.getSource() != expectedSource) {
            throw new NotFoundException("REGRADE_CASE_NOT_FOUND", null);
        }

        if (!Objects.equals(regradeCase.getVersion(), request.version())) {
            throw new ConflictException("VERSION_CONFLICT", null);
        }
        RegradeState expectedOpenState =
                expectedSource == RegradeSource.STAFF ? RegradeState.PENDING : RegradeState.SUBMITTED;
        if (regradeCase.getState() != expectedOpenState) {
            throw new ConflictException("VERSION_CONFLICT", null);
        }

        CurrentUser actor = currentUserProvider.requireCurrentUser();
        boolean isSelf = actor.id().equals(regradeCase.getRequestedBy());
        boolean platformAdmin = GradingPolicySupport.toActor(actor).platformAdmin();
        if (isSelf && !platformAdmin) {
            throw new ConflictException("REOPEN_SELF_APPROVAL", null);
        }
        boolean selfApproved = isSelf && platformAdmin;

        Instant now = clock.instant();
        if (request.decision() == Decision.REJECT) {
            regradeCase.reject(actor.id(), selfApproved, rejectReason, now);
            RegradeCase saved = regradeCaseRepository.saveAndFlush(regradeCase);
            attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
            attemptSignals.gradingQueueChanged();

            if (expectedSource == RegradeSource.APPEAL) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("examName", attempt.getExamName());
                payload.put("rejectReason", rejectReason);
                studentNotificationWriter.record(
                        attempt.getUserId(),
                        StudentNotificationWriter.Kind.APPEAL_REJECTED,
                        "APPEAL_REJECTED:" + saved.getId(),
                        attempt.getId(),
                        payload);
            }

            Map<String, Object> after = new LinkedHashMap<>();
            after.put("attemptId", attempt.getId().toString());
            after.put("caseId", saved.getId().toString());
            after.put("state", RegradeState.REJECTED.name());
            after.put("selfApproved", selfApproved);
            auditRecorder.record(AuditEvent.builder(
                            "attempt",
                            expectedSource == RegradeSource.STAFF
                                    ? "ESSAY_REOPEN_REJECTED"
                                    : "APPEAL_REJECTED")
                    .target("REGRADE_CASE", saved.getId().toString(), attempt.getExamName())
                    .after(after)
                    .reason(rejectReason)
                    .build());

            List<RegradeCaseItemView> itemViews = loadItemViewsByCaseIds(List.of(saved.getId()))
                    .getOrDefault(saved.getId(), List.of());
            return new DecidedCase(attempt, saved, itemViews);
        }

        // APPROVE path: verify attempt state and EVERY item basis before any mutation
        if (attempt.getState() != AttemptState.SCORED || attempt.isRegrading()) {
            throw new ConflictException("REGRADE_NOT_ALLOWED", null);
        }
        if (caseItems.isEmpty() || lockedItems.size() != caseItems.size()) {
            throw new ConflictException("REGRADE_BASIS_CHANGED", null);
        }
        for (RegradeCaseItem rci : caseItems) {
            AttemptItem item = itemsById.get(rci.getItemId());
            EssayGrade active = activeGrades.get(rci.getItemId());
            if (item == null
                    || active == null
                    || active.getState() != EssayGradeState.FINAL
                    || !active.getId().equals(rci.getBaseFinalId())
                    || item.getQuestionType() != QuestionType.ESSAY
                    || !item.isInScope()
                    || item.getOutcome() == ItemOutcome.BLANK
                    || item.getOutcome() == ItemOutcome.PENDING_REVIEW) {
                throw new ConflictException("REGRADE_BASIS_CHANGED", null);
            }
        }

        UUID regraderId = request.regraderId();
        GradingRound nextRound = expectedSource == RegradeSource.APPEAL
                ? GradingRound.APPEAL
                : GradingRound.STAFF_REGRADE;
        int workingDays = gradingSettingsService.getDefaultWorkingDays();
        Instant dueAt = WorkingDayDeadline.due(now, workingDays, GradingPolicySupport.VN_ZONE);

        regradeCase.approve(actor.id(), selfApproved, regraderId, now);
        RegradeCase savedCase = regradeCaseRepository.saveAndFlush(regradeCase);

        List<Integer> appealItemNumbers = new ArrayList<>(caseItems.size());
        for (RegradeCaseItem rci : caseItems) {
            AttemptItem item = itemsById.get(rci.getItemId());
            EssayGrade baseFinal = activeGrades.get(rci.getItemId());
            UUID newDraftId = Ids.newId();
            UUID oldGradeId = baseFinal.getId();
            BigDecimal oldPoints = baseFinal.getPoints();

            baseFinal.markSuperseded(newDraftId, now);
            essayGradeRepository.saveAndFlush(baseFinal);

            EssayGrade reopenedDraft = EssayGrade.reopenFrom(
                    newDraftId,
                    item.getId(),
                    regraderId,
                    item.getQuestionVersionNo(),
                    baseFinal,
                    savedCase.getReason(),
                    now);
            essayGradeRepository.saveAndFlush(reopenedDraft);

            rci.attachNewDraft(newDraftId);
            regradeCaseItemRepository.saveAndFlush(rci);

            EssayAssignment assignment = lockedAssignments.get(item.getId());
            if (assignment != null) {
                assignment.replaceRound(nextRound, savedCase.getId(), regraderId, actor.id(), now, now, dueAt);
                essayAssignmentRepository.saveAndFlush(assignment);
            } else {
                EssayAssignment created = EssayAssignment.openRegradeRound(
                        item.getId(), nextRound, savedCase.getId(), regraderId, actor.id(), now, now, dueAt);
                essayAssignmentRepository.saveAndFlush(created);
            }

            item.reopenManualEssay(EssayGradingService.detailKeepingWordCount(item));
            attemptItemRepository.saveAndFlush(item);

            if (item.getDisplayNo() != null) {
                appealItemNumbers.add(item.getDisplayNo());
            }

            Map<String, Object> beforeItem = new LinkedHashMap<>();
            beforeItem.put("essayGradeId", oldGradeId.toString());
            beforeItem.put("points", oldPoints);
            beforeItem.put("state", EssayGradeState.FINAL.name());

            Map<String, Object> afterItem = new LinkedHashMap<>();
            afterItem.put("attemptId", attempt.getId().toString());
            afterItem.put("caseId", savedCase.getId().toString());
            afterItem.put("essayGradeId", newDraftId.toString());
            afterItem.put("regraderId", regraderId.toString());
            afterItem.put("round", nextRound.name());
            afterItem.put("dueAt", dueAt.toString());

            auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_REOPENED")
                    .target("ATTEMPT_ITEM", item.getId().toString(), attempt.getExamName())
                    .before(beforeItem)
                    .after(afterItem)
                    .reason(savedCase.getReason())
                    .build());
        }

        attempt.reopenForRegrading(now);
        attemptGradingService.reaggregateLockedAttempt(attempt, now);
        attemptSignals.gradingQueueChanged();

        if (expectedSource == RegradeSource.APPEAL) {
            appealItemNumbers.sort(Integer::compareTo);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("examName", attempt.getExamName());
            payload.put("itemNumbers", appealItemNumbers);
            studentNotificationWriter.record(
                    attempt.getUserId(),
                    StudentNotificationWriter.Kind.APPEAL_APPROVED,
                    "APPEAL_APPROVED:" + savedCase.getId(),
                    attempt.getId(),
                    payload);
        }

        Map<String, Object> afterCase = new LinkedHashMap<>();
        afterCase.put("attemptId", attempt.getId().toString());
        afterCase.put("caseId", savedCase.getId().toString());
        afterCase.put("state", RegradeState.APPROVED.name());
        afterCase.put("regraderId", regraderId.toString());
        afterCase.put("dueAt", dueAt.toString());
        afterCase.put("selfApproved", selfApproved);
        afterCase.put("itemIds", itemIds.stream().map(UUID::toString).toList());

        auditRecorder.record(AuditEvent.builder(
                        "attempt",
                        expectedSource == RegradeSource.STAFF
                                ? "ESSAY_REOPEN_APPROVED"
                                : "APPEAL_APPROVED")
                .target("REGRADE_CASE", savedCase.getId().toString(), attempt.getExamName())
                .after(afterCase)
                .build());

        List<RegradeCaseItemView> itemViews = toCaseItemViews(lockedItems, activeGrades);
        return new DecidedCase(attempt, savedCase, itemViews);
    }

    private Optional<CaseHeader> lookupCaseHeader(UUID caseId) {
        List<CaseHeader> rows = jdbc.query(
                "SELECT attempt_id, source FROM attempt.regrade_case WHERE id = :id",
                new MapSqlParameterSource("id", caseId),
                (rs, rowNum) -> new CaseHeader(
                        rs.getObject("attempt_id", UUID.class),
                        RegradeSource.valueOf(rs.getString("source"))));
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    private record CaseRow(
            UUID id,
            UUID attemptId,
            String examName,
            UUID requestedBy,
            String reason,
            Instant submittedAt,
            String state,
            long version) {}

    private record CasePage(
            List<CaseRow> rows, int page, int size, long totalItems, int totalPages) {
        List<UUID> caseIds() {
            return rows.stream().map(CaseRow::id).toList();
        }
    }

    private CasePage loadCasePage(RegradeSource source, RegradeState filterState, Integer page, Integer size) {
        int safePage = page == null || page < 0 ? 0 : page;
        int safeSize = size == null ? DEFAULT_PAGE_SIZE : Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        MapSqlParameterSource params = new MapSqlParameterSource("source", source.name());
        StringBuilder where = new StringBuilder("rc.source = :source");
        if (filterState != null) {
            params.addValue("state", filterState.name());
            where.append(" AND rc.state = :state");
        }

        Long totalObj = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.regrade_case rc WHERE " + where, params, Long.class);
        long totalItems = totalObj == null ? 0L : totalObj;
        if (totalItems == 0L) {
            return new CasePage(List.of(), safePage, safeSize, 0L, 0);
        }

        params.addValue("limit", safeSize);
        params.addValue("offset", (long) safePage * safeSize);

        List<CaseRow> rows = jdbc.query(
                """
                SELECT rc.id,
                       rc.attempt_id,
                       a.exam_name,
                       rc.requested_by,
                       rc.reason,
                       rc.submitted_at,
                       rc.state,
                       rc.version
                FROM attempt.regrade_case rc
                JOIN attempt.attempt a ON a.id = rc.attempt_id
                WHERE
                """ + " " + where + "\nORDER BY rc.submitted_at ASC, rc.id ASC\nLIMIT :limit OFFSET :offset",
                params,
                (rs, rowNum) -> {
                    Timestamp submittedTs = rs.getTimestamp("submitted_at");
                    return new CaseRow(
                            rs.getObject("id", UUID.class),
                            rs.getObject("attempt_id", UUID.class),
                            rs.getString("exam_name"),
                            rs.getObject("requested_by", UUID.class),
                            rs.getString("reason"),
                            submittedTs != null ? submittedTs.toInstant() : null,
                            rs.getString("state"),
                            rs.getLong("version"));
                });
        int totalPages = (int) ((totalItems + safeSize - 1) / safeSize);
        return new CasePage(rows, safePage, safeSize, totalItems, totalPages);
    }

    private Map<UUID, List<RegradeCaseItemView>> loadItemViewsByCaseIds(List<UUID> caseIds) {
        if (caseIds == null || caseIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<RegradeCaseItemView>> byCase = new LinkedHashMap<>();
        jdbc.query(
                """
                SELECT rci.case_id,
                       rci.item_id,
                       ai.display_no,
                       bg.points
                FROM attempt.regrade_case_item rci
                JOIN attempt.attempt_item ai ON ai.id = rci.item_id
                JOIN attempt.essay_grade bg ON bg.id = rci.base_final_id
                WHERE rci.case_id IN (:caseIds)
                ORDER BY ai.display_no ASC NULLS LAST, rci.item_id ASC
                """,
                new MapSqlParameterSource("caseIds", caseIds),
                rs -> {
                    UUID cid = rs.getObject("case_id", UUID.class);
                    UUID itemId = rs.getObject("item_id", UUID.class);
                    Integer displayNo = rs.getObject("display_no", Integer.class);
                    BigDecimal points = rs.getBigDecimal("points");
                    byCase.computeIfAbsent(cid, ignored -> new ArrayList<>())
                            .add(new RegradeCaseItemView(itemId, displayNo, points));
                });
        return byCase;
    }

    private Map<UUID, EssayGrade> indexActiveGrades(List<UUID> itemIds) {
        if (itemIds == null || itemIds.isEmpty()) {
            return Map.of();
        }
        List<EssayGrade> active = essayGradeRepository.findActiveByAttemptItemIdIn(itemIds);
        Map<UUID, EssayGrade> map = new HashMap<>(active.size());
        for (EssayGrade g : active) {
            map.put(g.getAttemptItemId(), g);
        }
        return map;
    }

    private static List<RegradeCaseItemView> toCaseItemViews(
            List<AttemptItem> items, Map<UUID, EssayGrade> baseGrades) {
        return items.stream()
                .sorted(Comparator.comparing(
                                AttemptItem::getDisplayNo, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(AttemptItem::getId))
                .map(i -> {
                    EssayGrade base = baseGrades.get(i.getId());
                    return new RegradeCaseItemView(
                            i.getId(), i.getDisplayNo(), base != null ? base.getPoints() : null);
                })
                .toList();
    }

    private GradingAssigneeRef resolveRequesterRef(UUID userId) {
        Map<UUID, UserDetailSummary> details = userDirectory.findDetailsByIds(List.of(userId));
        return toAssigneeRef(userId, details);
    }

    private static GradingAssigneeRef toAssigneeRef(UUID userId, Map<UUID, UserDetailSummary> detailsById) {
        UserDetailSummary detail = detailsById.get(userId);
        if (detail == null) {
            return new GradingAssigneeRef("", "");
        }
        String fullName = (detail.fullName() != null && !detail.fullName().isBlank())
                ? detail.fullName()
                : detail.username();
        return new GradingAssigneeRef(fullName, detail.email());
    }

    private static List<UUID> normalizeItemIds(List<UUID> rawIds, String errorCode) {
        if (rawIds == null || rawIds.isEmpty()) {
            throw new BusinessRuleException(errorCode, null);
        }
        Set<UUID> unique = new LinkedHashSet<>(rawIds.size());
        for (UUID id : rawIds) {
            if (id == null) {
                throw new BusinessRuleException(errorCode, null);
            }
            unique.add(id);
        }
        List<UUID> sorted = new ArrayList<>(unique);
        sorted.sort(UUID::compareTo);
        return sorted;
    }

    private static String validateReason(String raw, int min, int max, String errorCode) {
        if (raw == null) {
            throw new BusinessRuleException(errorCode, null);
        }
        String trimmed = raw.trim();
        if (trimmed.length() < min || trimmed.length() > max) {
            throw new BusinessRuleException(errorCode, null);
        }
        return trimmed;
    }

    private static void requireFinalizedEssayItem(AttemptItem item, EssayGrade active, String errorCode) {
        if (item.getQuestionType() != QuestionType.ESSAY
                || !item.isInScope()
                || item.getOutcome() == null
                || item.getOutcome() == ItemOutcome.BLANK
                || item.getOutcome() == ItemOutcome.PENDING_REVIEW
                || active == null
                || active.getState() != EssayGradeState.FINAL) {
            throw new BusinessRuleException(errorCode, null);
        }
    }

    private static RegradeState parseStateFilter(String raw, Set<RegradeState> allowed) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            RegradeState parsed = RegradeState.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            if (!allowed.contains(parsed)) {
                throw new BusinessRuleException("INVALID_REGRADE_STATE", null);
            }
            return parsed;
        } catch (IllegalArgumentException ex) {
            throw new BusinessRuleException("INVALID_REGRADE_STATE", null);
        }
    }

    public static String shortAttemptCode(UUID attemptId) {
        return attemptId.toString().substring(0, 8).toUpperCase(Locale.ROOT);
    }
}
