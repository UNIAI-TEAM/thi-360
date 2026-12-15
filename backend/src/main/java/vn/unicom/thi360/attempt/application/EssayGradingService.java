package vn.unicom.thi360.attempt.application;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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
import vn.unicom.thi360.attempt.api.EssayCriterionInput;
import vn.unicom.thi360.attempt.api.EssayCriterionScoreView;
import vn.unicom.thi360.attempt.api.EssayGradeView;
import vn.unicom.thi360.attempt.api.FinalizeEssayRequest;
import vn.unicom.thi360.attempt.api.FinalizeEssayResponse;
import vn.unicom.thi360.attempt.api.GradingAssigneeRef;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.AiDraftCriterionView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.AiDraftView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.AssignmentView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.RegradeStatusView;
import vn.unicom.thi360.attempt.api.GradingItemDetailResponse.RubricCriterionView;
import vn.unicom.thi360.attempt.api.GradingQueueCountsResponse;
import vn.unicom.thi360.attempt.api.GradingQueueItemView;
import vn.unicom.thi360.attempt.api.GradingQueueItemView.QueueAiSummary;
import vn.unicom.thi360.attempt.api.GradingQueueState;
import vn.unicom.thi360.attempt.api.SaveEssayDraftRequest;
import vn.unicom.thi360.attempt.application.AttemptDateFilter.DateBound;
import vn.unicom.thi360.attempt.application.grading.GradingPolicySupport;
import vn.unicom.thi360.attempt.application.grading.GradingSettingsService;
import vn.unicom.thi360.attempt.application.regrade.AttemptAppealStatusQuery;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptEvent;
import vn.unicom.thi360.attempt.domain.AttemptEventType;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayCriterionScore;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.EssayGradeState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.RegradeCaseItem;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;
import vn.unicom.thi360.attempt.domain.grading.EssayCriteriaRules;
import vn.unicom.thi360.attempt.domain.grading.ExactRational;
import vn.unicom.thi360.attempt.domain.grading.GradingAccessPolicy;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.attempt.domain.grading.ItemAccess;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.attempt.domain.grading.RubricScale;
import vn.unicom.thi360.attempt.domain.grading.WorkingDayDeadline;
import vn.unicom.thi360.attempt.infrastructure.AttemptEventRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptItemRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptPartRepository;
import vn.unicom.thi360.attempt.infrastructure.AttemptRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseItemRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseRepository;
import vn.unicom.thi360.attempt.notification.StudentNotificationWriter;
import vn.unicom.thi360.attempt.spi.AiAvailabilityPort;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.identity.spi.UserDirectory.UserSummary;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.Version;
import vn.unicom.thi360.questionbank.spi.QuestionSourcePort.VersionKey;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

/**
 * Anonymous manual essay grading queue, claim/takeover (30-minute idle threshold), draft saving,
 * and finalization workflows (LT §9.2, F17, BS §11, AC-1..AC-11, AC-22).
 */
@Service
public class EssayGradingService {

    public static final Duration IDLE_TIMEOUT = Duration.ofMinutes(30);
    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;

    private static final String BASE_ELIGIBLE_PREDICATES = """
            i.question_type = 'ESSAY'
            AND i.in_scope = true
            AND i.outcome IS NOT NULL
            AND i.outcome <> 'BLANK'
            AND a.state IN ('PENDING_REVIEW', 'SCORED')
            """;

    private static final String DONE_PREDICATE =
            "(i.outcome <> 'PENDING_REVIEW' AND g.id IS NOT NULL AND g.state = 'FINAL')";
    private static final String IN_PROGRESS_PREDICATE =
            "(i.outcome = 'PENDING_REVIEW' AND g.id IS NOT NULL AND g.state = 'DRAFT' AND g.last_activity_at >= :idleCutoff)";
    private static final String WAITING_PREDICATE =
            "(i.outcome = 'PENDING_REVIEW' AND (g.id IS NULL OR (g.state = 'DRAFT' AND g.last_activity_at < :idleCutoff)))";
    private static final String OVERDUE_PREDICATE =
            "(i.outcome = 'PENDING_REVIEW' AND (g.id IS NULL OR g.state <> 'FINAL') AND ea.due_at IS NOT NULL AND ea.due_at < :now)";

    private final AttemptRepository attemptRepository;
    private final AttemptPartRepository attemptPartRepository;
    private final AttemptItemRepository attemptItemRepository;
    private final AttemptEventRepository attemptEventRepository;
    private final EssayGradeRepository essayGradeRepository;
    private final EssayAssignmentRepository essayAssignmentRepository;
    private final EssayAiDraftRepository essayAiDraftRepository;
    private final RegradeCaseRepository regradeCaseRepository;
    private final RegradeCaseItemRepository regradeCaseItemRepository;
    private final AttemptAppealStatusQuery appealStatusQuery;
    private final AttemptGradingService attemptGradingService;
    private final GradingSettingsService gradingSettingsService;
    private final StudentNotificationWriter studentNotificationWriter;
    private final ExamAiSettingsPort examAiSettingsPort;
    private final AiAvailabilityPort aiAvailabilityPort;
    private final QuestionSourcePort questionSourcePort;
    private final UserDirectory userDirectory;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final AttemptSignals attemptSignals;

    private record QueueRow(
            UUID itemId,
            UUID attemptId,
            UUID examId,
            String examName,
            String examKindCode,
            String partCode,
            String partName,
            Integer displayNo,
            BigDecimal pointsMax,
            Instant submittedAt,
            boolean regrading,
            String outcome,
            BigDecimal earnedPoints,
            UUID graderId,
            String gradeState,
            Instant claimedAt,
            Instant lastActivityAt,
            Instant finalizedAt,
            UUID assigneeId,
            Instant dueAt,
            String aiState,
            BigDecimal aiPoints,
            String aiConfidence) {}

    public EssayGradingService(
            AttemptRepository attemptRepository,
            AttemptPartRepository attemptPartRepository,
            AttemptItemRepository attemptItemRepository,
            AttemptEventRepository attemptEventRepository,
            EssayGradeRepository essayGradeRepository,
            EssayAssignmentRepository essayAssignmentRepository,
            EssayAiDraftRepository essayAiDraftRepository,
            RegradeCaseRepository regradeCaseRepository,
            RegradeCaseItemRepository regradeCaseItemRepository,
            AttemptAppealStatusQuery appealStatusQuery,
            AttemptGradingService attemptGradingService,
            GradingSettingsService gradingSettingsService,
            StudentNotificationWriter studentNotificationWriter,
            ExamAiSettingsPort examAiSettingsPort,
            AiAvailabilityPort aiAvailabilityPort,
            QuestionSourcePort questionSourcePort,
            UserDirectory userDirectory,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            NamedParameterJdbcTemplate jdbc,
            Clock clock,
            AttemptSignals attemptSignals) {
        this.attemptRepository = Objects.requireNonNull(attemptRepository);
        this.attemptPartRepository = Objects.requireNonNull(attemptPartRepository);
        this.attemptItemRepository = Objects.requireNonNull(attemptItemRepository);
        this.attemptEventRepository = Objects.requireNonNull(attemptEventRepository);
        this.essayGradeRepository = Objects.requireNonNull(essayGradeRepository);
        this.essayAssignmentRepository = Objects.requireNonNull(essayAssignmentRepository);
        this.essayAiDraftRepository = Objects.requireNonNull(essayAiDraftRepository);
        this.regradeCaseRepository = Objects.requireNonNull(regradeCaseRepository);
        this.regradeCaseItemRepository = Objects.requireNonNull(regradeCaseItemRepository);
        this.appealStatusQuery = Objects.requireNonNull(appealStatusQuery);
        this.attemptGradingService = Objects.requireNonNull(attemptGradingService);
        this.gradingSettingsService = Objects.requireNonNull(gradingSettingsService);
        this.studentNotificationWriter = Objects.requireNonNull(studentNotificationWriter);
        this.examAiSettingsPort = Objects.requireNonNull(examAiSettingsPort);
        this.aiAvailabilityPort = Objects.requireNonNull(aiAvailabilityPort);
        this.questionSourcePort = Objects.requireNonNull(questionSourcePort);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.jdbc = Objects.requireNonNull(jdbc);
        this.clock = Objects.requireNonNull(clock);
        this.attemptSignals = Objects.requireNonNull(attemptSignals);
    }

    @Transactional(readOnly = true)
    public PageResponse<GradingQueueItemView> listItems(
            GradingQueueState state,
            String exam,
            String kind,
            String from,
            String to,
            String assignee,
            Boolean overdue,
            String ai,
            UUID attemptId,
            String sort,
            Integer page,
            Integer size) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        GradingAccessPolicy.Actor policyActor = GradingPolicySupport.toActor(actor);

        DateBound fromBound = AttemptDateFilter.parseBound(from, true);
        DateBound toBound = AttemptDateFilter.parseBound(to, false);

        int safePage = page == null || page < 0 ? 0 : page;
        int safeSize = size == null ? DEFAULT_PAGE_SIZE : Math.min(Math.max(1, size), MAX_PAGE_SIZE);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);

        MapSqlParameterSource params = new MapSqlParameterSource();
        String whereClause = buildFilterWhereClause(
                policyActor, state, exam, kind, fromBound, toBound, assignee, overdue, ai, attemptId, now, idleCutoff, params);

        String countSql = """
                SELECT COUNT(*)
                FROM attempt.attempt_item i
                JOIN attempt.attempt a ON a.id = i.attempt_id
                LEFT JOIN attempt.essay_grade g ON g.attempt_item_id = i.id AND g.superseded_by IS NULL
                LEFT JOIN attempt.essay_assignment ea ON ea.item_id = i.id
                LEFT JOIN attempt.essay_ai_draft aid ON aid.item_id = i.id
                WHERE
                """ + " " + whereClause;

        Long totalObj = jdbc.queryForObject(countSql, params, Long.class);
        long totalItems = totalObj == null ? 0L : totalObj;
        if (totalItems == 0L) {
            return new PageResponse<>(List.of(), safePage, safeSize, 0L, 0);
        }

        String orderBy = "due".equalsIgnoreCase(sort == null ? null : sort.trim())
                ? "ORDER BY ea.due_at ASC NULLS LAST, a.finished_at ASC NULLS LAST, p.ord ASC, i.ord ASC, i.id ASC"
                : "ORDER BY a.finished_at ASC NULLS LAST, p.ord ASC, i.ord ASC, i.id ASC";

        params.addValue("limit", safeSize);
        params.addValue("offset", (long) safePage * safeSize);

        String dataSql = """
                SELECT i.id AS item_id,
                       i.attempt_id,
                       a.exam_id,
                       a.exam_name,
                       a.exam_kind_code,
                       p.part_code,
                       p.part_name,
                       i.display_no,
                       i.points_max,
                       a.finished_at AS submitted_at,
                       a.regrading,
                       i.outcome,
                       i.earned_points,
                       g.grader_id,
                       g.state AS grade_state,
                       g.claimed_at,
                       g.last_activity_at,
                       g.finalized_at,
                       ea.assignee_id,
                       ea.due_at,
                       aid.state AS ai_state,
                       (aid.draft->>'points')::numeric AS ai_points,
                       aid.draft->>'confidence' AS ai_confidence
                FROM attempt.attempt_item i
                JOIN attempt.attempt a ON a.id = i.attempt_id
                JOIN attempt.attempt_part p ON p.id = i.part_id
                LEFT JOIN attempt.essay_grade g ON g.attempt_item_id = i.id AND g.superseded_by IS NULL
                LEFT JOIN attempt.essay_assignment ea ON ea.item_id = i.id
                LEFT JOIN attempt.essay_ai_draft aid ON aid.item_id = i.id
                WHERE
                """ + " " + whereClause + "\n" + orderBy + "\nLIMIT :limit OFFSET :offset";

        List<QueueRow> rows = jdbc.query(dataSql, params, (rs, rowNum) -> mapQueueRow(rs));
        Set<UUID> graderIds = new LinkedHashSet<>();
        Set<UUID> assigneeIds = new LinkedHashSet<>();
        for (QueueRow row : rows) {
            if (row.graderId() != null) {
                graderIds.add(row.graderId());
            }
            if (row.assigneeId() != null) {
                assigneeIds.add(row.assigneeId());
            }
        }
        Map<UUID, UserSummary> gradersById = graderIds.isEmpty() ? Map.of() : userDirectory.findByIds(graderIds);
        Map<UUID, UserDetailSummary> assigneesById =
                assigneeIds.isEmpty() ? Map.of() : userDirectory.findDetailsByIds(assigneeIds);

        List<GradingQueueItemView> views = new ArrayList<>(rows.size());
        for (QueueRow row : rows) {
            GradingQueueState itemState = resolveQueueState(
                    row.outcome(), row.gradeState(), row.lastActivityAt(), idleCutoff);
            boolean claimExpired = itemState == GradingQueueState.WAITING && row.graderId() != null;
            String graderName = resolveGraderName(row.graderId(), gradersById);
            GradingAssigneeRef assigneeRef = toAssigneeRef(row.assigneeId(), assigneesById);
            boolean rowOverdue = GradingPolicySupport.isOverdue(row.outcome(), row.gradeState(), row.dueAt(), now);
            QueueAiSummary aiSummary = row.aiState() == null
                    ? null
                    : new QueueAiSummary(row.aiState(), row.aiPoints(), row.aiConfidence());
            views.add(new GradingQueueItemView(
                    row.itemId(),
                    row.attemptId(),
                    row.examId(),
                    row.examName(),
                    row.examKindCode(),
                    row.partCode(),
                    row.partName(),
                    row.displayNo(),
                    row.pointsMax(),
                    row.submittedAt(),
                    itemState,
                    row.regrading(),
                    row.graderId(),
                    graderName,
                    claimExpired,
                    row.claimedAt(),
                    row.lastActivityAt(),
                    row.finalizedAt(),
                    row.earnedPoints(),
                    assigneeRef,
                    row.dueAt(),
                    rowOverdue,
                    aiSummary));
        }
        int totalPages = (int) ((totalItems + safeSize - 1) / safeSize);
        return new PageResponse<>(views, safePage, safeSize, totalItems, totalPages);
    }

    @Transactional(readOnly = true)
    public GradingQueueCountsResponse counts(String exam, String kind, String from, String to) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        GradingAccessPolicy.Actor policyActor = GradingPolicySupport.toActor(actor);

        DateBound fromBound = AttemptDateFilter.parseBound(from, true);
        DateBound toBound = AttemptDateFilter.parseBound(to, false);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);

        MapSqlParameterSource params = new MapSqlParameterSource();
        String whereClause = buildFilterWhereClause(
                policyActor, null, exam, kind, fromBound, toBound, null, null, null, null, now, idleCutoff, params);
        params.addValue("idleCutoff", Timestamp.from(idleCutoff));
        params.addValue("now", Timestamp.from(now));
        params.addValue("actorId", actor.id());

        String sql = """
                SELECT COALESCE(COUNT(*) FILTER (WHERE %s), 0) AS waiting_count,
                       COALESCE(COUNT(*) FILTER (WHERE %s), 0) AS in_progress_count,
                       COALESCE(COUNT(*) FILTER (WHERE %s), 0) AS done_count,
                       COALESCE(COUNT(*) FILTER (WHERE %s), 0) AS overdue_count,
                       COALESCE(COUNT(*) FILTER (WHERE %s AND ea.assignee_id = :actorId), 0) AS my_overdue_count
                FROM attempt.attempt_item i
                JOIN attempt.attempt a ON a.id = i.attempt_id
                LEFT JOIN attempt.essay_grade g ON g.attempt_item_id = i.id AND g.superseded_by IS NULL
                LEFT JOIN attempt.essay_assignment ea ON ea.item_id = i.id
                WHERE %s
                """.formatted(
                WAITING_PREDICATE,
                IN_PROGRESS_PREDICATE,
                DONE_PREDICATE,
                OVERDUE_PREDICATE,
                OVERDUE_PREDICATE,
                whereClause);

        return jdbc.queryForObject(sql, params, (rs, rowNum) -> {
            long waiting = rs.getLong("waiting_count");
            long inProgress = rs.getLong("in_progress_count");
            long done = rs.getLong("done_count");
            long overdueCount = rs.getLong("overdue_count");
            long myOverdueCount = rs.getLong("my_overdue_count");
            return new GradingQueueCountsResponse(
                    waiting, inProgress, done, waiting + inProgress + done, overdueCount, myOverdueCount);
        });
    }

    @Transactional(readOnly = true)
    public GradingItemDetailResponse getItemDetail(UUID itemId) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        AttemptItem item = attemptItemRepository.findById(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        Attempt attempt = attemptRepository.findById(item.getAttemptId())
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        AttemptPart part = attemptPartRepository.findById(item.getPartId())
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        requireEligibleItemForRead(attempt, item);

        EssayAssignment assignment = essayAssignmentRepository.findById(itemId).orElse(null);
        ItemAccess access = GradingPolicySupport.accessOf(actor, assignment);
        if (!access.canRead()) {
            throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
        }

        AttemptItem parentItem = item.getParentItemId() != null
                ? attemptItemRepository.findById(item.getParentItemId()).orElse(null)
                : null;

        Map<VersionKey, JsonNode> snapshots = loadSnapshots(item, parentItem);
        JsonNode itemSnapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        JsonNode parentSnapshot = parentItem != null
                ? snapshots.get(new VersionKey(parentItem.getQuestionId(), parentItem.getQuestionVersionNo()))
                : null;

        String content = AdminHtmlAssetHelper.ensureAdminImgSrc(textOrNull(itemSnapshot, "content"));
        String passage = parentSnapshot != null
                ? AdminHtmlAssetHelper.ensureAdminImgSrc(textOrNull(parentSnapshot.path("body"), "passage"))
                : null;
        JsonNode body = itemSnapshot != null ? itemSnapshot.path("body") : null;
        String gradingGuide = AdminHtmlAssetHelper.ensureAdminImgSrc(textOrNull(body, "gradingGuide"));
        String sampleAnswer = AdminHtmlAssetHelper.ensureAdminImgSrc(textOrNull(body, "sampleAnswer"));
        Integer wordLimit = intOrNull(body, "wordLimit");

        ScaledRubric scaledRubric = buildScaledRubric(body, item.getPointsMax());
        List<RubricCriterionView> rubric = scaledRubric.views();

        String answerHtml = (item.getAnswer() instanceof AnswerValue.Essay essay) ? essay.html() : null;
        int wordCount = (item.getAnswer() instanceof AnswerValue.Essay essay && essay.wordCount() != null)
                ? essay.wordCount()
                : AnswerValueValidator.countWords(answerHtml);

        Optional<EssayGrade> activeOpt = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId);
        List<EssayGrade> historyEntities =
                essayGradeRepository.findByAttemptItemIdAndSupersededByIsNotNullOrderByClaimedAtAscIdAsc(itemId);

        Set<UUID> graderIds = new LinkedHashSet<>();
        activeOpt.ifPresent(g -> graderIds.add(g.getGraderId()));
        for (EssayGrade h : historyEntities) {
            graderIds.add(h.getGraderId());
        }
        Map<UUID, UserSummary> gradersById = graderIds.isEmpty() ? Map.of() : userDirectory.findByIds(graderIds);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);

        EssayGrade active = activeOpt.orElse(null);
        GradingQueueState queueState = resolveQueueState(
                item.getOutcome().name(),
                active != null ? active.getState().name() : null,
                active != null ? active.getLastActivityAt() : null,
                idleCutoff);

        EssayGradeView activeView = active != null
                ? toGradeView(active, resolveGraderName(active.getGraderId(), gradersById), idleCutoff, scaledRubric.maxById())
                : null;
        List<EssayGradeView> historyViews = historyEntities.stream()
                .map(h -> toGradeView(h, resolveGraderName(h.getGraderId(), gradersById), idleCutoff, scaledRubric.maxById()))
                .toList();

        AssignmentView assignmentView = buildAssignmentView(assignment, item, active, now);
        EssayAiDraftRecord aiDraftRecord = essayAiDraftRepository.findById(itemId).orElse(null);
        AiDraftView aiDraftView = buildAiDraftView(aiDraftRecord, scaledRubric);
        boolean canRunAi = computeCanRunAi(access, item, active, attempt, aiDraftRecord);
        RegradeStatusView regradeView = appealStatusQuery.forGradingItemDetail(attempt.getId(), itemId);

        return new GradingItemDetailResponse(
                item.getId(),
                attempt.getId(),
                attempt.getExamId(),
                attempt.getExamName(),
                attempt.getExamKindCode(),
                part.getPartCode(),
                part.getPartName(),
                item.getDisplayNo(),
                attempt.getFinishedAt(),
                attempt.isRegrading(),
                item.getQuestionId(),
                item.getQuestionVersionNo(),
                item.getPointsMax(),
                queueState,
                content,
                passage,
                answerHtml,
                wordCount,
                wordLimit,
                gradingGuide,
                rubric,
                sampleAnswer,
                activeView,
                historyViews,
                assignmentView,
                aiDraftView,
                canRunAi,
                regradeView);
    }

    @Transactional
    public EssayGradeView claim(UUID itemId) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        LockedItem locked = lockAttemptAndItem(itemId);
        Attempt attempt = locked.attempt();
        AttemptItem item = locked.item();
        requireGradableItem(attempt, item);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);
        Optional<EssayGrade> activeOpt = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId);
        if (item.getOutcome() != ItemOutcome.PENDING_REVIEW
                || (activeOpt.isPresent() && activeOpt.get().getState() == EssayGradeState.FINAL)) {
            throw new ConflictException("ESSAY_ALREADY_FINALIZED", null);
        }

        EssayAssignment assignment = essayAssignmentRepository.findById(itemId).orElse(null);
        if (!GradingPolicySupport.accessOf(actor, assignment).canGrade()) {
            throw assignedToOtherException(assignment);
        }

        if (activeOpt.isPresent()) {
            EssayGrade active = activeOpt.get();
            if (active.getGraderId().equals(actor.id())) {
                active.touch(now);
                EssayGrade saved = essayGradeRepository.saveAndFlush(active);
                attemptSignals.gradingQueueChanged();
                return toGradeView(saved, resolveActorName(actor), idleCutoff, Map.of());
            }
            Instant staleDeadline = active.getLastActivityAt().plus(IDLE_TIMEOUT);
            if (!now.isAfter(staleDeadline)) {
                throw claimedException(active);
            }
            UUID newId = Ids.newId();
            active.markSuperseded(newId, now);
            essayGradeRepository.saveAndFlush(active);

            EssayGrade takeover = EssayGrade.takeover(
                    newId, itemId, actor.id(), item.getQuestionVersionNo(), active, now);
            EssayGrade saved = essayGradeRepository.saveAndFlush(takeover);
            attemptSignals.gradingQueueChanged();
            return toGradeView(saved, resolveActorName(actor), idleCutoff, Map.of());
        }

        EssayGrade claimed = EssayGrade.claim(
                Ids.newId(), itemId, actor.id(), item.getQuestionVersionNo(), now);
        EssayGrade saved = essayGradeRepository.saveAndFlush(claimed);
        attemptSignals.gradingQueueChanged();
        return toGradeView(saved, resolveActorName(actor), idleCutoff, Map.of());
    }

    @Transactional
    public EssayGradeView saveDraft(UUID itemId, SaveEssayDraftRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        LockedItem locked = lockAttemptAndItem(itemId);
        Attempt attempt = locked.attempt();
        AttemptItem item = locked.item();
        requireGradableItem(attempt, item);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);
        EssayGrade active = requireOwnedActiveDraft(itemId, actor.id());

        EssayAssignment assignment = essayAssignmentRepository.findById(itemId).orElse(null);
        if (!GradingPolicySupport.accessOf(actor, assignment).canGrade()) {
            throw assignedToOtherException(assignment);
        }

        if (!Objects.equals(active.getVersion(), request.expectedVersion())) {
            throw new VersionConflictException("VERSION_CONFLICT", null);
        }
        if (request.points() != null && isInvalidEssayPoints(request.points(), item.getPointsMax())) {
            throw new BusinessRuleException("ESSAY_POINTS_OUT_OF_RANGE", null);
        }
        List<EssayCriterionScore> criteriaScores = toCriteriaScores(request.criteria());
        if (criteriaScores != null) {
            for (EssayCriterionScore c : criteriaScores) {
                if (c.points() != null && isInvalidEssayPoints(c.points(), item.getPointsMax())) {
                    throw new BusinessRuleException("ESSAY_CRITERIA_INVALID", null);
                }
            }
        }

        active.saveDraft(criteriaScores, request.points(), request.comment(), now);
        EssayGrade saved = essayGradeRepository.saveAndFlush(active);
        attemptSignals.gradingQueueChanged();
        return toGradeView(saved, resolveActorName(actor), idleCutoff, Map.of());
    }

    @Transactional
    public FinalizeEssayResponse finalizeGrade(UUID itemId, FinalizeEssayRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        LockedItem locked = lockAttemptAndItem(itemId);
        Attempt attempt = locked.attempt();
        AttemptItem item = locked.item();
        requireGradableItem(attempt, item);

        Instant now = clock.instant();
        Instant idleCutoff = now.minus(IDLE_TIMEOUT);
        EssayGrade active = requireOwnedActiveDraft(itemId, actor.id());

        EssayAssignment assignment = essayAssignmentRepository.findById(itemId).orElse(null);
        if (!GradingPolicySupport.accessOf(actor, assignment).canGrade()) {
            throw assignedToOtherException(assignment);
        }

        if (request != null
                && request.expectedVersion() != null
                && !Objects.equals(active.getVersion(), request.expectedVersion())) {
            throw new VersionConflictException("VERSION_CONFLICT", null);
        }

        List<EssayCriterionScore> effectiveCriteria = (request != null && request.criteria() != null)
                ? toCriteriaScores(request.criteria())
                : active.getCriteria();
        BigDecimal effectivePoints = (request != null && request.points() != null)
                ? request.points()
                : active.getPoints();
        String effectiveComment = (request != null && request.comment() != null)
                ? request.comment()
                : active.getComment();

        validateFinalizeScores(item, effectivePoints, effectiveCriteria);

        EssayGrade.FinalizationMetadata metadata = buildFinalizationMetadata(
                attempt, itemId, assignment, effectivePoints, now);
        active.finalizeGrade(effectiveCriteria, effectivePoints, effectiveComment, metadata, now);
        EssayGrade savedGrade = essayGradeRepository.saveAndFlush(active);

        ItemOutcome itemOutcome = resolveEssayOutcome(effectivePoints, item.getPointsMax());

        Map<String, Object> gradingDetail = buildFinalizedGradingDetail(
                item, savedGrade.getId(), effectivePoints, effectiveComment, effectiveCriteria);
        item.recordGrading(effectivePoints, itemOutcome, gradingDetail);
        attemptItemRepository.saveAndFlush(item);
        attemptSignals.gradingQueueChanged();

        boolean wasRegrading = attempt.isRegrading();
        boolean wasPendingFirstRound = attempt.getState() == AttemptState.PENDING_REVIEW && !wasRegrading;
        BigDecimal beforeDisplayScore = attempt.getDisplayScore() != null
                ? attempt.getDisplayScore()
                : attempt.getRawScore();
        attemptGradingService.reaggregateLockedAttempt(attempt, now);

        if (wasPendingFirstRound && attempt.getState() == AttemptState.SCORED) {
            studentNotificationWriter.record(
                    attempt.getUserId(),
                    StudentNotificationWriter.Kind.ESSAY_GRADED,
                    "ESSAY_GRADED:" + attempt.getId(),
                    attempt.getId(),
                    buildEssayGradedPayload(attempt));
        } else if (wasRegrading && attempt.getState() == AttemptState.SCORED) {
            completeRegradeRoundIfReady(attempt, beforeDisplayScore, now);
        }

        auditRecorder.record(AuditEvent.builder("attempt", "ESSAY_GRADED")
                .target("ATTEMPT_ITEM", itemId.toString(), attempt.getExamName())
                .after(Map.of(
                        "attemptId", attempt.getId().toString(),
                        "essayGradeId", savedGrade.getId().toString(),
                        "points", effectivePoints,
                        "attemptState", attempt.getState().name()))
                .build());

        if (attempt.getState() == AttemptState.SCORED) {
            attemptEventRepository.save(new AttemptEvent(
                    Ids.newId(),
                    attempt.getId(),
                    wasRegrading ? AttemptEventType.REGRADED : AttemptEventType.GRADED,
                    null,
                    item.getPartId(),
                    now,
                    Map.of(
                            "state", attempt.getState().name(),
                            "pendingReview", false,
                            "essayGradeId", savedGrade.getId().toString())));
        }

        EssayGradeView gradeView = toGradeView(savedGrade, resolveActorName(actor), idleCutoff, Map.of());
        return new FinalizeEssayResponse(
                gradeView,
                attempt.getId(),
                attempt.getState(),
                attempt.getRawScore(),
                attempt.getDisplayScore(),
                attempt.getMaxScore(),
                attempt.getGradedAt());
    }

    private void completeRegradeRoundIfReady(Attempt attempt, BigDecimal beforeDisplayScore, Instant now) {
        Optional<RegradeCase> openOpt = regradeCaseRepository.findOpenByAttemptId(attempt.getId());
        if (openOpt.isEmpty()) {
            return;
        }
        RegradeCase openCase = openOpt.get();
        if (openCase.getState() != RegradeState.APPROVED) {
            return;
        }
        List<RegradeCaseItem> caseItems = regradeCaseItemRepository.findByCaseIdOrderByItemIdAsc(openCase.getId());
        if (!caseItems.isEmpty()) {
            List<UUID> itemIds = caseItems.stream().map(RegradeCaseItem::getItemId).toList();
            List<EssayGrade> activeGrades = essayGradeRepository.findActiveByAttemptItemIdIn(itemIds);
            long finalizedCount = activeGrades.stream()
                    .filter(g -> g.getState() == EssayGradeState.FINAL)
                    .count();
            if (finalizedCount < itemIds.size()) {
                return;
            }
        }

        openCase.resolve(now);
        regradeCaseRepository.saveAndFlush(openCase);
        attemptSignals.attemptChanged(attempt.getId(), attempt.getUserId());
        attemptSignals.gradingQueueChanged();

        BigDecimal afterDisplayScore = attempt.getDisplayScore() != null
                ? attempt.getDisplayScore()
                : attempt.getRawScore();
        studentNotificationWriter.record(
                attempt.getUserId(),
                StudentNotificationWriter.Kind.ESSAY_REGRADED,
                "ESSAY_REGRADED:" + openCase.getId(),
                attempt.getId(),
                buildEssayRegradedPayload(
                        attempt,
                        beforeDisplayScore,
                        afterDisplayScore,
                        openCase.getSource() == RegradeSource.APPEAL));

        if (openCase.getSource() == RegradeSource.APPEAL) {
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("attemptId", attempt.getId().toString());
            after.put("caseId", openCase.getId().toString());
            after.put("state", RegradeState.RESOLVED.name());
            if (beforeDisplayScore != null) {
                after.put("beforeScore", normalizeDecimal(beforeDisplayScore));
            }
            if (afterDisplayScore != null) {
                after.put("afterScore", normalizeDecimal(afterDisplayScore));
            }
            auditRecorder.record(AuditEvent.builder("attempt", "APPEAL_RESOLVED")
                    .target("REGRADE_CASE", openCase.getId().toString(), attempt.getExamName())
                    .after(after)
                    .build());
        }
    }

    private static Map<String, Object> buildEssayRegradedPayload(
            Attempt attempt, BigDecimal beforeScore, BigDecimal afterScore, boolean isAppeal) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("examName", attempt.getExamName());
        if (beforeScore != null) {
            payload.put("before", normalizeDecimal(beforeScore));
        }
        if (afterScore != null) {
            payload.put("after", normalizeDecimal(afterScore));
        }
        BigDecimal scaleMax = attempt.getMaxScore() != null ? attempt.getMaxScore() : attempt.getReferenceMax();
        if (scaleMax != null) {
            payload.put("scaleMax", normalizeDecimal(scaleMax));
        }
        payload.put("isAppeal", isAppeal);
        return payload;
    }

    private record LockedItem(Attempt attempt, AttemptItem item) {}

    private LockedItem lockAttemptAndItem(UUID itemId) {
        UUID attemptId = attemptItemRepository.findAttemptIdById(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        Attempt attempt = attemptRepository.findByIdForUpdate(attemptId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        AttemptItem item = attemptItemRepository.findByIdForUpdate(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));
        return new LockedItem(attempt, item);
    }

    private static void requireEligibleItemForRead(Attempt attempt, AttemptItem item) {
        if (!isEligibleEssayItem(attempt, item)) {
            throw new NotFoundException("GRADING_ITEM_NOT_FOUND", null);
        }
    }

    private static void requireGradableItem(Attempt attempt, AttemptItem item) {
        if (!isEligibleEssayItem(attempt, item)) {
            throw new ConflictException("ESSAY_NOT_GRADABLE", null);
        }
    }

    private static boolean isEligibleEssayItem(Attempt attempt, AttemptItem item) {
        return GradingPolicySupport.isEligibleEssayItem(attempt, item);
    }

    private EssayGrade requireOwnedActiveDraft(UUID itemId, UUID actorId) {
        EssayGrade active = essayGradeRepository.findByAttemptItemIdAndSupersededByIsNull(itemId)
                .orElseThrow(() -> new ConflictException("GRADING_NOT_CLAIMED", null));
        if (active.getState() == EssayGradeState.FINAL) {
            throw new ConflictException("ESSAY_ALREADY_FINALIZED", null);
        }
        if (!active.getGraderId().equals(actorId)) {
            throw claimedException(active);
        }
        return active;
    }

    private GradingClaimedException claimedException(EssayGrade active) {
        String holderName = userDirectory.findById(active.getGraderId())
                .map(UserSummary::displayName)
                .orElse(null);
        return new GradingClaimedException(
                active.getGraderId(), holderName, active.getClaimedAt(), active.getLastActivityAt());
    }

    private ConflictException assignedToOtherException(EssayAssignment assignment) {
        UUID assigneeId = assignment != null ? assignment.getAssigneeId() : null;
        String assigneeName = assigneeId == null
                ? null
                : userDirectory.findById(assigneeId)
                        .map(UserSummary::displayName)
                        .orElse(null);
        String msg = (assigneeName != null && !assigneeName.isBlank())
                ? "Câu tự luận đã được giao cho " + assigneeName
                : null;
        return new ConflictException("GRADING_ASSIGNED_TO_OTHER", msg);
    }

    private EssayGrade.FinalizationMetadata buildFinalizationMetadata(
            Attempt attempt,
            UUID itemId,
            EssayAssignment assignment,
            BigDecimal effectivePoints,
            Instant now) {
        GradingRound round = assignment != null
                ? assignment.getRound()
                : (attempt.isRegrading() ? GradingRound.STAFF_REGRADE : GradingRound.FIRST);
        UUID regradeCaseId = assignment != null ? assignment.getRegradeCaseId() : null;
        Instant slaStartAt = assignment != null
                ? assignment.getSlaStartAt()
                : (attempt.getFinishedAt() != null ? attempt.getFinishedAt() : now);
        Instant dueAt = assignment != null
                ? assignment.getDueAt()
                : WorkingDayDeadline.due(
                        slaStartAt, gradingSettingsService.getDefaultWorkingDays(), GradingPolicySupport.VN_ZONE);

        UUID previousFinalId = findPreviousFinalId(itemId);

        UUID aiOutputId = null;
        BigDecimal aiPoints = null;
        Boolean matchesAi = null;
        EssayAiDraftRecord aiDraft = essayAiDraftRepository.findById(itemId).orElse(null);
        if (aiDraft != null && aiDraft.getState() == EssayAiState.READY && aiDraft.getDraft() != null) {
            aiOutputId = aiDraft.getOutputId();
            aiPoints = aiDraft.getDraft().points();
            matchesAi = aiPoints != null && effectivePoints.compareTo(aiPoints) == 0;
        }

        return new EssayGrade.FinalizationMetadata(
                round, regradeCaseId, slaStartAt, dueAt, previousFinalId, aiOutputId, aiPoints, matchesAi);
    }

    private UUID findPreviousFinalId(UUID itemId) {
        List<EssayGrade> history =
                essayGradeRepository.findByAttemptItemIdAndSupersededByIsNotNullOrderByClaimedAtAscIdAsc(itemId);
        for (int i = history.size() - 1; i >= 0; i--) {
            EssayGrade g = history.get(i);
            if (g.getState() == EssayGradeState.FINAL) {
                return g.getId();
            }
        }
        return null;
    }

    private static Map<String, Object> buildEssayGradedPayload(Attempt attempt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("examName", attempt.getExamName());
        BigDecimal score = attempt.getDisplayScore() != null ? attempt.getDisplayScore() : attempt.getRawScore();
        if (score != null) {
            payload.put("score", normalizeDecimal(score));
        }
        BigDecimal scaleMax = attempt.getMaxScore() != null ? attempt.getMaxScore() : attempt.getReferenceMax();
        if (scaleMax != null) {
            payload.put("scaleMax", normalizeDecimal(scaleMax));
        }
        return payload;
    }

    private static BigDecimal normalizeDecimal(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private void validateFinalizeScores(
            AttemptItem item, BigDecimal effectivePoints, List<EssayCriterionScore> effectiveCriteria) {
        if (effectivePoints == null || isInvalidEssayPoints(effectivePoints, item.getPointsMax())) {
            throw new BusinessRuleException("ESSAY_POINTS_OUT_OF_RANGE", null);
        }

        AttemptItem parentItem = item.getParentItemId() != null
                ? attemptItemRepository.findById(item.getParentItemId()).orElse(null)
                : null;
        Map<VersionKey, JsonNode> snapshots = loadSnapshots(item, parentItem);
        JsonNode itemSnapshot = snapshots.get(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        List<RubricCriterionView> rubric = itemSnapshot != null
                ? parseRubric(itemSnapshot.path("body"))
                : List.of();

        if (!rubric.isEmpty()) {
            List<String> rubricIds = new ArrayList<>(rubric.size());
            List<RubricScale.Weight> weights = new ArrayList<>(rubric.size());
            for (RubricCriterionView r : rubric) {
                if (r.id() == null || r.id().isBlank() || r.points() == null || r.points().signum() <= 0) {
                    throw new BusinessRuleException("ESSAY_CRITERIA_INVALID", null);
                }
                rubricIds.add(r.id());
                weights.add(new RubricScale.Weight(r.points()));
            }
            RubricScale.Scale scale = RubricScale.of(item.getPointsMax(), weights);
            List<EssayCriteriaRules.CriterionScore> scores = effectiveCriteria == null
                    ? null
                    : effectiveCriteria.stream()
                            .map(c -> c == null
                                    ? null
                                    : new EssayCriteriaRules.CriterionScore(c.id(), c.points()))
                            .toList();
            Optional<String> error = EssayCriteriaRules.checkFinal(scores, effectivePoints, scale, rubricIds);
            if (error.isPresent()) {
                throw new BusinessRuleException(error.get(), null);
            }
        } else if (effectiveCriteria != null && !effectiveCriteria.isEmpty()) {
            Set<String> seen = new HashSet<>();
            BigDecimal sum = BigDecimal.ZERO;
            for (EssayCriterionScore c : effectiveCriteria) {
                if (c == null || c.id() == null || c.id().isBlank() || c.points() == null) {
                    throw new BusinessRuleException("ESSAY_CRITERIA_INVALID", null);
                }
                if (!seen.add(c.id()) || isInvalidEssayPoints(c.points(), item.getPointsMax())) {
                    throw new BusinessRuleException("ESSAY_CRITERIA_INVALID", null);
                }
                sum = sum.add(c.points());
            }
            if (sum.compareTo(effectivePoints) != 0) {
                throw new BusinessRuleException("ESSAY_CRITERIA_SUM_MISMATCH", null);
            }
        }
    }

    private static boolean isInvalidEssayPoints(BigDecimal points, BigDecimal maxPoints) {
        return points.compareTo(BigDecimal.ZERO) < 0
                || points.compareTo(maxPoints) > 0
                || points.stripTrailingZeros().scale() > 4;
    }

    static ItemOutcome resolveEssayOutcome(BigDecimal points, BigDecimal pointsMax) {
        if (points.compareTo(pointsMax) == 0) {
            return ItemOutcome.CORRECT;
        }
        if (points.compareTo(BigDecimal.ZERO) == 0) {
            return ItemOutcome.WRONG;
        }
        return ItemOutcome.PARTIAL;
    }

    static Map<String, Object> buildFinalizedGradingDetail(
            AttemptItem item,
            UUID essayGradeId,
            BigDecimal points,
            String comment,
            List<EssayCriterionScore> criteria) {
        Map<String, Object> detail = new LinkedHashMap<>();
        Integer wordCount = extractWordCount(item);
        if (wordCount != null) {
            detail.put("wordCount", wordCount);
        }
        detail.put("exactFraction", ExactRational.of(points).toFractionString());
        detail.put("essayGradeId", essayGradeId.toString());
        if (comment != null) {
            detail.put("comment", comment);
        }
        if (criteria != null && !criteria.isEmpty()) {
            List<Map<String, Object>> criteriaMaps = new ArrayList<>(criteria.size());
            for (EssayCriterionScore c : criteria) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", c.id());
                m.put("points", c.points());
                if (c.comment() != null) {
                    m.put("comment", c.comment());
                }
                criteriaMaps.add(m);
            }
            detail.put("criteria", criteriaMaps);
        }
        return detail;
    }

    public static Map<String, Object> detailKeepingWordCount(AttemptItem item) {
        Integer wordCount = extractWordCount(item);
        return wordCount == null ? Map.of() : Map.of("wordCount", wordCount);
    }

    private static Integer extractWordCount(AttemptItem item) {
        if (item.getGradingDetail() != null && item.getGradingDetail().get("wordCount") instanceof Number n) {
            return n.intValue();
        }
        if (item.getAnswer() instanceof AnswerValue.Essay essay) {
            return essay.wordCount() != null
                    ? essay.wordCount()
                    : AnswerValueValidator.countWords(essay.html());
        }
        return null;
    }

    private Map<VersionKey, JsonNode> loadSnapshots(AttemptItem item, AttemptItem parentItem) {
        Set<VersionKey> keys = new LinkedHashSet<>();
        keys.add(new VersionKey(item.getQuestionId(), item.getQuestionVersionNo()));
        if (parentItem != null) {
            keys.add(new VersionKey(parentItem.getQuestionId(), parentItem.getQuestionVersionNo()));
        }
        Map<VersionKey, JsonNode> map = new LinkedHashMap<>();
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
        return map;
    }

    private static String buildFilterWhereClause(
            GradingAccessPolicy.Actor policyActor,
            GradingQueueState state,
            String exam,
            String kind,
            DateBound fromBound,
            DateBound toBound,
            String assignee,
            Boolean overdue,
            String ai,
            UUID attemptId,
            Instant now,
            Instant idleCutoff,
            MapSqlParameterSource params) {
        StringBuilder sb = new StringBuilder(BASE_ELIGIBLE_PREDICATES);
        if (!GradingPolicySupport.canReadAll(policyActor)) {
            params.addValue("actorId", policyActor.userId());
            sb.append(" AND (ea.assignee_id IS NULL OR ea.assignee_id = :actorId)");
        }
        if (attemptId != null) {
            params.addValue("attemptId", attemptId);
            sb.append(" AND i.attempt_id = :attemptId");
        }
        if (state != null) {
            switch (state) {
                case WAITING -> {
                    params.addValue("idleCutoff", Timestamp.from(idleCutoff));
                    sb.append(" AND ").append(WAITING_PREDICATE);
                }
                case IN_PROGRESS -> {
                    params.addValue("idleCutoff", Timestamp.from(idleCutoff));
                    sb.append(" AND ").append(IN_PROGRESS_PREDICATE);
                }
                case DONE -> sb.append(" AND ").append(DONE_PREDICATE);
            }
        }
        if (exam != null && !exam.isBlank()) {
            String trimmed = exam.trim();
            UUID examId = parseUuidOrNull(trimmed);
            if (examId != null) {
                params.addValue("examId", examId);
                sb.append(" AND a.exam_id = :examId");
            } else {
                params.addValue(
                        "examPattern",
                        "%" + AttemptDateFilter.escapeLike(trimmed.toLowerCase(Locale.ROOT)) + "%");
                sb.append(" AND LOWER(a.exam_name) LIKE :examPattern ESCAPE '\\'");
            }
        }
        if (kind != null && !kind.isBlank()) {
            params.addValue("kind", kind.trim());
            sb.append(" AND a.exam_kind_code = :kind");
        }
        if (fromBound != null) {
            params.addValue("fromAt", Timestamp.from(fromBound.instant()));
            sb.append(" AND a.finished_at >= :fromAt");
        }
        if (toBound != null) {
            params.addValue("toAt", Timestamp.from(toBound.instant()));
            sb.append(toBound.exclusive() ? " AND a.finished_at < :toAt" : " AND a.finished_at <= :toAt");
        }
        if (assignee != null && !assignee.isBlank()) {
            String trimmed = assignee.trim();
            if ("me".equalsIgnoreCase(trimmed)) {
                params.addValue("actorId", policyActor.userId());
                sb.append(" AND ea.assignee_id = :actorId");
            } else if ("none".equalsIgnoreCase(trimmed)) {
                sb.append(" AND ea.assignee_id IS NULL");
            } else {
                UUID filterAssigneeId = parseUuidOrNull(trimmed);
                if (filterAssigneeId == null) {
                    throw new BusinessRuleException("INVALID_ASSIGNEE_FILTER", null);
                }
                params.addValue("filterAssigneeId", filterAssigneeId);
                sb.append(" AND ea.assignee_id = :filterAssigneeId");
            }
        }
        if (overdue != null) {
            params.addValue("now", Timestamp.from(now));
            if (overdue) {
                sb.append(" AND ").append(OVERDUE_PREDICATE);
            } else {
                sb.append(" AND NOT ").append(OVERDUE_PREDICATE);
            }
        }
        if (ai != null && !ai.isBlank()) {
            String normalizedAi = ai.trim().toUpperCase(Locale.ROOT);
            switch (normalizedAi) {
                case "UNCERTAIN" -> sb.append(" AND aid.state = 'READY' AND aid.draft->>'confidence' = 'LOW'");
                case "FAILED" -> sb.append(" AND aid.state = 'FAILED'");
                default -> throw new BusinessRuleException("INVALID_AI_FILTER", null);
            }
        }
        return sb.toString();
    }

    private static GradingQueueState resolveQueueState(
            String outcome, String gradeState, Instant lastActivityAt, Instant idleCutoff) {
        if (!"PENDING_REVIEW".equals(outcome) && "FINAL".equals(gradeState)) {
            return GradingQueueState.DONE;
        }
        if ("PENDING_REVIEW".equals(outcome)
                && "DRAFT".equals(gradeState)
                && lastActivityAt != null
                && !lastActivityAt.isBefore(idleCutoff)) {
            return GradingQueueState.IN_PROGRESS;
        }
        return GradingQueueState.WAITING;
    }

    private static QueueRow mapQueueRow(ResultSet rs) throws SQLException {
        return new QueueRow(
                rs.getObject("item_id", UUID.class),
                rs.getObject("attempt_id", UUID.class),
                rs.getObject("exam_id", UUID.class),
                rs.getString("exam_name"),
                rs.getString("exam_kind_code"),
                rs.getString("part_code"),
                rs.getString("part_name"),
                rs.getObject("display_no", Integer.class),
                rs.getBigDecimal("points_max"),
                toInstant(rs.getTimestamp("submitted_at")),
                rs.getBoolean("regrading"),
                rs.getString("outcome"),
                rs.getBigDecimal("earned_points"),
                rs.getObject("grader_id", UUID.class),
                rs.getString("grade_state"),
                toInstant(rs.getTimestamp("claimed_at")),
                toInstant(rs.getTimestamp("last_activity_at")),
                toInstant(rs.getTimestamp("finalized_at")),
                rs.getObject("assignee_id", UUID.class),
                toInstant(rs.getTimestamp("due_at")),
                rs.getString("ai_state"),
                rs.getBigDecimal("ai_points"),
                rs.getString("ai_confidence"));
    }

    private static Instant toInstant(Timestamp ts) {
        return ts == null ? null : ts.toInstant();
    }

    private EssayGradeView toGradeView(
            EssayGrade g,
            String graderName,
            Instant idleCutoff,
            Map<String, BigDecimal> maxByCriterionId) {
        boolean claimExpired = g.getSupersededBy() == null
                && g.getState() == EssayGradeState.DRAFT
                && g.getLastActivityAt().isBefore(idleCutoff);
        List<EssayCriterionScoreView> criteriaViews = g.getCriteria() == null
                ? null
                : g.getCriteria().stream()
                        .map(c -> new EssayCriterionScoreView(
                                c.id(), c.points(), c.comment(), maxByCriterionId.get(c.id())))
                        .toList();
        return new EssayGradeView(
                g.getId(),
                g.getAttemptItemId(),
                g.getGraderId(),
                graderName,
                criteriaViews,
                g.getPoints(),
                g.getComment(),
                g.getGradingGuideVersion(),
                g.getState(),
                g.getClaimedAt(),
                g.getLastActivityAt(),
                g.getFinalizedAt(),
                g.getReopenedReason(),
                g.getSupersededBy(),
                g.getVersion(),
                claimExpired);
    }

    private AssignmentView buildAssignmentView(
            EssayAssignment assignment, AttemptItem item, EssayGrade active, Instant now) {
        if (assignment == null) {
            return null;
        }
        GradingAssigneeRef assigneeRef = null;
        if (assignment.getAssigneeId() != null) {
            Map<UUID, UserDetailSummary> details = userDirectory.findDetailsByIds(List.of(assignment.getAssigneeId()));
            assigneeRef = toAssigneeRef(assignment.getAssigneeId(), details);
        }
        boolean overdue = GradingPolicySupport.isOverdue(
                item.getOutcome(), active != null ? active.getState() : null, assignment.getDueAt(), now);
        return new AssignmentView(
                assigneeRef,
                assignment.getDueAt(),
                overdue,
                assignment.getRound().name(),
                assignment.getVersion() != null ? assignment.getVersion() : 0L);
    }

    private static AiDraftView buildAiDraftView(EssayAiDraftRecord record, ScaledRubric scaledRubric) {
        if (record == null) {
            return null;
        }
        EssayAiDraft draft = record.getDraft();
        List<AiDraftCriterionView> criteriaViews = null;
        BigDecimal points = null;
        String summary = null;
        String confidence = null;
        if (draft != null) {
            criteriaViews = draft.criteria().stream()
                    .map(c -> new AiDraftCriterionView(
                            c.id(),
                            scaledRubric.descriptionById().get(c.id()),
                            c.points(),
                            scaledRubric.maxById().get(c.id()),
                            c.reason()))
                    .toList();
            points = draft.points();
            summary = draft.summary();
            confidence = draft.confidence().name();
        }
        return new AiDraftView(
                record.getState().name(),
                record.getAutoDecision() != null ? record.getAutoDecision().name() : null,
                record.getFailure(),
                criteriaViews,
                points,
                summary,
                confidence,
                record.getPublishedAt());
    }

    private boolean computeCanRunAi(
            ItemAccess access,
            AttemptItem item,
            EssayGrade active,
            Attempt attempt,
            EssayAiDraftRecord aiDraftRecord) {
        if (!access.canGrade()) {
            return false;
        }
        if (item.getOutcome() != ItemOutcome.PENDING_REVIEW
                || (active != null && active.getState() == EssayGradeState.FINAL)) {
            return false;
        }
        if (!examAiSettingsPort.essayDraftEnabled(attempt.getExamId())
                || !aiAvailabilityPort.isGlobalAiReady()) {
            return false;
        }
        if (aiDraftRecord == null) {
            return true;
        }
        if (aiDraftRecord.getState() == EssayAiState.GENERATING
                || aiDraftRecord.getState() == EssayAiState.READY) {
            return false;
        }
        return aiDraftRecord.getAutoDecision() != EssayAiAutoDecision.SKIPPED_MEDIA;
    }

    private record ScaledRubric(
            List<RubricCriterionView> views,
            Map<String, BigDecimal> maxById,
            Map<String, String> descriptionById) {}

    private static ScaledRubric buildScaledRubric(JsonNode body, BigDecimal pointsMax) {
        List<RubricCriterionView> raw = parseRubric(body);
        if (raw.isEmpty()) {
            return new ScaledRubric(List.of(), Map.of(), Map.of());
        }
        Map<String, String> descById = new LinkedHashMap<>(raw.size());
        List<RubricScale.Weight> weights = new ArrayList<>(raw.size());
        boolean allValidWeights = pointsMax != null && pointsMax.signum() >= 0;
        for (RubricCriterionView r : raw) {
            if (r.id() != null) {
                descById.put(r.id(), r.description());
            }
            if (r.points() == null || r.points().signum() <= 0) {
                allValidWeights = false;
            } else {
                weights.add(new RubricScale.Weight(r.points()));
            }
        }
        if (!allValidWeights) {
            return new ScaledRubric(raw, Map.of(), descById);
        }
        RubricScale.Scale scale = RubricScale.of(pointsMax, weights);
        List<RubricCriterionView> views = new ArrayList<>(raw.size());
        Map<String, BigDecimal> maxById = new LinkedHashMap<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            RubricCriterionView r = raw.get(i);
            BigDecimal max = scale.max().get(i);
            views.add(new RubricCriterionView(r.id(), r.description(), r.points(), max));
            if (r.id() != null) {
                maxById.put(r.id(), max);
            }
        }
        return new ScaledRubric(views, maxById, descById);
    }

    private static GradingAssigneeRef toAssigneeRef(
            UUID assigneeId, Map<UUID, UserDetailSummary> assigneesById) {
        if (assigneeId == null) {
            return null;
        }
        UserDetailSummary detail = assigneesById.get(assigneeId);
        if (detail == null) {
            return null;
        }
        String fullName = (detail.fullName() != null && !detail.fullName().isBlank())
                ? detail.fullName()
                : detail.username();
        return new GradingAssigneeRef(fullName, detail.email());
    }

    private String resolveActorName(CurrentUser actor) {
        return userDirectory.findById(actor.id())
                .map(UserSummary::displayName)
                .orElse(actor.username());
    }

    private static String resolveGraderName(UUID graderId, Map<UUID, UserSummary> gradersById) {
        if (graderId == null) {
            return null;
        }
        UserSummary summary = gradersById.get(graderId);
        return summary != null ? summary.displayName() : null;
    }

    private static List<EssayCriterionScore> toCriteriaScores(List<EssayCriterionInput> inputs) {
        if (inputs == null) {
            return null;
        }
        List<EssayCriterionScore> list = new ArrayList<>(inputs.size());
        for (EssayCriterionInput in : inputs) {
            if (in == null) {
                throw new BusinessRuleException("ESSAY_CRITERIA_INVALID", null);
            }
            list.add(new EssayCriterionScore(in.id(), in.points(), in.comment()));
        }
        return List.copyOf(list);
    }

    private static List<RubricCriterionView> parseRubric(JsonNode body) {
        if (body == null || body.isMissingNode() || body.isNull()) {
            return List.of();
        }
        JsonNode rubricNode = body.path("rubric");
        if (!rubricNode.isArray() || rubricNode.isEmpty()) {
            return List.of();
        }
        List<RubricCriterionView> result = new ArrayList<>(rubricNode.size());
        for (JsonNode r : rubricNode) {
            BigDecimal pts = null;
            JsonNode ptsNode = r.path("points");
            if (ptsNode.isNumber()) {
                pts = ptsNode.decimalValue();
            } else if (ptsNode.isTextual()) {
                try {
                    pts = new BigDecimal(ptsNode.asText().trim());
                } catch (NumberFormatException ignored) {
                    pts = null;
                }
            }
            result.add(new RubricCriterionView(
                    textOrNull(r, "id"),
                    textOrNull(r, "description"),
                    pts));
        }
        return result;
    }

    private static String textOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || !node.hasNonNull(field)) {
            return null;
        }
        return node.get(field).asText();
    }

    private static Integer intOrNull(JsonNode node, String field) {
        if (node == null || node.isMissingNode() || !node.hasNonNull(field)) {
            return null;
        }
        return node.get(field).isNumber() ? node.get(field).asInt() : null;
    }

    private static UUID parseUuidOrNull(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
