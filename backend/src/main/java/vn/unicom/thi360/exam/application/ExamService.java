package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogCombinationView;
import vn.unicom.thi360.catalog.spi.CatalogItemView;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.catalog.spi.CatalogStatus;
import vn.unicom.thi360.exam.api.CreateExamRequest;
import vn.unicom.thi360.exam.api.DuplicateExamRequest;
import vn.unicom.thi360.exam.api.ExamAiEssayDraftResponse;
import vn.unicom.thi360.exam.api.ExamCheckSummary;
import vn.unicom.thi360.exam.api.ExamDetailResponse;
import vn.unicom.thi360.exam.api.ExamOverviewRequest;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.api.ExamStructureResponse;
import vn.unicom.thi360.exam.api.ExamSummaryResponse;
import vn.unicom.thi360.exam.api.ExamVersionResponse;
import vn.unicom.thi360.exam.api.LoadExamTemplateRequest;
import vn.unicom.thi360.exam.api.PersonRef;
import vn.unicom.thi360.exam.api.SuggestExamCodeResponse;
import vn.unicom.thi360.exam.api.StructureCombination;
import vn.unicom.thi360.exam.api.UpdateExamInfoRequest;
import vn.unicom.thi360.exam.api.UpdateExamStructureRequest;
import vn.unicom.thi360.exam.application.ExamBlockRefProjector.CodeResolver;
import vn.unicom.thi360.exam.application.ExamBlockRefProjector.ExamStructureSummary;
import vn.unicom.thi360.exam.application.structure.KindSaveGate;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamCheckStatus;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamKindProfile;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamQuota;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructure;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamStructureInvalidException;
import vn.unicom.thi360.exam.domain.ExamStructureOps;
import vn.unicom.thi360.exam.domain.ExamStructureValidator;
import vn.unicom.thi360.exam.domain.QuotaBasis;
import vn.unicom.thi360.exam.domain.ExamTemplate;
import vn.unicom.thi360.exam.domain.KnowledgeScope;
import vn.unicom.thi360.exam.domain.OptionKind;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.infrastructure.ExamBlockRefRepository;
import vn.unicom.thi360.exam.infrastructure.ExamKindProfileRepository;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.exam.infrastructure.ExamStructureProperties;
import vn.unicom.thi360.exam.infrastructure.ExamStructureRepository;
import vn.unicom.thi360.exam.spi.CombinationLookup;
import vn.unicom.thi360.exam.spi.ExamDeleteBlockReason;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.PageResponse;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.shared.idempotency.IdempotencyKeyId;
import vn.unicom.thi360.shared.idempotency.IdempotencyKeyRepository;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.shared.web.LocaleConfig;

/** Bài thi: tạo theo phạm vi, thông tin, mẫu, cấu trúc, nhân bản, danh sách (spec 5.2, 9.2). */
@Service
public class ExamService {

    private static final String EXAM_GROUP = "EXAM";
    private static final String SUBJECT_GROUP = "SUBJECT";
    private static final Set<String> SCOPES = Set.of("FULL", "PART", "SUBJECT");
    private static final Set<String> ALLOWED_SORT = Set.of(
            "code", "name", "status", "question_count", "duration_minutes", "max_score",
            "created_at", "updated_at");

    private final ExamRepository examRepository;
    private final ExamStructureRepository structureRepository;
    private final ExamBlockRefRepository blockRefRepository;
    private final ExamKindProfileRepository profileRepository;
    private final ExamTemplateService templateService;
    private final ExamBlockRefProjector blockRefProjector;
    private final ExamInstructionsPolicy instructionsPolicy;
    private final CatalogLookup catalogLookup;
    private final UserDirectory userDirectory;
    private final AuditRecorder auditRecorder;
    private final IdempotentCommand idempotentCommand;
    private final IdempotencyKeyRepository idempotencyKeys;
    private final CurrentUserProvider currentUserProvider;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final AppMessages messages;
    private final ExamCheckValidity checkValidity;
    private final ExamCheckJobStore checkJobs;
    private final ExamStructureProperties structureProperties;
    private final CombinationLookup combinationLookup;
    private final Clock clock;
    private final ExamListingService listings;
    private final TransactionTemplate transaction;
    private final KindSaveGate kindSaveGate;
    private final ExamScoringStore scoringStore;
    private final ExamDeletionPolicy deletionPolicy;
    public ExamService(
            ExamRepository examRepository,
            ExamStructureRepository structureRepository,
            ExamBlockRefRepository blockRefRepository,
            ExamKindProfileRepository profileRepository,
            ExamTemplateService templateService,
            ExamBlockRefProjector blockRefProjector,
            ExamInstructionsPolicy instructionsPolicy,
            CatalogLookup catalogLookup,
            UserDirectory userDirectory,
            AuditRecorder auditRecorder,
            IdempotentCommand idempotentCommand,
            IdempotencyKeyRepository idempotencyKeys,
            CurrentUserProvider currentUserProvider,
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            AppMessages messages,
            ExamCheckValidity checkValidity,
            ExamCheckJobStore checkJobs,
            ExamStructureProperties structureProperties,
            CombinationLookup combinationLookup,
            Clock clock,
            ExamListingService listings,
            PlatformTransactionManager transactionManager,
            KindSaveGate kindSaveGate,
            ExamScoringStore scoringStore,
            ExamDeletionPolicy deletionPolicy) {
        this.examRepository = examRepository;
        this.structureRepository = structureRepository;
        this.blockRefRepository = blockRefRepository;
        this.profileRepository = profileRepository;
        this.templateService = templateService;
        this.blockRefProjector = blockRefProjector;
        this.instructionsPolicy = instructionsPolicy;
        this.catalogLookup = catalogLookup;
        this.userDirectory = userDirectory;
        this.auditRecorder = auditRecorder;
        this.idempotentCommand = idempotentCommand;
        this.idempotencyKeys = idempotencyKeys;
        this.currentUserProvider = currentUserProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.messages = messages;
        this.checkValidity = checkValidity;
        this.checkJobs = checkJobs;
        this.structureProperties = structureProperties;
        this.combinationLookup = combinationLookup;
        this.clock = clock;
        this.listings = listings;
        this.transaction = new TransactionTemplate(transactionManager);
        this.kindSaveGate = kindSaveGate;
        this.scoringStore = scoringStore;
        this.deletionPolicy = deletionPolicy;
    }
    private ExamStructureCodec codec() {
        return new ExamStructureCodec(objectMapper);
    }

    /** Structure rules of a kind (plan B1 P-3); null for a kind without them or without a profile. */
    private ExamKindStructureRules kindRules(UUID kindItemId) {
        return kindItemId == null ? null
                : profileRepository.findById(kindItemId).map(ExamKindProfile::getStructureRules).orElse(null);
    }

    private static ExamKindStructureRules rulesOf(ExamKindProfile profile) {
        return profile == null ? null : profile.getStructureRules();
    }

    // ================================================================ tra cứu

    @Transactional(readOnly = true)
    public PageResponse<ExamSummaryResponse> listExams(String q, String kind, String subject,
            String scope, String status, Boolean hasEssay, Boolean hasEnglishOption,
            String checkStatus, Boolean hasUnpublishedChanges, PageQuery pageQuery) {
        StringBuilder where = new StringBuilder(" WHERE e.deleted_at IS NULL");
        List<Object> params = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            where.append(" AND (e.code ILIKE ? OR e.name ILIKE ?)");
            String like = "%" + escapeLike(q.trim()) + "%";
            params.add(like);
            params.add(like);
        }
        if (kind != null && !kind.isBlank()) {
            where.append(" AND k.code_normalized = ?");
            params.add(normalizeCode(kind));
        }
        if (subject != null && !subject.isBlank()) {
            where.append(" AND s.code_normalized = ?");
            params.add(normalizeCode(subject));
        }
        if (scope != null && !scope.isBlank()) {
            where.append(" AND e.scope = ?");
            params.add(scope.trim().toUpperCase(Locale.ROOT));
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND e.status = ?");
            params.add(status.trim().toUpperCase(Locale.ROOT));
        }
        if (hasEssay != null) {
            where.append(" AND e.has_essay = ?");
            params.add(hasEssay);
        }
        if (hasEnglishOption != null) {
            where.append(" AND e.has_english_option = ?");
            params.add(hasEnglishOption);
        }
        if (hasUnpublishedChanges != null) {
            where.append(" AND e.has_unpublished_changes = ?");
            params.add(hasUnpublishedChanges);
        }

        String joins = " FROM exam.exam e"
                + " LEFT JOIN catalog.catalog_item k ON k.id = e.kind_item_id"
                + " LEFT JOIN catalog.catalog_item s ON s.id = e.subject_item_id";
        if (checkStatus != null && !checkStatus.isBlank()) {
            String wanted = checkStatus.trim().toUpperCase(Locale.ROOT);
            try {
                ExamCheckStatus.valueOf(wanted);
            } catch (IllegalArgumentException ex) {
                throw new ValidationException(List.of(new FieldError("checkStatus",
                        "INVALID_CHECK_STATUS", messages.get("validation.exam.checkStatus.invalid"))));
            }
            // Trạng thái hiệu lực làm vị từ DB (spec 5.4, B5): cùng phép so như
            // ExamCheckValidity.assess — hash cấu trúc, snapshot cấu hình, revision profile,
            // revision danh mục và từng source revision đã lưu. Count và trang đều dùng
            // predicate này nên trang nhỏ không vật liệu hóa danh sách id trong Java.
            joins += " LEFT JOIN exam.exam_structure es ON es.exam_id = e.id"
                    + " LEFT JOIN exam.exam_kind_profile kp ON kp.exam_item_id = e.kind_item_id"
                    + " LEFT JOIN exam.exam_check_run cr ON cr.exam_id = e.id";
            where.append(" AND (CASE WHEN cr.id IS NULL OR NOT " + checkValidity.setupMatches("cr", "e")
                    + " THEN CASE WHEN e.check_status = 'UNCHECKED' THEN 'UNCHECKED'"
                    + " ELSE 'NEEDS_RECHECK' END"
                    + " WHEN es.structure_hash IS NULL"
                    + " OR es.structure_hash IS DISTINCT FROM cr.structure_hash"
                    + " THEN 'NEEDS_RECHECK'"
                    + " WHEN NOT " + checkValidity.configMatches("cr", "e")
                    + " OR cr.profile_revision IS DISTINCT FROM kp.revision"
                    + " OR cr.catalog_revision IS DISTINCT FROM ?"
                    + " THEN 'NEEDS_RECHECK'"
                    + " WHEN EXISTS (SELECT 1 FROM jsonb_each_text(cr.source_revisions) sr"
                    + " LEFT JOIN questionbank.question_source_revision qs"
                    + " ON qs.subject_item_id = sr.key::uuid"
                    + " WHERE sr.value::bigint IS DISTINCT FROM COALESCE(qs.revision, 0))"
                    + " THEN 'NEEDS_RECHECK'"
                    + " WHEN " + checkValidity.rulesChanged("cr") + " THEN 'NEEDS_RECHECK'"
                    + " ELSE cr.result->>'status' END) = ?");
            params.add(catalogLookup.revision());
            params.add(wanted);
        }

        String base = joins + where;
        Long total = jdbcTemplate.queryForObject("SELECT COUNT(*)" + base, Long.class,
                params.toArray());
        String orderBy = orderClause(pageQuery);
        List<Object> dataParams = new ArrayList<>(params);
        dataParams.add(pageQuery.size());
        dataParams.add((long) pageQuery.page() * pageQuery.size());
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT e.id, e.code, e.name, e.scope, e.status, e.serving_version,"
                        + " e.has_unpublished_changes, e.question_count, e.has_essay,"
                        + " e.has_english_option, e.combination_count, e.duration_minutes,"
                        + " e.max_score, e.check_status, e.check_issue_count, e.checked_at,"
                        + " e.updated_at, e.updated_by, e.part_code, e.part_codes, s.code AS subject_code,"
                        + " e.timing, e.reference_max, e.practice_scoring, e.revision,"
                        + " e.kind_item_id, k.code AS kind_code,"
                        + " k.name_vi AS kind_vi, k.name_en AS kind_en" + base + orderBy
                        + " LIMIT ? OFFSET ?",
                dataParams.toArray());

        Map<UUID, PersonRef> people = peopleOf(rows);
        List<UUID> rowIds = rows.stream().map(r -> (UUID) r.get("id")).toList();
        Map<UUID, String> checkStatuses = checkValidity.statuses(rowIds);
        Map<UUID, ExamDeleteBlockReason> deleteBlockReasons = deletionPolicy.blockReasons(rowIds);
        Map<UUID, ExamBlockRefProjector.ExamListSummary> listSummaries = summarizeListRows(rows, rowIds);
        boolean english = isEnglish();
        List<ExamSummaryResponse> items = rows.stream()
                .map(r -> {
                    UUID id = (UUID) r.get("id");
                    return toSummary(r, people, english, checkStatuses.get(id), deleteBlockReasons.get(id),
                            listSummaries.get(id));
                })
                .toList();
        int totalPages = total == null || total == 0 ? 0
                : (int) ((total + pageQuery.size() - 1) / pageQuery.size());
        return new PageResponse<>(items, pageQuery.page(), pageQuery.size(),
                total == null ? 0 : total, totalPages);
    }

    private String orderClause(PageQuery pageQuery) {
        StringBuilder sb = new StringBuilder(" ORDER BY ");
        var sort = pageQuery.sort();
        if (sort == null || sort.isUnsorted()) {
            return " ORDER BY e.updated_at DESC, e.id";
        }
        boolean first = true;
        for (var order : sort) {
            String column = order.getProperty().toLowerCase(Locale.ROOT);
            if (!ALLOWED_SORT.contains(column)) {
                continue;
            }
            if (!first) {
                sb.append(", ");
            }
            sb.append("e.").append(column).append(order.isAscending() ? " ASC" : " DESC");
            first = false;
        }
        if (first) {
            sb.append("e.updated_at DESC");
        }
        sb.append(", e.id");
        return sb.toString();
    }

    private Map<UUID, PersonRef> peopleOf(List<Map<String, Object>> rows) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (Map<String, Object> r : rows) {
            Object by = r.get("updated_by");
            if (by instanceof UUID id) {
                ids.add(id);
            }
        }
        Map<UUID, PersonRef> people = new LinkedHashMap<>();
        if (!ids.isEmpty()) {
            userDirectory.findByIds(ids).forEach((id, u) ->
                    people.put(id, new PersonRef(id, u.displayName())));
        }
        return people;
    }

    private static List<String> listedPartCodes(Object column, String partCode) {
        try {
            if (column instanceof java.sql.Array array && array.getArray() instanceof String[] codes
                    && codes.length > 0) {
                return List.of(codes);
            }
        } catch (java.sql.SQLException ex) {
            throw new IllegalStateException("part_codes is not readable", ex);
        }
        return partCode == null ? List.of() : List.of(partCode);
    }

    private Map<UUID, ExamBlockRefProjector.ExamListSummary> summarizeListRows(
            List<Map<String, Object>> rows, List<UUID> rowIds) {
        if (rowIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<ExamPart>> partsByExam = loadWorkingParts(rowIds);
        boolean needsSubjects = false;
        boolean needsCombinations = false;
        for (List<ExamPart> parts : partsByExam.values()) {
            for (ExamPart part : parts) {
                if (part == null) {
                    continue;
                }
                if (part.codeSource() != null) {
                    needsCombinations = true;
                }
                if (part.participation() != null
                        && part.participation().mode() == vn.unicom.thi360.exam.domain.ParticipationMode.CHOICE) {
                    for (ExamPartOption option : part.options()) {
                        if (option != null && option.kind() == OptionKind.SUBJECT) {
                            needsSubjects = true;
                        }
                    }
                }
            }
        }
        Map<String, CatalogItemView> subjectsByCode = new LinkedHashMap<>();
        if (needsSubjects) {
            for (CatalogItemView item : catalogLookup.listGroupItems(SUBJECT_GROUP)) {
                if (item.code() != null && !item.code().isBlank()) {
                    subjectsByCode.putIfAbsent(item.code().trim().toUpperCase(Locale.ROOT), item);
                }
            }
        }
        Map<UUID, List<CatalogCombinationView>> combinationsByKind = new LinkedHashMap<>();
        if (needsCombinations) {
            for (CatalogCombinationView combo : catalogLookup.listCurrentCombinations("SUBJECT_COMBINATION")) {
                if (combo.examItemId() != null) {
                    combinationsByKind.computeIfAbsent(combo.examItemId(), ignored -> new ArrayList<>()).add(combo);
                }
            }
        }
        Map<UUID, ExamBlockRefProjector.ExamListSummary> result = new LinkedHashMap<>(rows.size() * 2);
        for (Map<String, Object> r : rows) {
            UUID id = (UUID) r.get("id");
            UUID kindItemId = (UUID) r.get("kind_item_id");
            String timing = (String) r.get("timing");
            Integer durationMinutes = (Integer) r.get("duration_minutes");
            result.put(id, blockRefProjector.summarizeForList(
                    timing,
                    durationMinutes,
                    partsByExam.getOrDefault(id, List.of()),
                    subjectsByCode,
                    kindItemId == null ? List.of() : combinationsByKind.getOrDefault(kindItemId, List.of())));
        }
        return result;
    }

    private Map<UUID, List<ExamPart>> loadWorkingParts(List<UUID> examIds) {
        UUID[] idArray = examIds.toArray(UUID[]::new);
        Map<UUID, List<ExamPart>> partsByExam = new LinkedHashMap<>(examIds.size() * 2);
        ExamStructureCodec codec = codec();
        jdbcTemplate.query(
                "SELECT exam_id, parts::text AS parts FROM exam.exam_structure WHERE exam_id = ANY(?)",
                ps -> ps.setArray(1, ps.getConnection().createArrayOf("uuid", idArray)),
                rs -> {
                    UUID examId = rs.getObject("exam_id", UUID.class);
                    String json = rs.getString("parts");
                    if (examId != null && json != null && !json.isBlank()) {
                        partsByExam.put(examId, codec.read(json).parts());
                    }
                });
        return partsByExam;
    }

    private ExamSummaryResponse toSummary(Map<String, Object> r, Map<UUID, PersonRef> people,
            boolean english, String checkStatus, ExamDeleteBlockReason deleteBlockReason,
            ExamBlockRefProjector.ExamListSummary listSummary) {
        String kindName = english && r.get("kind_en") != null && !((String) r.get("kind_en")).isBlank()
                ? (String) r.get("kind_en") : (String) r.get("kind_vi");
        UUID updatedBy = (UUID) r.get("updated_by");
        return new ExamSummaryResponse(
                (UUID) r.get("id"),
                (String) r.get("code"),
                (String) r.get("name"),
                (String) r.get("kind_code"),
                kindName,
                (String) r.get("scope"),
                (String) r.get("part_code"),
                listedPartCodes(r.get("part_codes"), (String) r.get("part_code")),
                (String) r.get("subject_code"),
                (String) r.get("status"),
                (Integer) r.get("serving_version"),
                Boolean.TRUE.equals(r.get("has_unpublished_changes")),
                ((Number) r.get("question_count")).intValue(),
                Boolean.TRUE.equals(r.get("has_essay")),
                Boolean.TRUE.equals(r.get("has_english_option")),
                ((Number) r.get("combination_count")).intValue(),
                (String) r.get("timing"),
                "SHARED".equals(r.get("timing")) ? (Integer) r.get("duration_minutes") : null,
                (BigDecimal) r.get("max_score"),
                (BigDecimal) r.get("reference_max"),
                (String) r.get("practice_scoring"),
                new ExamCheckSummary(checkStatus,
                        ((Number) r.get("check_issue_count")).intValue(),
                        toInstant(r.get("checked_at"))),
                0,
                toInstant(r.get("updated_at")),
                people.get(updatedBy),
                ((Number) r.get("revision")).longValue(),
                deleteBlockReason == null,
                deleteBlockReason == null ? null : deleteBlockReason.code(),
                listSummary == null ? null : listSummary.totalDurationMinutes(),
                listSummary == null ? List.of() : listSummary.choiceParts());
    }

    private static Instant toInstant(Object value) {
        if (value instanceof Instant i) {
            return i;
        }
        if (value instanceof java.sql.Timestamp t) {
            return t.toInstant();
        }
        return null;
    }

    @Transactional(readOnly = true)
    public ExamDetailResponse getExamDetail(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = workingDocument(examId);
        return toDetail(exam, doc);
    }

    @Transactional(readOnly = true)
    public ExamStructureResponse getExamStructure(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = workingDocument(examId);
        return structureResponse(examId, doc, exam.getRevision());
    }

    private ExamStructureResponse structureResponse(UUID examId, ExamStructureDocument doc, long revision) {
        ExamStructureDocument presented = ExamStructurePresentation.withPositionRanges(doc);
        Exam exam = requireExam(examId);
        List<CatalogCombinationView> current = combinationLookup.listCombinations(exam.getKindItemId());
        List<StructureCombination> combinations = new ArrayList<>();
        for (ExamPart part : doc.parts()) {
            if (part.codeSource() == null) {
                continue;
            }
            String branch = part.codeSource().branch();
            Set<String> subjects = new java.util.HashSet<>();
            part.subjectPool().forEach(section -> subjects.add(section.subjectCode()));
            for (CatalogCombinationView value : current) {
                if (branch != null && (value.branch() == null || !branch.equals(value.branch().name()))) {
                    continue;
                }
                combinations.add(new StructureCombination(part.id(), value.itemCode(), value.itemNameVi(), value.itemNameEn(),
                        value.examItemCode(), value.subjectCodes(),
                        value.subjectCodes().stream().filter(code -> !subjects.contains(code)).toList()));
            }
        }
        return new ExamStructureResponse(examId, presented.parts(), revision, presented.examQuotas(), combinations, null);
    }

    /** Mã gợi ý <KIND>-<F|P|S>-[PHẦN|MÔN-]<seq:03d>: số tiếp theo chưa dùng trong cùng tiền tố. */
    @Transactional(readOnly = true)
    public SuggestExamCodeResponse suggestExamCode(String kindCode, String scope, List<String> partCodes,
            String subjectCode) {
        StringBuilder prefix = new StringBuilder();
        prefix.append(normalizeCode(kindCode).toUpperCase(Locale.ROOT)).append('-')
                .append(scopeLetter(scope)).append('-');
        if ("PART".equalsIgnoreCase(scope) && partCodes != null) {
            // Một đoạn cho mỗi phần đã chọn (UNI-3060): HSA-P-TOAN-VAN-001.
            for (String partCode : partCodes) {
                if (partCode != null && !partCode.isBlank()) prefix.append(cleanSegment(partCode)).append('-');
            }
        }
        if ("SUBJECT".equalsIgnoreCase(scope) && subjectCode != null && !subjectCode.isBlank()) {
            prefix.append(cleanSegment(subjectCode)).append('-');
        }
        String prefixStr = prefix.toString();
        Integer next = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(CAST(SUBSTRING(e.code_normalized FROM ?) AS bigint)), 0) + 1"
                        + " FROM exam.exam e"
                        + " WHERE e.deleted_at IS NULL"
                        + " AND LEFT(e.code_normalized, ?) = ?"
                        + " AND SUBSTRING(e.code_normalized FROM ?) ~ '^[0-9]{3,9}$'",
                Integer.class,
                prefixStr.length() + 1,
                prefixStr.length(),
                prefixStr.toLowerCase(Locale.ROOT),
                prefixStr.length() + 1);
        return new SuggestExamCodeResponse(prefixStr + String.format("%03d", next == null ? 1 : next));
    }

    private static String cleanSegment(String code) {
        return code.trim().replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
    }

    private static String scopeLetter(String scope) {
        if (scope == null) {
            return "F";
        }
        return switch (scope.trim().toUpperCase(Locale.ROOT)) {
            case "PART" -> "P";
            case "SUBJECT" -> "S";
            default -> "F";
        };
    }

    // ================================================================ lệnh ghi

    /** POST /exams — bắt buộc Idempotency-Key, phạm vi khóa exam.create. */
    @Transactional
    public ExamDetailResponse createExam(String idempotencyKey, CreateExamRequest request) {
        return idempotentCommand.execute(idempotencyKey, "exam.create", request,
                new com.fasterxml.jackson.core.type.TypeReference<ExamDetailResponse>() {},
                () -> doCreate(request));
    }

    private ExamDetailResponse doCreate(CreateExamRequest request) {
        Instant now = Instant.now(clock);
        UUID actor = actorId();
        String code = requireCode(request.code());

        CatalogItemView kindItem = requireKindItem(request.kind());
        ExamKindProfile profile = profileRepository.findById(kindItem.id()).orElse(null);
        ScopeChoice scopeChoice = resolveScope(kindItem, profile, request.scope(),
                requestedPartCodes(request.partCodes(), request.partCode()), request.subjectCode());

        String buildMode = requireBuildMode(
                request.buildMode() == null ? "STANDARD" : request.buildMode(), scopeChoice.scope());
        ScopeStructure loaded = loadScopeStructure(kindItem.code(), profile, scopeChoice, buildMode);
        boolean subjectPart = loaded.subjectPart();
        ExamTemplate template = loaded.template();
        ExamStructureDocument doc;
        String templateCode = null;
        if (template != null) {
            doc = loaded.doc();
            ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), rulesOf(profile));
            templateCode = template.getCode();
        } else {
            doc = emptyOverviewStructure(request.overview(), scopeChoice.subjectCode());
        }
        String baseTiming = template != null && template.getTiming() != null
                ? template.getTiming() : profile != null ? profile.getTiming() : "PER_PART";
        ExamNavigationRules.Resolved navResolved = ExamNavigationRules.resolve(
                kindItem.code(), scopeChoice.subjectCode(), doc, baseTiming, null,
                request.timing(), request.navigationMode(), messages);
        String timing = navResolved.timing();
        String navigationMode = navResolved.navigationMode();
        Integer overviewDuration = null;
        if (template != null && request.overview() != null) {
            List<ExamOverviewRequest.Row> rows = request.overview();
            if ("SHARED".equals(timing) && "REVIEW".equals(buildMode)) {
                // A review has one shared clock and the screen repeats the exam duration on its single part row
                // (SHARED_PART_DURATION): that positive part-row duration belongs to the exam, not the part. Section
                // rows and a negative duration stay as sent, so the overview validation still rejects them.
                Predicate<ExamOverviewRequest.Row> screenDuration = row -> row != null && row.sectionId() == null
                        && row.durationMinutes() != null && row.durationMinutes() > 0;
                overviewDuration = rows.stream().filter(screenDuration)
                        .map(ExamOverviewRequest.Row::durationMinutes).findFirst().orElse(null);
                rows = rows.stream().map(row -> !screenDuration.test(row) ? row
                        : new ExamOverviewRequest.Row(row.partId(), row.sectionId(), row.partCode(),
                                row.subjectCode(), row.questionCount(), null, row.maxPoints())).toList();
            }
            doc = ExamOverview.apply(doc, rows);
            ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), rulesOf(profile));
        }
        if (template == null) {
            ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), rulesOf(profile));
            validateStructureReferences(doc);
        }

        Integer partDurationSum = ExamNavigationRules.sumPartDurations(doc);
        if ("SHARED".equals(timing) && !"SHARED".equals(baseTiming)) {
            doc = ExamNavigationRules.clearPartDurations(doc);
        }

        Integer duration = "PER_PART".equals(timing) && "SHARED".equals(baseTiming) ? null
                : request.durationMinutes() != null ? request.durationMinutes()
                : overviewDuration != null ? overviewDuration
                : "SHARED".equals(timing) && !"SHARED".equals(baseTiming) && partDurationSum != null ? partDurationSum
                : subjectPart ? loaded.partDuration()
                : template != null ? loaded.templateDuration() : null;
        boolean review = "REVIEW".equals(buildMode);
        // A review exam sets its question count, duration and scale on the structure screen (uniworkos 1771): it is
        // created without them, and the check (INFO_MISSING) blocks publishing until a SHARED one has a duration.
        if (!review) requireSharedDuration(timing, duration);
        // A review exam scores LINEAR (BE spec D11) with no profile scale: no scale entered gives no maximum.
        BigDecimal maxScore = review ? request.maxScore()
                : request.maxScore() != null ? request.maxScore()
                : subjectPart ? loaded.partMaxPoints()
                : template != null && loaded.templateMaxScore() != null ? loaded.templateMaxScore()
                : profile != null ? profile.getMaxScore() : null;
        if (maxScore != null && maxScore.signum() <= 0) {
            throw new BusinessRuleException(ExamErrorCodes.MAX_SCORE_INVALID,
                    messages.get(ExamErrorCodes.MAX_SCORE_INVALID));
        }

        Integer structureYear = template != null ? template.getStructureYear() : null;
        Integer matrixYear = template != null ? template.getMatrixYear() : null;
        boolean yearsConfirmed = structureYear == null || structureYear.equals(matrixYear);

        Exam exam = new Exam(Ids.newId(), code, request.name().trim(), kindItem.id(),
                scopeChoice.scope(), timing, duration, maxScore,
                review ? "LINEAR" : profile != null ? profile.getPracticeScoring() : "RAW", now, actor);
        exam.setBuildMode(buildMode);
        exam.applyScoringProfile(review ? maxScore : subjectPart ? null
                        : scopedReferenceMax(profile, scopeChoice.scope(), maxScore),
                review ? "LINEAR" : subjectPart ? "RAW" : profile.getPracticeScoring());
        exam.updateInfo(code, request.name().trim(),
                blankToNull(request.description()), instructionsPolicy.check(request.instructions()),
                duration, maxScore, actor, now);
        exam.changeScope(kindItem.id(), scopeChoice.scope(), scopeChoice.partCodes(),
                scopeChoice.subjectItemId(), structureYear, matrixYear, yearsConfirmed,
                templateCode, timing, duration, maxScore, actor, now);
        exam.setNavigationMode(navigationMode);
        exam.markStructureChanged(actor, now);
        try {
            exam = examRepository.saveAndFlush(exam);
        } catch (DataIntegrityViolationException ex) {
            throw codeTaken();
        }
        doc = scoringStore.sync(exam, null, doc,
                template != null ? ExamScoringStore.Change.TEMPLATE : ExamScoringStore.Change.EDIT, actor, now);
        ExamStructureSummary summary = summarize(exam, doc);
        exam.applyStructureSummary(summary.questionCount(), summary.hasEssay(),
                summary.hasEnglishOption(), summary.combinationCount());

        structureRepository.save(new ExamStructure(exam.getId(), codec().writeParts(doc),
                codec().writeQuotas(doc.examQuotas()), hash(doc), null, false, actor, now));
        rewriteBlockRefs(exam.getId(), doc);

        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.CREATE")
                .transition(exam.getId())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .after(Map.of("kind", kindItem.code(),
                        "scope", scopeChoice.scope(),
                        "partCodes", scopeChoice.partCodes(),
                        "templateCode", templateCode == null ? "" : templateCode))
                .build());
        return toDetail(examRepository.findById(exam.getId()).orElse(exam), doc);
    }

    private ExamStructureDocument emptyOverviewStructure(List<ExamOverviewRequest.Row> rows, String subjectCode) {
        if (rows == null) return new ExamStructureDocument(List.of());
        List<ExamPart> parts = new ArrayList<>();
        for (ExamOverviewRequest.Row row : rows) {
            String subject = row.subjectCode() != null ? row.subjectCode() : subjectCode;
            List<ExamSection> sections = subject == null ? List.of()
                    : List.of(new ExamSection(row.sectionId(), subject, row.questionCount(),
                            null, null, null, null, List.of()));
            parts.add(new ExamPart(row.partId(), null, row.partCode(), row.durationMinutes(),
                    row.questionCount(), null, null, null, row.maxPoints(), sections, List.of()));
        }
        return ExamStructureOps.assignMissingIds(new ExamStructureDocument(parts));
    }

    /**
     * Chọn một hoặc nhiều phần của mẫu môn (UNI-3060), giữ thứ tự của mẫu. Chỉ tiêu theo lệnh ({@code PROMPT}) là
     * tổng của cả môn nên không đi theo phần: bỏ khỏi mọi section của các phần được chọn, còn chỉ tiêu các basis khác giữ nguyên (UNI-2690; số lệnh
     * theo mạch sẽ có phần khi FU-VSAT-STRAND-SCOPE xong bản đồ). Cắt bên ngoài và đường so mẫu cùng đi qua
     * phương thức hai tham số này nên hai phía luôn giống nhau.
     */
    private ExamStructureDocument selectSubjectParts(ExamStructureDocument doc, List<String> partCodes) {
        List<ExamPart> parts = doc.parts().stream()
                .filter(p -> p.order() != null && partCodes.contains("P" + p.order()))
                .toList();
        if (parts.size() != partCodes.size()) {
            throw new BusinessRuleException(ExamErrorCodes.PART_NOT_FOUND,
                    messages.get(ExamErrorCodes.PART_NOT_FOUND));
        }
        return new ExamStructureDocument(parts.stream().map(this::withoutPromptQuotas).toList());
    }

    private ExamPart withoutPromptQuotas(ExamPart part) {
        List<ExamPartOption> options = part.options().stream()
                .map(this::withoutPromptQuotas).toList();
        List<ExamSection> sections = part.sections().stream()
                .map(this::withoutPromptQuotas).toList();
        List<ExamSection> subjectPool = part.subjectPool().stream()
                .map(this::withoutPromptQuotas).toList();
        if (options.equals(part.options()) && sections.equals(part.sections())
                && subjectPool.equals(part.subjectPool())) {
            return part;
        }
        return new ExamPart(part.id(), part.order(), part.name(), part.durationMinutes(),
                part.questionCount(), part.questionCountOnPaper(), part.questionCountRequired(),
                part.participation(), part.maxPoints(), sections, options, subjectPool,
                part.codeSource(), part.displaySegments());
    }

    private ExamPartOption withoutPromptQuotas(ExamPartOption option) {
        List<ExamSection> sections = option.sections().stream()
                .map(this::withoutPromptQuotas).toList();
        if (sections.equals(option.sections())) {
            return option;
        }
        return new ExamPartOption(option.id(), option.kind(), option.code(), option.name(),
                option.chooseSubjects(), option.countsByPick(), sections, option.blocks(),
                option.expertConfirmed());
    }

    private ExamSection withoutPromptQuotas(ExamSection section) {
        if (section.topicQuotas().stream().noneMatch(q -> q.basis() == QuotaBasis.PROMPT)) {
            return section;
        }
        return new ExamSection(section.id(), section.subjectCode(), section.questionCount(),
                section.knowledgeScope(), section.answerQuotas(), section.matrix(),
                section.choiceGroup(), section.blocks(),
                section.topicQuotas().stream()
                        .filter(q -> q.basis() != QuotaBasis.PROMPT).toList(),
                section.audioRequirement(), section.mapidMode(), section.mapidRules(),
                section.mixBlocks(), section.layoutMode(), section.topicMatrix());
    }

    private ExamStructureDocument reviewSubject(ExamStructureDocument doc, String subjectCode) {
        return new ExamStructureDocument(doc.parts().stream().map(part -> new ExamPart(
                part.id(), part.order(), part.name(), part.durationMinutes(), part.questionCount(),
                part.questionCountOnPaper(), part.questionCountRequired(), part.participation(),
                part.maxPoints(), part.sections().stream().map(section -> new ExamSection(
                        section.id(), subjectCode, section.questionCount(), section.knowledgeScope(),
                        section.answerQuotas(), section.matrix(), section.choiceGroup(), section.blocks(),
                        section.topicQuotas(), section.audioRequirement(), section.mapidMode(),
                        section.mapidRules(), section.mixBlocks(), section.layoutMode(),
                        section.topicMatrix())).toList(), part.options(),
                part.subjectPool(), part.codeSource(), part.displaySegments())).toList(), doc.examQuotas());
    }

    /** PATCH /exams/{id} — sửa thông tin; đổi phạm vi → nạp lại mẫu theo quy tắc spec 5.2. */
    @Transactional
    public ExamDetailResponse updateExamInfo(UUID examId, UpdateExamInfoRequest request) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        if (request.practiceScoring() != null && !Set.of("RAW", "LINEAR").contains(request.practiceScoring())) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
        boolean modeRequested = request.buildMode() != null;
        if (modeRequested && !Set.of("STANDARD", "REVIEW").contains(request.buildMode())) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
        Map<String, Object> before = examInfoSnapshot(exam);
        Instant now = Instant.now(clock);
        UUID actor = actorId();

        boolean scopeRequested = request.kind() != null || request.scope() != null
                || request.partCode() != null || request.partCodes() != null || request.subjectCode() != null
                || request.structureYear() != null || request.matrixYear() != null;
        // A buildMode change replaces the working structure like a scope change (UNI-2751): same
        // template-load path, same confirmReplace / EXAM_SCOPE_LOCKED rules; unchanged buildMode
        // without scope fields skips catalog lookups so plain metadata edits stay independent.
        boolean requestedModeChanged = modeRequested
                && !Objects.equals(request.buildMode(), exam.getBuildMode());
        boolean scopeChanged = false;
        if (scopeRequested || requestedModeChanged) {
            CatalogItemView kindItem = request.kind() != null ? requireKindItem(request.kind())
                    : catalogLookup.findItem(exam.getKindItemId())
                            .orElseThrow(() -> examNotFound(examId));
            String scope = request.scope() != null ? request.scope().trim().toUpperCase(Locale.ROOT)
                    : exam.getScope();
            List<String> requestedParts = requestedPartCodes(request.partCodes(), request.partCode());
            List<String> partCodes = requestedParts.isEmpty() ? exam.getPartCodes() : requestedParts;
            String subjectCode = request.subjectCode() != null ? request.subjectCode().trim()
                    : subjectCodeOf(exam.getSubjectItemId());
            Integer structureYear = request.structureYear() != null ? request.structureYear()
                    : exam.getStructureYear();
            Integer matrixYear = request.matrixYear() != null ? request.matrixYear()
                    : exam.getMatrixYear();
            scopeChanged = requestedModeChanged
                    || !Objects.equals(kindItem.id(), exam.getKindItemId())
                    || !Objects.equals(scope, exam.getScope())
                    || ("PART".equals(scope) && !Objects.equals(partCodes, exam.getPartCodes()))
                    || !Objects.equals(subjectItemOf(subjectCode), exam.getSubjectItemId())
                    || !Objects.equals(structureYear, exam.getStructureYear())
                    || !Objects.equals(matrixYear, exam.getMatrixYear());
            if (scopeChanged) {
                if (exam.getServingVersion() != null) {
                    throw new ConflictException(ExamErrorCodes.SCOPE_LOCKED,
                            messages.get(ExamErrorCodes.SCOPE_LOCKED));
                }
                ExamKindProfile profile = profileRepository.findById(kindItem.id()).orElse(null);
                ScopeChoice choice = resolveScope(kindItem, profile, scope, partCodes, subjectCode);
                String mode = requireBuildMode(
                        modeRequested ? request.buildMode()
                                : "SUBJECT".equals(choice.scope()) ? exam.getBuildMode() : "STANDARD",
                        choice.scope());
                rejectRawReview(request.practiceScoring(), mode);
                ExamStructure structure = structureRepository.findById(examId).orElse(null);
                if (structure != null && structure.isEdited()
                        && !Boolean.TRUE.equals(request.confirmReplace())) {
                    throw new ConflictException(ExamErrorCodes.REPLACE_CONFIRM,
                            messages.get(ExamErrorCodes.REPLACE_CONFIRM));
                }
                // H41 (BE-21): same dedicated PART lookup as doCreate.
                ScopeStructure loaded = loadScopeStructure(kindItem.code(), profile, choice, mode);
                boolean subjectPart = loaded.subjectPart();
                ExamTemplate template = loaded.template();
                ExamStructureDocument doc = template != null ? loaded.doc() : new ExamStructureDocument(List.of());
                ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), rulesOf(profile));
                String baseTiming = template != null && template.getTiming() != null
                        ? template.getTiming() : profile.getTiming();
                ExamNavigationRules.Resolved navResolved = ExamNavigationRules.resolve(
                        kindItem.code(), choice.subjectCode(), doc, baseTiming, exam.getNavigationMode(),
                        request.timing(), request.navigationMode(), messages);
                String timing = navResolved.timing();
                Integer partDurationSum = ExamNavigationRules.sumPartDurations(doc);
                if ("SHARED".equals(timing) && !"SHARED".equals(baseTiming)) {
                    doc = ExamNavigationRules.clearPartDurations(doc);
                }
                Integer duration = "PER_PART".equals(timing) && "SHARED".equals(baseTiming) ? null
                        : request.durationMinutes() != null ? request.durationMinutes()
                        : "SHARED".equals(timing) && !"SHARED".equals(baseTiming) && partDurationSum != null ? partDurationSum
                        : subjectPart ? loaded.partDuration()
                        : template != null ? loaded.templateDuration() : null;
                boolean review = "REVIEW".equals(mode);
                BigDecimal maxScore = review ? request.maxScore()
                        : subjectPart ? loaded.partMaxPoints()
                        : template != null && loaded.templateMaxScore() != null ? loaded.templateMaxScore()
                        : profile.getMaxScore();
                if (!review) requireSharedDuration(timing, duration);
                String rebuiltScoring = review ? "LINEAR" : subjectPart ? "RAW" : profile.getPracticeScoring();
                requireScoringConfirmation(request, rebuiltScoring);
                exam.applyScoringProfile(review ? maxScore : subjectPart ? null
                                : scopedReferenceMax(profile, choice.scope(),
                                        request.maxScore() != null ? request.maxScore() : maxScore),
                        rebuiltScoring);
                exam.setBuildMode(mode);
                exam.changeScope(kindItem.id(), choice.scope(), choice.partCodes(),
                        choice.subjectItemId(),
                        template != null ? template.getStructureYear() : structureYear,
                        template != null ? template.getMatrixYear() : matrixYear,
                        template == null || template.getStructureYear() == null
                                || template.getStructureYear().equals(template.getMatrixYear()),
                        template != null ? template.getCode() : null,
                        timing, duration, maxScore,
                        actor, now);
                exam.setNavigationMode(navResolved.navigationMode());
                writeStructure(exam, doc, false, actor, now, ExamScoringStore.Change.TEMPLATE);
                // A check still running for the old setup must not finish into the new flow (uniworkos 1772).
                checkJobs.abandonRunning(examId, now);
            }
        }
        boolean navUpdated = false;
        Integer updatedDuration = null;
        if (!scopeChanged) {
            if (!"RAW".equals(exam.getPracticeScoring())) {
                rejectRawReview(request.practiceScoring(), exam.getBuildMode());
            }
            requireScoringConfirmation(request, exam.getPracticeScoring());
            if (request.timing() != null || request.navigationMode() != null) {
                ExamStructureDocument currentDoc = workingDocument(examId);
                String kindCode = kindCodeOf(exam);
                ExamNavigationRules.Resolved navResolved = ExamNavigationRules.resolve(
                        kindCode, subjectCodeOf(exam.getSubjectItemId()), currentDoc,
                        exam.getTiming(), exam.getNavigationMode(),
                        request.timing(), request.navigationMode(), messages);
                boolean timingChanged = !Objects.equals(navResolved.timing(), exam.getTiming());
                boolean modeChangedNav = !Objects.equals(navResolved.navigationMode(), exam.getNavigationMode());
                if (timingChanged || modeChangedNav) {
                    if ("SHARED".equals(navResolved.timing())) {
                        updatedDuration = request.durationMinutes() != null ? request.durationMinutes()
                                : "SHARED".equals(exam.getTiming()) && exam.getDurationMinutes() != null
                                        ? exam.getDurationMinutes()
                                        : ExamNavigationRules.sumPartDurations(currentDoc);
                        if (!"REVIEW".equals(exam.getBuildMode())) {
                            requireSharedDuration(navResolved.timing(), updatedDuration);
                        }
                        ExamStructureDocument cleared = ExamNavigationRules.clearPartDurations(currentDoc);
                        if (cleared != currentDoc) {
                            ExamStructure stored = structureRepository.findById(examId).orElse(null);
                            writeStructure(exam, cleared, stored != null && stored.isEdited(), actor, now,
                                    ExamScoringStore.Change.EDIT);
                        }
                    } else {
                        updatedDuration = null;
                    }
                    exam.applyTimingAndNavigation(navResolved.timing(), navResolved.navigationMode(),
                            updatedDuration, actor, now);
                    navUpdated = true;
                }
            }
        }

        String code = exam.getCode();
        if (request.code() != null && !request.code().isBlank()
                && !normalizeCode(request.code()).equals(exam.getCodeNormalized())) {
            code = requireCode(request.code());
        } else if (request.code() != null && !request.code().isBlank()) {
            code = request.code().trim();
        }
        BigDecimal scaleBefore = exam.getMaxScore();
        BigDecimal referenceBefore = exam.getReferenceMax();
        Integer effectiveDuration = navUpdated ? updatedDuration
                : (request.durationMinutes() != null ? request.durationMinutes() : exam.getDurationMinutes());
        exam.updateInfo(code,
                request.name() != null && !request.name().isBlank() ? request.name().trim() : exam.getName(),
                request.description() != null ? blankToNull(request.description()) : exam.getDescription(),
                request.instructions() != null ? instructionsPolicy.check(request.instructions())
                        : exam.getInstructions(),
                effectiveDuration,
                request.maxScore() != null ? request.maxScore() : exam.getMaxScore(),
                actor, now);
        if (request.maxScore() != null && request.maxScore().signum() <= 0) {
            throw new BusinessRuleException(ExamErrorCodes.MAX_SCORE_INVALID,
                    messages.get(ExamErrorCodes.MAX_SCORE_INVALID));
        }
        if (request.yearsConfirmed() != null && !scopeChanged) {
            exam.setYearsConfirmed(request.yearsConfirmed());
        }
        // A LINEAR exam whose scale equals its reference (BE spec D11: max_score bằng reference_max) keeps them
        // equal when only the scale is edited; a review exam that has no scale yet takes the entered one as both.
        // The exam must already be LINEAR as stored (after any scope or template reset, before this patch): a
        // RAW to LINEAR conversion keeps the stored reference. Values that already differ, a null reference
        // elsewhere, an explicit referenceMax in the request and RAW scoring are left alone.
        boolean storedLinear = "LINEAR".equals(exam.getPracticeScoring());
        String effectiveScoring = request.practiceScoring() == null ? exam.getPracticeScoring()
                : request.practiceScoring();
        boolean reviewWithoutScale = "REVIEW".equals(exam.getBuildMode()) && scaleBefore == null
                && referenceBefore == null;
        boolean referenceFollowsScale = request.maxScore() != null && request.referenceMax() == null
                && storedLinear && "LINEAR".equals(effectiveScoring)
                && (reviewWithoutScale || scaleBefore != null && referenceBefore != null
                        && scaleBefore.compareTo(referenceBefore) == 0);
        if (request.practiceScoring() != null || request.referenceMax() != null || referenceFollowsScale) {
            String previousScoring = exam.getPracticeScoring();
            String scoring = request.practiceScoring() == null ? previousScoring : request.practiceScoring();
            // The default reference of 10 applies only when scoring becomes LINEAR; an exam that was already
            // LINEAR without a reference (e.g. a V-ACT review) keeps none.
            BigDecimal referenceMax = request.referenceMax() != null ? request.referenceMax()
                    : referenceFollowsScale ? request.maxScore()
                    : exam.getReferenceMax() != null ? exam.getReferenceMax()
                    : "LINEAR".equals(scoring) && !"LINEAR".equals(previousScoring) ? BigDecimal.TEN : null;
            exam.applyScoringProfile(referenceMax, scoring);
        }
        exam.markStructureChanged(actor, now);
        try {
            examRepository.flush();
        } catch (DataIntegrityViolationException ex) {
            throw codeTaken();
        }

        var after = examInfoSnapshot(exam);
        after.put("nameChanged", !Objects.equals(before.get("name"), after.get("name")));
        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.UPDATE")
                .transition(request.expectedRevision())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(before)
                .after(after)
                .build());
        return getExamDetail(examId);
    }

    @Transactional
    public ExamAiEssayDraftResponse setAiEssayDraft(UUID examId, boolean enabled) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        boolean before = exam.isAiEssayDraft();
        exam.setAiEssayDraft(enabled);
        examRepository.flush();
        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM_AI_ESSAY_DRAFT_CHANGED")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(Map.of("aiEssayDraft", before))
                .after(Map.of("aiEssayDraft", enabled))
                .build());
        return new ExamAiEssayDraftResponse(exam.isAiEssayDraft());
    }

    /** Update overview numbers without replacing configured blocks or quotas. */
    @Transactional
    public ExamDetailResponse updateOverview(UUID examId, ExamOverviewRequest request) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructure stored = structureRepository.findById(examId).orElse(null);
        ExamStructureDocument doc = ExamOverview.apply(workingDocument(examId), request.overview());
        ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), kindRules(exam.getKindItemId()));
        doc = writeStructure(exam, doc, stored != null && stored.isEdited(), actorId(), Instant.now(clock),
                ExamScoringStore.Change.EDIT);
        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.OVERVIEW_UPDATE")
                .transition(request.expectedRevision())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .build());
        return toDetail(exam, doc);
    }

    /** POST /exams/{id}/template — nạp lại cấu trúc từ nguyên mẫu; cần confirmReplace khi đã sửa. */
    @Transactional
    public ExamStructureResponse loadTemplate(UUID examId, LoadExamTemplateRequest request) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructure structure = structureRepository.findById(examId).orElse(null);
        if (!Boolean.TRUE.equals(request.confirmReplace())) {
            throw new ConflictException(ExamErrorCodes.REPLACE_CONFIRM,
                    messages.get(ExamErrorCodes.REPLACE_CONFIRM));
        }
        ExamTemplate template = templateService.findActive(request.templateCode());
        if (template == null) {
            throw new BusinessRuleException(ExamErrorCodes.TEMPLATE_MISMATCH,
                    messages.get(ExamErrorCodes.TEMPLATE_MISMATCH));
        }
        if ("REVIEW".equals(template.getBuildMode()) && !"SUBJECT".equals(exam.getScope())) {
            throw new BusinessRuleException(ExamErrorCodes.TEMPLATE_MISMATCH,
                    messages.get(ExamErrorCodes.TEMPLATE_MISMATCH));
        }
        assertTemplateMatches(exam, template);
        if (request.overviewPolicy() != null
                && !Set.of("USE_TEMPLATE", "KEEP_EDITED").contains(request.overviewPolicy())) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
        Instant now = Instant.now(clock);
        UUID actor = actorId();
        ExamStructureDocument doc = ExamStructureOps.assignMissingIds(templateService.templateDocument(template));
        boolean subjectPart = "PART".equals(exam.getScope()) && "SUBJECT".equals(template.getScope());
        // BE-21 (R2-1, R2-2): a subject-tagged PART template (H41: V-SAT English P2-P4, the
        // only such templates) never derives the exam clock or the exam scale from the
        // overview part row; its clock is the declared exam-level duration or, when the
        // template declares none, the exam's existing one. UNI-2699: the clock of a SHARED exam
        // never comes from a part row — a PER_PART subject cut takes a positive part-row
        // duration, anything else keeps the stored clock — and only a RAW exam takes a scale
        // (the final part-row points for a subject tag or a subject cut, the declared maximum
        // otherwise); a LINEAR or other scoring keeps maxScore/referenceMax on every scope.
        boolean partExam = "PART".equals(exam.getScope());
        boolean dedicated = partExam && "PART".equals(template.getScope()) && template.getSubjectCode() != null;
        // H41 (BE-21): a subject that has dedicated PART templates is never reloaded from the
        // subject template, whose single part would satisfy every part code (P1 of V-SAT English).
        if (subjectPart && templateService.hasPartTemplates(template.getKindCode(),
                subjectCodeOf(exam.getSubjectItemId()))) {
            throw new BusinessRuleException(ExamErrorCodes.PART_NOT_FOUND,
                    messages.get(ExamErrorCodes.PART_NOT_FOUND));
        }
        if (subjectPart) {
            doc = selectSubjectParts(doc, exam.getPartCodes());
        }
        // UNI-3060: a PART exam of several dedicated part templates reloads every part; the template asked for
        // replaces its own part, the other parts come from their default templates.
        List<ExamTemplate> partTemplates = partTemplatesOf(exam, template);
        if (partTemplates.size() > 1) {
            doc = ExamStructureOps.assignMissingIds(joinedDocument(partTemplates.stream()
                    .map(templateService::templateDocument).toList()));
        }
        if ("REVIEW".equals(template.getBuildMode())) {
            doc = reviewSubject(doc, subjectCodeOf(exam.getSubjectItemId()));
        }
        ExamTemplate previous = templateService.findProvenance(exam.getTemplateCode());
        if (exam.getTemplateCode() != null && previous == null) {
            throw new BusinessRuleException(ExamErrorCodes.TEMPLATE_MISMATCH,
                    messages.get(ExamErrorCodes.TEMPLATE_MISMATCH));
        }
        boolean topologyReplaced = false;
        String kindCode = kindCodeOf(exam);
        BigDecimal scaleChange = BigDecimal.ZERO;
        if (previous != null && structure != null) {
            ExamStructureDocument baseline = codec().read(previous.getStructure());
            if ("REVIEW".equals(previous.getBuildMode())) {
                baseline = reviewSubject(baseline, subjectCodeOf(exam.getSubjectItemId()));
            }
            if (subjectPart) {
                baseline = selectSubjectParts(baseline, exam.getPartCodes());
            }
            if (partTemplates.size() > 1) {
                List<ExamStructureDocument> previousParts = new ArrayList<>();
                for (ExamTemplate partTemplate : partTemplates) {
                    previousParts.add(codec().read(Objects.equals(partTemplate.getPartCode(), previous.getPartCode())
                            ? previous.getStructure() : partTemplate.getStructure()));
                }
                baseline = joinedDocument(previousParts);
            }
            ExamStructureDocument current = readStoredStructure(structure);
            topologyReplaced = hasIncompatibleTopology(current, baseline);
            List<ExamOverview.Change> changes = topologyReplaced
                    ? List.of() : ExamOverview.changes(current, baseline, LiteratureScale.applies(exam, kindCode));
            if (!changes.isEmpty() && request.overviewPolicy() == null) {
                throw new ConflictException(ExamErrorCodes.OVERVIEW_CONFIRM,
                        messages.get(ExamErrorCodes.OVERVIEW_CONFIRM), List.of(
                                new FieldError("overview.current", "CURRENT",
                                        objectMapper.valueToTree(ExamOverview.rows(readStoredStructure(structure))).toString()),
                                new FieldError("overview.template", "TEMPLATE",
                                        objectMapper.valueToTree(ExamOverview.rows(doc)).toString())));
            }
            if (!topologyReplaced && "KEEP_EDITED".equals(request.overviewPolicy())) {
                doc = ExamOverview.applyChanges(doc, ExamOverview.presentIn(doc, changes));
            }
            scaleChange = LiteratureScale.reload(exam, kindCode, baseline, current, doc, catalogLookup);
        }
        ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), kindRules(exam.getKindItemId()));
        String previousMode = exam.getBuildMode();
        boolean modeChanged = !Objects.equals(previousMode, template.getBuildMode());
        ExamKindProfile crossingProfile = modeChanged
                ? profileRepository.findById(exam.getKindItemId()).orElse(null) : null;
        if (modeChanged && !"REVIEW".equals(template.getBuildMode()) && crossingProfile == null) {
            // A standard exam takes its scale from the kind profile, as at creation: without one, fail closed
            // before anything is changed.
            throw new BusinessRuleException(ExamErrorCodes.SCOPE_NOT_ALLOWED,
                    messages.get(ExamErrorCodes.SCOPE_NOT_ALLOWED));
        }
        Integer loadDuration = dedicated ? firstNonNull(templateMinutes(partTemplates), exam.getDurationMinutes())
                : !subjectPart ? templateMinutes(partTemplates)
                : "SHARED".equals(firstNonNull(template.getTiming(), exam.getTiming())) ? null
                : positivePart(partMinutes(doc));
        boolean rawScoring = "RAW".equals(exam.getPracticeScoring());
        BigDecimal loadScale = !rawScoring ? null
                : dedicated ? firstNonNull(partPoints(doc), templatePoints(partTemplates))
                : subjectPart ? partPoints(doc) : templatePoints(partTemplates);
        exam.applyTemplate(template.getCode(), template.getStructureYear(), template.getMatrixYear(),
                template.getTiming(), loadDuration, loadScale, actor, now);
        if (ExamNavigationRules.blocksMerge(kindCode, doc)
                || (ExamNavigationRules.FREE.equals(exam.getNavigationMode())
                        && ExamNavigationRules.PER_PART.equals(exam.getTiming())
                        && doc.parts().size() > 1)) {
            exam.setNavigationMode(ExamNavigationRules.SEQUENTIAL);
        }
        if (loadScale == null && !modeChanged && scaleChange.signum() != 0) {
            exam.shiftScale(scaleChange);
        }
        exam.setBuildMode(template.getBuildMode());
        // Changing the build mode by loading a template (STANDARD <-> REVIEW) gives the exam the scoring values
        // of a new exam made from that template, administrator overrides included: a review is LINEAR with no
        // scale, a standard exam takes the template or profile scale and the profile scoring. One exception (BE-13
        // R3-1, FU): a V-ACT exam scored RAW that loads a review template keeps its scoring, scoringReset stays false.
        boolean scoringReset = false;
        if (modeChanged) {
            ExamKindProfile profile = crossingProfile;
            if ("REVIEW".equals(template.getBuildMode())) {
                boolean keepRawVact = rawScoring && catalogLookup.findItem(exam.getKindItemId())
                        .map(item -> "VACT".equals(item.code())).orElse(false);
                if (!keepRawVact) {
                    exam.applyScoringProfile(null, "LINEAR");
                    exam.updateInfo(exam.getCode(), exam.getName(), exam.getDescription(), exam.getInstructions(),
                            exam.getDurationMinutes(), null, actor, now);
                    scoringReset = true;
                }
            } else {
                BigDecimal base = subjectPart ? partPoints(doc)
                        : templatePoints(partTemplates) != null ? templatePoints(partTemplates) : profile.getMaxScore();
                exam.applyScoringProfile(subjectPart ? null : scopedReferenceMax(profile, exam.getScope(), base),
                        subjectPart ? "RAW" : profile.getPracticeScoring());
                exam.updateInfo(exam.getCode(), exam.getName(), exam.getDescription(), exam.getInstructions(),
                        exam.getDurationMinutes(), base, actor, now);
                scoringReset = true;
            }
        }
        doc = writeStructure(exam, doc, false, actor, now, ExamScoringStore.Change.TEMPLATE);

        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.TEMPLATE_LOAD")
                .transition(request.expectedRevision())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .after(Map.of("templateCode", template.getCode(), "topologyReplaced", topologyReplaced,
                        "scoringReset", scoringReset))
                .build());
        return structureResponse(examId, doc, examRepository.findById(examId)
                .map(Exam::getRevision).orElse(0L));
    }

    /**
     * The template and working document of a scope (UNI-3060). A PART exam takes one or several parts: from the
     * dedicated PART template of each part, joined in the order of the parts, or cut from the subject template of a
     * kind whose templates go by subject (H41: a subject that has dedicated PART templates is never cut, so a part
     * without one is {@code EXAM_PART_NOT_FOUND}). {@code template} is the first template, the exam's provenance;
     * {@code templates} are every template the parts came from; both are empty when the scope has no default template.
     */
    private record ScopeStructure(ExamTemplate template, List<ExamTemplate> templates, ExamStructureDocument doc,
            boolean subjectPart) {
        Integer templateDuration() {
            return templateMinutes(templates);
        }

        BigDecimal templateMaxScore() {
            return templatePoints(templates);
        }

        Integer partDuration() {
            return partMinutes(doc);
        }

        BigDecimal partMaxPoints() {
            return partPoints(doc);
        }
    }

    private ScopeStructure loadScopeStructure(String kindCode, ExamKindProfile profile, ScopeChoice choice,
            String buildMode) {
        boolean part = "PART".equals(choice.scope());
        if (part) {
            List<ExamTemplate> dedicated = new ArrayList<>();
            for (String partCode : choice.partCodes()) {
                ExamTemplate found = templateService.findDefault(kindCode, "PART", partCode, choice.subjectCode(),
                        buildMode);
                if (found != null) dedicated.add(found);
            }
            boolean subjectPart = "SUBJECT".equals(profile.getTemplateBy());
            if (dedicated.size() == choice.partCodes().size()) {
                List<ExamStructureDocument> docs = dedicated.stream().map(templateService::templateDocument).toList();
                ExamStructureDocument doc = docs.size() == 1 ? docs.getFirst() : joinedDocument(docs);
                return new ScopeStructure(dedicated.getFirst(), List.copyOf(dedicated),
                        ExamStructureOps.assignMissingIds(doc), subjectPart);
            }
            if (!subjectPart && dedicated.isEmpty()) {
                if ("REVIEW".equals(buildMode)) throw reviewTemplateNotFound();
                return new ScopeStructure(null, List.of(), null, false);
            }
            if (!subjectPart || !dedicated.isEmpty()
                    || templateService.hasPartTemplates(kindCode, choice.subjectCode())) {
                throw partNotFound();
            }
            ExamTemplate subjectTemplate = templateService.findDefault(kindCode, "SUBJECT", null,
                    choice.subjectCode(), buildMode);
            if (subjectTemplate == null) {
                throw "REVIEW".equals(buildMode) ? reviewTemplateNotFound() : partNotFound();
            }
            ExamStructureDocument doc = ExamStructureOps.assignMissingIds(
                    templateService.templateDocument(subjectTemplate));
            if ("REVIEW".equals(buildMode)) doc = reviewSubject(doc, choice.subjectCode());
            return new ScopeStructure(subjectTemplate, List.of(subjectTemplate),
                    selectSubjectParts(doc, choice.partCodes()), true);
        }
        ExamTemplate template = templateService.findDefault(kindCode, choice.scope(), null, choice.subjectCode(),
                buildMode);
        if (template == null) {
            if ("REVIEW".equals(buildMode)) throw reviewTemplateNotFound();
            return new ScopeStructure(null, List.of(), null, false);
        }
        ExamStructureDocument doc = ExamStructureOps.assignMissingIds(templateService.templateDocument(template));
        if ("REVIEW".equals(buildMode)) doc = reviewSubject(doc, choice.subjectCode());
        return new ScopeStructure(template, List.of(template), doc, false);
    }

    /**
     * The dedicated PART templates a reload of {@code template} gives a PART exam of several parts, in the exam's part
     * order: the template itself for its part, the default template of every other part. A single template otherwise.
     */
    private List<ExamTemplate> partTemplatesOf(Exam exam, ExamTemplate template) {
        List<String> partCodes = exam.getPartCodes();
        if (!"PART".equals(exam.getScope()) || !"PART".equals(template.getScope()) || partCodes.size() < 2) {
            return List.of(template);
        }
        List<ExamTemplate> out = new ArrayList<>();
        for (String partCode : partCodes) {
            ExamTemplate partTemplate = Objects.equals(partCode, template.getPartCode()) ? template
                    : templateService.findDefault(template.getKindCode(), "PART", partCode,
                            template.getSubjectCode(), template.getBuildMode());
            if (partTemplate == null) throw partNotFound();
            out.add(partTemplate);
        }
        return List.copyOf(out);
    }

    /** The parts of several one-part templates in a row, numbered 1..n, with all their exam quotas. */
    private static ExamStructureDocument joinedDocument(List<ExamStructureDocument> docs) {
        List<ExamPart> parts = new ArrayList<>();
        List<ExamQuota> quotas = new ArrayList<>();
        for (ExamStructureDocument doc : docs) {
            for (ExamPart part : doc.parts()) {
                parts.add(new ExamPart(part.id(), parts.size() + 1, part.name(), part.durationMinutes(),
                        part.questionCount(), part.questionCountOnPaper(), part.questionCountRequired(),
                        part.participation(), part.maxPoints(), part.sections(), part.options(), part.subjectPool(),
                        part.codeSource(), part.displaySegments()));
            }
            quotas.addAll(doc.examQuotas());
        }
        return new ExamStructureDocument(parts, quotas);
    }

    /** Minutes of the parts added up; null when a part has none. */
    private static Integer partMinutes(ExamStructureDocument doc) {
        if (doc == null || doc.parts().isEmpty()) return null;
        int total = 0;
        for (ExamPart part : doc.parts()) {
            if (part.durationMinutes() == null) return null;
            total += part.durationMinutes();
        }
        return total;
    }

    /** Points of the parts added up; null when a part has none. */
    private static BigDecimal partPoints(ExamStructureDocument doc) {
        if (doc == null || doc.parts().isEmpty()) return null;
        BigDecimal total = BigDecimal.ZERO;
        for (ExamPart part : doc.parts()) {
            if (part.maxPoints() == null) return null;
            total = total.add(part.maxPoints());
        }
        return total;
    }

    /** Minutes the templates declare added up; null when one declares none. */
    private static Integer templateMinutes(List<ExamTemplate> templates) {
        if (templates.isEmpty()) return null;
        int total = 0;
        for (ExamTemplate template : templates) {
            if (template.getDurationMinutes() == null) return null;
            total += template.getDurationMinutes();
        }
        return total;
    }

    /** Scales the templates declare added up; null when one declares none. */
    private static BigDecimal templatePoints(List<ExamTemplate> templates) {
        if (templates.isEmpty()) return null;
        BigDecimal total = BigDecimal.ZERO;
        for (ExamTemplate template : templates) {
            if (template.getMaxScore() == null) return null;
            total = total.add(template.getMaxScore());
        }
        return total;
    }

    private BusinessRuleException partNotFound() {
        return new BusinessRuleException(ExamErrorCodes.PART_NOT_FOUND, messages.get(ExamErrorCodes.PART_NOT_FOUND));
    }

    private BusinessRuleException reviewTemplateNotFound() {
        return new BusinessRuleException(ExamErrorCodes.REVIEW_TEMPLATE_NOT_FOUND,
                messages.get(ExamErrorCodes.REVIEW_TEMPLATE_NOT_FOUND));
    }

    /**
     * Reference scale of the practice scoring. A scoped exam that scores LINEAR is checked against its own
     * maximum (V-ACT: 10 points per question), so a part or subject does not inherit the 1,200-point full
     * scale. When such an exam has no computed maximum (a review frame, whose size the administrator
     * chooses) it has no reference scale either (null), and the check skips the total comparison.
     * A FULL exam keeps the profile scale.
     */
    private static BigDecimal scopedReferenceMax(ExamKindProfile profile, String scope, BigDecimal maxScore) {
        if ("LINEAR".equals(profile.getPracticeScoring()) && !"FULL".equals(scope)) {
            return maxScore;
        }
        return profile.getReferenceMax();
    }

    /**
     * A draft whose parts share no id with the template's stored baseline and whose part count differs
     * has a different topology (e.g. one whole-subject part before the split); its values must not be
     * transferred onto the new parts. Any missing id (ids assigned at read time may be random) or a
     * single shared part id keeps the id/order-based comparison. The part-count condition keeps
     * duplicated drafts, whose ids are all new but whose shape is unchanged, on that comparison.
     */
    private static boolean hasIncompatibleTopology(ExamStructureDocument current, ExamStructureDocument baseline) {
        if (current.parts().isEmpty() || baseline.parts().isEmpty()
                || current.parts().size() == baseline.parts().size()) {
            return false;
        }
        Set<String> baselineIds = new HashSet<>();
        for (ExamPart part : baseline.parts()) {
            if (part.id() == null) {
                return false;
            }
            baselineIds.add(part.id());
        }
        for (ExamPart part : current.parts()) {
            if (part.id() == null || baselineIds.contains(part.id())) {
                return false;
            }
        }
        return true;
    }

    /** PUT /exams/{id}/structure — thay toàn bộ cấu trúc bản làm việc. */
    @Transactional
    public ExamStructureResponse updateStructure(UUID examId, UpdateExamStructureRequest request) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        Instant now = Instant.now(clock);
        UUID actor = actorId();

        ExamStructureDocument incoming = ExamStructureOps.assignMissingIds(
                new ExamStructureDocument(request.parts(), request.examQuotas()));
        rejectSegmentsOutsideSubject(exam, incoming.parts());
        ExamStructure stored = structureRepository.findById(examId).orElse(null);
        ExamStructureDocument storedDoc = stored == null ? null : readStoredStructure(stored);
        ExamTemplate template = exam.getTemplateCode() == null ? null
                : templateService.findActive(exam.getTemplateCode());
        if (exam.getTemplateCode() != null && template == null) {
            throw new BusinessRuleException(ExamErrorCodes.TEMPLATE_MISMATCH,
                    messages.get(ExamErrorCodes.TEMPLATE_MISMATCH));
        }
        ExamStructureDocument templateDoc = template == null ? null
                : codec().read(template.getStructure());
        // UNI-3061: điểm mỗi câu của cấu trúc là bản đọc của biểu điểm; nhóm đã có giữ giá trị đang lưu, giá trị gửi
        // lên bị bỏ. Nhóm mới thêm giữ điểm gửi kèm làm quy tắc ban đầu (FTM R-17: dòng Ngữ văn thêm vào mang điểm của
        // chính nó), ExamScoringStore.sync dựng dòng biểu điểm cho nó.
        incoming = carryStoredPoints(incoming, storedDoc);
        ExamStructureDocument doc = ExamStructureOps.restoreTemplateOwned(incoming, storedDoc,
                templateDoc);
        ExamKindStructureRules rules = kindRules(exam.getKindItemId());
        ExamStructureValidator.validate(doc, structureProperties.maxTopicQuotas(), rules);
        String kindCode = kindCodeOf(exam);
        kindSaveGate.check(ExamContext.of(exam, kindCode, subjectCodeOf(exam.getSubjectItemId())), storedDoc, doc,
                rules);
        rejectMapidOutsideSupportedKinds(exam, doc);
        validateStructureReferences(doc);
        List<String> changedPartIds = changedPartIds(storedDoc, doc);
        Map<String, Object> beforeStructure = new LinkedHashMap<>();
        beforeStructure.put("structureHash", storedDoc == null ? null : hash(storedDoc));
        beforeStructure.put("changedPartIds", changedPartIds);
        Map<String, Object> afterStructure = new LinkedHashMap<>();
        ExamStructureDocument synced = scoringStore.sync(exam, storedDoc, doc, ExamScoringStore.Change.EDIT,
                actor, now);
        // UNI-3061: đồng bộ biểu điểm trước khi tính thang Ngữ văn để dòng mới thêm dùng đúng điểm đã phản chiếu của
        // ô biểu điểm; các dòng đã có giữ điểm trước sửa để việc chia lại PART_TOTAL không bị hiểu nhầm là đổi thang.
        ExamStructureDocument forScale = storedDoc == null ? synced : carryStoredPoints(synced, storedDoc);
        BigDecimal scaleChange = LiteratureScale.change(exam, kindCode, storedDoc, forScale, catalogLookup);
        if (scaleChange.signum() != 0) {
            putScale(beforeStructure, exam);
            exam.shiftScale(scaleChange);
            putScale(afterStructure, exam);
        }
        doc = writeStructure(exam, synced, true, actor, now, null);

        afterStructure.put("structureHash", structureRepository.findById(examId)
                .map(ExamStructure::getStructureHash).orElse(null));
        afterStructure.put("changedPartIds", changedPartIds);
        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.STRUCTURE_UPDATE")
                .transition(request.expectedRevision())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(beforeStructure)
                .after(afterStructure)
                .build());
        return structureResponse(examId, doc, examRepository.findById(examId)
                .map(Exam::getRevision).orElse(0L));
    }

    private static ExamStructureDocument carryStoredPoints(ExamStructureDocument incoming,
            ExamStructureDocument storedDoc) {
        Map<String, BigDecimal> stored = new java.util.HashMap<>();
        if (storedDoc != null) {
            for (var position : vn.unicom.thi360.exam.domain.scoring.ScoringPositions.of(storedDoc)) {
                stored.put(position.blockId(), position.block().requiredPointsPerQuestion());
            }
        }
        return vn.unicom.thi360.exam.domain.scoring.ScoringSync.mapBlocks(incoming,
                block -> stored.containsKey(block.id())
                        ? vn.unicom.thi360.exam.domain.scoring.ScoringSync.withPoints(block, stored.get(block.id()))
                        : block);
    }

    private String kindCodeOf(Exam exam) {
        return exam.getKindItemId() == null ? null
                : catalogLookup.findItem(exam.getKindItemId()).map(CatalogItemView::code).orElse(null);
    }

    private static void putScale(Map<String, Object> values, Exam exam) {
        values.put("maxScore", exam.getMaxScore());
        values.put("referenceMax", exam.getReferenceMax());
    }

    /**
     * Spec H40 rule 4: a PART exam and a review exam carry no display segments (a segment divides a whole subject
     * paper). Every offending segment is reported at its own field.
     */
    private static void rejectSegmentsOutsideSubject(Exam exam, List<ExamPart> parts) {
        if (!"PART".equals(exam.getScope()) && !"REVIEW".equals(exam.getBuildMode())) {
            return;
        }
        List<ExamStructureInvalidException.Detail> details = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            ExamPart part = parts.get(i);
            int segments = part == null ? 0 : part.displaySegments().size();
            for (int j = 0; j < segments; j++) {
                String field = "parts[" + i + "].displaySegments[" + j + "]";
                details.add(new ExamStructureInvalidException.Detail(field, "SEGMENT_NOT_ALLOWED",
                        "SEGMENT_NOT_ALLOWED", List.of()));
            }
        }
        if (!details.isEmpty()) {
            throw new ExamStructureInvalidException("display segments are not allowed on a part or review exam",
                    details);
        }
    }

    /**
     * POST /exams/{id}/duplicate — nhân bản thành Nháp; id trong cấu trúc sinh lại hết. The cover object is copied
     * before the transaction opens, so a slow or failing object store cannot hold the command's locks and a missing
     * cover object fails the command instead of producing a copy without it. The staged object is removed again when
     * the transaction does not keep it (rollback, lost race, any failure). A key that already has a stored response is
     * resolved before any object-store call: the committed response comes back as recorded (also when the source
     * object is gone or storage is down) and a different body under the key is the shared 409. The authoritative
     * check stays inside the transaction, under the key's advisory lock.
     */
    public ExamDetailResponse duplicateExam(String idempotencyKey, UUID examId,
            DuplicateExamRequest request) {
        // A missing key is refused here, before anything is staged; a recorded key is resolved without storage I/O.
        String key = idempotentCommand.requireKey(idempotencyKey);
        String scope = IdempotentCommand.scope(currentUserProvider.requireCurrentUser(), "exam.duplicate",
                examId.toString());
        ExamCoverService.StagedCover staged = idempotencyKeys.existsById(new IdempotencyKeyId(scope, key))
                ? null : listings.stageCoverCopy(examId);
        boolean kept = false;
        try {
            ExamDetailResponse result = transaction.execute(status -> idempotentCommand.execute(
                    idempotencyKey, "exam.duplicate", examId.toString(), request,
                    new com.fasterxml.jackson.core.type.TypeReference<ExamDetailResponse>() {},
                    () -> doDuplicate(examId, request, staged)));
            kept = staged != null && staged.attached();
            return result;
        } finally {
            if (staged != null && !kept) listings.discardStagedCover(staged);
        }
    }

    private ExamDetailResponse doDuplicate(UUID examId, DuplicateExamRequest request,
            ExamCoverService.StagedCover staged) {
        Exam source = examRepository.findByIdAndDeletedAtIsNull(examId).orElseThrow(() -> examNotFound(examId));
        Instant now = Instant.now(clock);
        UUID actor = actorId();
        String kindCode = catalogLookup.findItem(source.getKindItemId())
                .map(CatalogItemView::code)
                .orElseThrow(() -> new BusinessRuleException(ExamErrorCodes.KIND_UNKNOWN));
        String code = requireCode(suggestExamCode(kindCode, source.getScope(), source.getPartCodes(),
                subjectCodeOf(source.getSubjectItemId())).code());

        Exam copy = new Exam(Ids.newId(), code, request.name().trim(), source.getKindItemId(),
                source.getScope(), source.getTiming(), source.getDurationMinutes(),
                source.getMaxScore(), source.getPracticeScoring(), now, actor);
        copy.copyDetailsFrom(source);
        try {
            copy = examRepository.saveAndFlush(copy);
        } catch (DataIntegrityViolationException ex) {
            throw codeTaken();
        }
        // The sale listing and cover are part of the exam (TM 6.2); the copy has no published version yet.
        listings.copyInto(source, copy, actor, now, staged);

        ExamStructure sourceStructure = structureRepository.findById(examId).orElse(null);
        ExamStructureDocument sourceDoc = sourceStructure == null
                ? new ExamStructureDocument(List.of()) : readStoredStructure(sourceStructure);
        ExamStructureDocument doc = sourceStructure == null
                ? new ExamStructureDocument(List.of())
                : ExamStructureOps.regenerateIds(sourceDoc);
        structureRepository.save(new ExamStructure(copy.getId(), codec().writeParts(doc),
                codec().writeQuotas(doc.examQuotas()), hash(doc), null, false, actor, now));
        scoringStore.copy(source, sourceDoc, copy.getId(), doc, actor, now);
        rewriteBlockRefs(copy.getId(), doc);

        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.DUPLICATE")
                .transition(copy.getId())
                .target("EXAM", copy.getId().toString(), copy.getCode())
                .after(Map.of("sourceExamId", examId.toString()))
                .build());
        return toDetail(copy, doc);
    }

    /** DELETE /exams/{id} — xóa mềm bài thi chưa từng công bố và chưa phát sinh dữ liệu liên quan (UNI-3122). */
    @Transactional
    public void deleteExam(UUID examId) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId)
                .orElseThrow(() -> examNotFound(examId));
        ExamDeleteBlockReason reason = deletionPolicy.blockReasonOf(examId).orElse(null);
        if (reason != null) {
            throw new ConflictException(reason.code(), messages.get(reason.code()));
        }
        Map<String, Object> before = examInfoSnapshot(exam);
        Instant now = Instant.now(clock);
        UUID actor = actorId();
        exam.softDelete(actor, now);
        examRepository.saveAndFlush(exam);
        checkJobs.abandonRunning(examId, now);

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("deletedAt", now.toString());
        after.put("code", exam.getCode());
        after.put("name", exam.getName());
        auditRecorder.record(AuditEvent.builder("EXAM", "EXAM.DELETE")
                .transition(exam.getId())
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(before)
                .after(after)
                .build());
    }

    // ================================================================ nội bộ

    private Exam requireExam(UUID examId) {
        return examRepository.findByIdAndDeletedAtIsNull(examId).orElseThrow(() -> examNotFound(examId));
    }

    private ExamStructureDocument workingDocument(UUID examId) {
        return structureRepository.findById(examId)
                .map(this::readStoredStructure)
                .orElse(new ExamStructureDocument(List.of()));
    }

    private ExamStructureDocument readStoredStructure(ExamStructure structure) {
        return new ExamStructureDocument(codec().read(structure.getParts()).parts(),
                codec().readQuotas(structure.getExamQuotas()));
    }

    /**
     * Ghi cấu trúc. {@code change} khác null thì biểu điểm được cập nhật theo cấu trúc mới (UNI-3061) và cấu trúc ghi
     * xuống mang điểm mỗi câu tính từ biểu điểm; trả về đúng cấu trúc đã ghi.
     */
    private ExamStructureDocument writeStructure(Exam exam, ExamStructureDocument doc, boolean edited,
            UUID actor, Instant now, ExamScoringStore.Change change) {
        if (change != null) {
            ExamStructureDocument storedDoc = structureRepository.findById(exam.getId())
                    .map(this::readStoredStructure).orElse(null);
            doc = scoringStore.sync(exam, storedDoc, doc, change, actor, now);
        }
        JsonNode partsJson = codec().writeParts(doc);
        JsonNode quotasJson = codec().writeQuotas(doc.examQuotas());
        String hash = hash(doc);
        ExamStructure structure = structureRepository.findById(exam.getId()).orElse(null);
        if (structure == null) {
            structureRepository.save(new ExamStructure(exam.getId(), partsJson, quotasJson, hash, null, edited,
                    actor, now));
        } else {
            structure.replace(partsJson, quotasJson, hash, edited, actor, now);
            structureRepository.save(structure);
        }
        ExamStructureSummary summary = summarize(exam, doc);
        exam.applyStructureSummary(summary.questionCount(), summary.hasEssay(),
                summary.hasEnglishOption(), summary.combinationCount());
        exam.markStructureChanged(actor, now);
        rewriteBlockRefs(exam.getId(), doc);
        examRepository.flush();
        return doc;
    }

    /**
     * Bước "Thiết lập điểm" vừa lưu biểu điểm: ghi lại điểm mỗi câu tính từ biểu điểm vào cấu trúc (bản đọc cho kiểm
     * tra, xem trước và bảng chiếu). Bài chuyển sang cần kiểm tra lại khi điểm đổi.
     */
    @Transactional
    public void applyScoringMirror(UUID examId, vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet sheet,
            UUID actor, Instant now) {
        Exam exam = examRepository.findByIdAndDeletedAtIsNullForUpdate(examId).orElseThrow(() -> examNotFound(examId));
        ExamStructure stored = structureRepository.findById(examId).orElse(null);
        if (stored == null) return;
        ExamStructureDocument current = readStoredStructure(stored);
        ExamStructureDocument mirrored = vn.unicom.thi360.exam.domain.scoring.ScoringSync.mirror(
                current, sheet, scoringStore.scoringCatalog(), scoringStore.evaluationContext(exam, current));
        if (hash(mirrored).equals(hash(current))) return;
        writeStructure(exam, mirrored, stored.isEdited(), actor, now, null);
    }

    private ExamStructureSummary summarize(Exam exam, ExamStructureDocument doc) {
        int count = 0;
        if (doc.parts().stream().anyMatch(part -> part.codeSource() != null)) {
            count = (int) combinationLookup.listCombinations(exam.getKindItemId()).stream()
                    .map(CatalogCombinationView::itemCode).distinct().count();
        }
        return blockRefProjector.summarize(doc.parts(), count);
    }

    private void rewriteBlockRefs(UUID examId, ExamStructureDocument doc) {
        blockRefRepository.deleteByExamIdAndVersionNo(examId, null);
        blockRefRepository.flush();
        List<vn.unicom.thi360.exam.domain.ExamBlockRef> rows =
                blockRefProjector.project(examId, doc.parts(), resolver());
        if (!rows.isEmpty()) {
            blockRefRepository.saveAll(rows);
        }
    }

    private CodeResolver resolver() {
        return new CodeResolver(
                code -> catalogLookup.findActiveItem(SUBJECT_GROUP, code).map(CatalogItemView::id).orElse(null),
                code -> catalogLookup.findActiveItem("COMPETENCY", code).map(CatalogItemView::id).orElse(null),
                code -> catalogLookup.findActiveItem("QUESTION_TAG", code).map(CatalogItemView::id).orElse(null));
    }

    private static final Set<String> MAPID_RULE_KINDS =
            Set.of("HSA", "QDA", "BCA", "VACT", "SPT", "SP2E", "THPTQG", "HSCA", "VSAT", "TSA");

    /** MAPID rules are supported for every subject of the ten standard kinds (FTM R-18); other kinds cannot save a {@code mapidMode}. */
    private void rejectMapidOutsideSupportedKinds(Exam exam, ExamStructureDocument doc) {
        String kindCode = kindCodeOf(exam);
        if (kindCode != null && MAPID_RULE_KINDS.contains(kindCode)) {
            return;
        }
        List<ExamStructureInvalidException.Detail> details = new ArrayList<>();
        for (int p = 0; p < doc.parts().size(); p++) {
            ExamPart part = doc.parts().get(p);
            List<ExamSection> sections = new ArrayList<>(part.sections());
            sections.addAll(part.subjectPool());
            part.options().forEach(option -> sections.addAll(option.sections()));
            for (ExamSection section : sections) {
                if (section.mapidMode() != null) {
                    details.add(new ExamStructureInvalidException.Detail("parts[" + p + "].sections.mapidMode",
                            "MAPID_KIND_NOT_ALLOWED", "STRUCTURE_FIELD_INVALID", List.of("sections.mapidMode")));
                }
            }
        }
        if (!details.isEmpty()) {
            throw new ExamStructureInvalidException("MAPID rules are only available for the nine standard exam kinds", details);
        }
    }

    private void validateStructureReferences(ExamStructureDocument doc) {
        for (ExamPart part : doc.parts()) {
            for (ExamSection section : part.sections()) {
                validateSectionReferences(section);
            }
            for (ExamSection section : part.subjectPool()) {
                validateSectionReferences(section);
            }
            for (ExamPartOption option : part.options()) {
                if (option.kind() == OptionKind.SUBJECT) {
                    requireActiveReference(SUBJECT_GROUP, option.code());
                }
                option.sections().forEach(this::validateSectionReferences);
                validateBlockReferences(option.blocks());
            }
        }
        for (var quota : doc.examQuotas()) {
            String group = quota.dimension() == vn.unicom.thi360.exam.domain.ExamQuota.Dimension.GRADE
                    ? "GRADE" : "QUESTION_LEVEL";
            quota.buckets().forEach(bucket -> bucket.codes().forEach(code -> requireActiveReference(group, code)));
            quota.subjectCodes().forEach(code -> requireActiveReference(SUBJECT_GROUP, code));
            quota.excludeSubjectCodes().forEach(code -> requireActiveReference(SUBJECT_GROUP, code));
        }
    }

    private void validateSectionReferences(ExamSection section) {
        requireActiveReference(SUBJECT_GROUP, section.subjectCode());
        validateScopeReferences(section.knowledgeScope());
        validateMatrixReferences(section.matrix());
        section.mapidRules().forEach(rule -> validateKnowledgeIds(rule.nodeIds()));
        Set<String> groupIds = section.blocks().stream().map(QuestionBlock::id)
                .collect(java.util.stream.Collectors.toSet());
        validateTopicReferences(section.topicQuotas(), groupIds);
        validateBlockReferences(section.blocks());
    }

    private void validateBlockReferences(List<QuestionBlock> blocks) {
        Set<String> groupIds = blocks.stream().map(QuestionBlock::id)
                .collect(java.util.stream.Collectors.toSet());
        for (QuestionBlock block : blocks) {
            block.tagCodes().forEach(code -> requireActiveReference("QUESTION_TAG", code));
            validateScopeReferences(block.knowledgeScope());
            validateMatrixReferences(block.matrix());
            block.slots().forEach(slot -> {
                validateScopeReferences(slot.knowledgeScope());
                slot.tagCodes().forEach(code -> requireActiveReference("QUESTION_TAG", code));
            });
            block.childConditions().forEach(condition -> validateKnowledgeIds(condition.nodeIds()));
            validateTopicReferences(block.topicQuotas(), groupIds);
        }
    }

    private void validateTopicReferences(List<vn.unicom.thi360.exam.domain.TopicQuota> quotas, Set<String> groupIds) {
        for (var quota : quotas) {
            validateKnowledgeIds(quota.nodeIds());
            quota.gradeCodes().forEach(code -> requireActiveReference("GRADE", code));
            quota.difficultyCodes().forEach(code -> requireActiveReference("QUESTION_LEVEL", code));
            if (!groupIds.containsAll(quota.groupIds())) {
                throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
            }
        }
    }

    private void validateKnowledgeIds(List<UUID> nodeIds) {
        for (UUID nodeId : nodeIds) {
            if (catalogLookup.findItem(nodeId).filter(item -> "KNOWLEDGE".equals(item.groupCode())
                    && item.effectiveStatus() == CatalogStatus.ACTIVE).isEmpty()) {
                throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
            }
        }
    }
    private void validateScopeReferences(KnowledgeScope scope) {
        if (scope == null) {
            return;
        }
        validateKnowledgeIds(scope.nodeIds());
        for (String competency : scope.competencyCodes()) {
            requireActiveReference("COMPETENCY", competency);
        }
    }

    private void validateMatrixReferences(BlockMatrix matrix) {
        if (matrix == null) {
            return;
        }
        matrix.cells().forEach(cell -> {
            requireActiveReference("GRADE", cell.gradeCode());
            requireActiveReference("QUESTION_LEVEL", cell.difficultyCode());
        });
        matrix.byGrade().forEach(value -> requireActiveReference("GRADE", value.code()));
        matrix.byDifficulty().forEach(value -> requireActiveReference("QUESTION_LEVEL", value.code()));
        matrix.byCompetency().forEach(value -> requireActiveReference("COMPETENCY", value.code()));
    }

    private void requireActiveReference(String group, String code) {
        if (code == null || code.isBlank() || catalogLookup.findActiveItem(group, code).isEmpty()) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
    }

    private Map<String, Object> examInfoSnapshot(Exam exam) {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("code", exam.getCode());
        values.put("name", exam.getName());
        values.put("description", exam.getDescription());
        values.put("instructions", exam.getInstructions());
        values.put("kindItemId", exam.getKindItemId());
        values.put("scope", exam.getScope());
        values.put("partCode", exam.getPartCode());
        values.put("partCodes", exam.getPartCodes());
        values.put("subjectItemId", exam.getSubjectItemId());
        values.put("buildMode", exam.getBuildMode());
        values.put("templateCode", exam.getTemplateCode());
        values.put("structureYear", exam.getStructureYear());
        values.put("matrixYear", exam.getMatrixYear());
        values.put("yearsConfirmed", exam.isYearsConfirmed());
        values.put("timing", exam.getTiming());
        values.put("navigationMode", exam.getNavigationMode());
        values.put("durationMinutes", exam.getDurationMinutes());
        values.put("maxScore", exam.getMaxScore());
        values.put("referenceMax", exam.getReferenceMax());
        values.put("practiceScoring", exam.getPracticeScoring());
        return values;
    }

    private List<String> changedPartIds(ExamStructureDocument before, ExamStructureDocument after) {
        Map<String, ExamPart> previous = new LinkedHashMap<>();
        Map<String, Integer> previousPositions = new LinkedHashMap<>();
        if (before != null) {
            for (int i = 0; i < before.parts().size(); i++) {
                ExamPart part = before.parts().get(i);
                previous.put(part.id(), part);
                previousPositions.put(part.id(), i);
            }
        }
        Set<String> changed = new LinkedHashSet<>();
        for (int i = 0; i < after.parts().size(); i++) {
            ExamPart part = after.parts().get(i);
            if (!Objects.equals(previous.remove(part.id()), part)
                    || !Objects.equals(previousPositions.get(part.id()), i)) {
                changed.add(part.id());
            }
        }
        changed.addAll(previous.keySet());
        return List.copyOf(changed);
    }

    private String hash(ExamStructureDocument doc) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(
                    md.digest(codec().writeString(doc).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 not available", ex);
        }
    }

    private record ScopeChoice(String scope, List<String> partCodes, String subjectCode,
            UUID subjectItemId) {
    }

    /** The parts a request names: {@code partCodes}, else the legacy single {@code partCode}; trimmed, once each. */
    private static List<String> requestedPartCodes(List<String> partCodes, String partCode) {
        List<String> raw = partCodes != null && !partCodes.isEmpty() ? partCodes
                : partCode == null ? List.of() : List.of(partCode);
        LinkedHashSet<String> codes = new LinkedHashSet<>();
        for (String code : raw) {
            if (code != null && !code.isBlank()) codes.add(code.trim());
        }
        return List.copyOf(codes);
    }

    /** Validates the scope and resolves its active part or subject. */
    private ScopeChoice resolveScope(CatalogItemView kindItem, ExamKindProfile profile,
            String rawScope, List<String> partCodes, String subjectCode) {
        if (profile == null || profile.getScopes().isEmpty()) {
            throw new BusinessRuleException(ExamErrorCodes.SCOPE_NOT_ALLOWED,
                    messages.get(ExamErrorCodes.SCOPE_NOT_ALLOWED));
        }
        String scope = rawScope == null ? "" : rawScope.trim().toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(scope) || !profile.getScopes().contains(scope)) {
            throw new BusinessRuleException(ExamErrorCodes.SCOPE_NOT_ALLOWED,
                    messages.get(ExamErrorCodes.SCOPE_NOT_ALLOWED));
        }
        List<String> parts = List.of();
        if ("PART".equals(scope)) {
            parts = requestedPartCodes(partCodes, null);
            if (parts.isEmpty()) {
                throw new BusinessRuleException(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED,
                        messages.get(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED));
            }
            if ("SUBJECT".equals(profile.getTemplateBy())) {
                // Parts of a subject are P<order>: structure order is the order of the subject's parts.
                parts = parts.stream().sorted(Comparator.comparing(ExamService::partOrder)
                        .thenComparing(Comparator.naturalOrder())).toList();
            } else {
                for (String part : parts) {
                    if (templateService.findBestMatch(kindItem.code(), "PART", part, null, null) == null) {
                        throw new BusinessRuleException(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED,
                                messages.get(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED));
                    }
                }
            }
        }
        String subject = null;
        UUID subjectItemId = null;
        boolean subjectRequired = "SUBJECT".equals(scope)
                || (profile.getTemplateBy() != null && "SUBJECT".equals(profile.getTemplateBy()));
        if (subjectRequired) {
            if (subjectCode == null || subjectCode.isBlank()) {
                throw new BusinessRuleException(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED,
                        messages.get(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED));
            }
            CatalogItemView item = catalogLookup.findActiveItem(SUBJECT_GROUP, subjectCode.trim())
                    .orElseThrow(() -> new BusinessRuleException(
                            ExamErrorCodes.PART_OR_SUBJECT_REQUIRED,
                            messages.get(ExamErrorCodes.PART_OR_SUBJECT_REQUIRED)));
            subject = item.code();
            subjectItemId = item.id();
        }
        return new ScopeChoice(scope, parts, subject, subjectItemId);
    }

    /** The order in a part code {@code P<n>}; a code of another shape sorts last. */
    private static int partOrder(String partCode) {
        if (partCode.length() > 1 && (partCode.charAt(0) == 'P' || partCode.charAt(0) == 'p')
                && partCode.substring(1).chars().allMatch(Character::isDigit) && partCode.length() < 10) {
            return Integer.parseInt(partCode.substring(1));
        }
        return Integer.MAX_VALUE;
    }


    private void assertTemplateMatches(Exam exam, ExamTemplate template) {
        String kindCode = catalogLookup.findItem(exam.getKindItemId())
                .map(CatalogItemView::code).orElse(null);
        String subjectCode = subjectCodeOf(exam.getSubjectItemId());
        if (!Objects.equals(kindCode, template.getKindCode())
                || (!Objects.equals(exam.getScope(), template.getScope())
                        && !partOfSubjectTemplate(exam, template))
                || (template.getPartCode() != null
                        && !exam.getPartCodes().contains(template.getPartCode()))
                || (template.getSubjectCode() != null
                        && !Objects.equals(subjectCode, template.getSubjectCode()))) {
            throw new BusinessRuleException(ExamErrorCodes.TEMPLATE_MISMATCH,
                    messages.get(ExamErrorCodes.TEMPLATE_MISMATCH));
        }
    }

    /** A PART exam reloads the SUBJECT template of every kind whose profile finds templates by subject (H36). */
    private boolean partOfSubjectTemplate(Exam exam, ExamTemplate template) {
        return "PART".equals(exam.getScope()) && "SUBJECT".equals(template.getScope())
                && profileRepository.findById(exam.getKindItemId())
                        .map(profile -> "SUBJECT".equals(profile.getTemplateBy())).orElse(false);
    }

    private ExamDetailResponse toDetail(Exam exam, ExamStructureDocument doc) {
        boolean english = isEnglish();
        String kindCode = null;
        String kindName = null;
        if (exam.getKindItemId() != null) {
            CatalogItemView item = catalogLookup.findItem(exam.getKindItemId()).orElse(null);
            if (item != null) {
                kindCode = item.code();
                kindName = english && item.nameEn() != null && !item.nameEn().isBlank()
                        ? item.nameEn() : item.nameVi();
            }
        }
        PersonRef updatedBy = exam.getUpdatedBy() == null ? null
                : userDirectory.findById(exam.getUpdatedBy())
                        .map(u -> new PersonRef(u.id(), u.displayName()))
                        .orElseGet(() -> new PersonRef(exam.getUpdatedBy(), null));
        List<ExamVersionResponse> versions = new ArrayList<>();
        versions.add(new ExamVersionResponse(null, null, "WORKING", null, null, 0, null, List.of(), List.of()));
        versions.addAll(ExamVersionQueryService.publishedRows(jdbcTemplate, objectMapper, userDirectory, exam.getId()));
        return new ExamDetailResponse(
                exam.getId(),
                exam.getCode(),
                exam.getName(),
                kindCode,
                kindName,
                exam.getScope(),
                exam.getPartCode(),
                exam.getPartCodes(),
                subjectCodeOf(exam.getSubjectItemId()),
                exam.getStatus(),
                exam.getServingVersion(),
                exam.isHasUnpublishedChanges(),
                exam.getQuestionCount(),
                exam.isHasEssay(),
                exam.isHasEnglishOption(),
                exam.getCombinationCount(),
                exam.getTiming(),
                exam.getNavigationMode(),
                "SHARED".equals(exam.getTiming()) ? exam.getDurationMinutes() : null,
                exam.getMaxScore(),
                exam.getReferenceMax(),
                exam.getPracticeScoring(),
                exam.getTemplateCode(),
                exam.getBuildMode(),
                exam.getStructureYear(),
                exam.getMatrixYear(),
                exam.isYearsConfirmed(),
                new ExamCheckSummary(checkValidity.statuses(List.of(exam.getId()))
                        .getOrDefault(exam.getId(), exam.getCheckStatus()),
                        exam.getCheckIssueCount(), exam.getCheckedAt()),
                0,
                exam.getUpdatedAt(),
                updatedBy,
                exam.getDescription(),
                exam.getInstructions(),
                doc.parts(),
                versions,
                exam.getRevision() == null ? 0L : exam.getRevision(),
                exam.isAiEssayDraft());
    }

    private String subjectCodeOf(UUID subjectItemId) {
        if (subjectItemId == null) {
            return null;
        }
        return catalogLookup.findItem(subjectItemId).map(CatalogItemView::code).orElse(null);
    }

    private UUID subjectItemOf(String subjectCode) {
        if (subjectCode == null || subjectCode.isBlank()) {
            return null;
        }
        return catalogLookup.findActiveItem(SUBJECT_GROUP, subjectCode.trim())
                .map(CatalogItemView::id).orElse(null);
    }

    private CatalogItemView requireKindItem(String kindCode) {
        if (kindCode == null || kindCode.isBlank()) {
            throw new BusinessRuleException(ExamErrorCodes.KIND_UNKNOWN,
                    messages.get(ExamErrorCodes.KIND_UNKNOWN));
        }
        return catalogLookup.findActiveItem(EXAM_GROUP, kindCode.trim())
                .orElseThrow(() -> new BusinessRuleException(ExamErrorCodes.KIND_UNKNOWN,
                        messages.get(ExamErrorCodes.KIND_UNKNOWN)));
    }

    private static <T> T firstNonNull(T first, T fallback) {
        return first != null ? first : fallback;
    }

    /** A part row clocks a PER_PART exam only with a positive duration (UNI-2699). */
    private static Integer positivePart(Integer durationMinutes) {
        return durationMinutes != null && durationMinutes > 0 ? durationMinutes : null;
    }


    /** Create and update share the mode rule: STANDARD | REVIEW, REVIEW only for SUBJECT. */
    private static String requireBuildMode(String buildMode, String scope) {
        if (!Set.of("STANDARD", "REVIEW").contains(buildMode)
                || ("REVIEW".equals(buildMode) && !"SUBJECT".equals(scope))) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
        return buildMode;
    }

    /**
     * A review scores LINEAR against its own raw maximum (BE spec D11) and its check never requires a fixed raw
     * total, so an explicit RAW scoring is refused for a review; a standard exam keeps the override.
     */
    private static void rejectRawReview(String requestedScoring, String buildMode) {
        if ("RAW".equals(requestedScoring) && "REVIEW".equals(buildMode)) {
            throw new BusinessRuleException(ExamErrorCodes.STRUCTURE_INVALID);
        }
    }

    /** Requires explicit confirmation when the effective post-rebuild profile changes into LINEAR. */
    private void requireScoringConfirmation(UpdateExamInfoRequest request, String effectiveScoring) {
        if ("LINEAR".equals(request.practiceScoring()) && !"LINEAR".equals(effectiveScoring)
                && !Boolean.TRUE.equals(request.confirmScoring())) {
            throw new BusinessRuleException(ExamErrorCodes.SCORING_CONFIRM_REQUIRED,
                    messages.get(ExamErrorCodes.SCORING_CONFIRM_REQUIRED));
        }
    }

    private void requireSharedDuration(String timing, Integer duration) {
        if ("SHARED".equals(timing) && (duration == null || duration <= 0)) {
            throw new ValidationException(List.of(new FieldError("durationMinutes",
                    "EXAM_DURATION_REQUIRED", messages.get("validation.exam.duration.shared"))));
        }
    }

    private void requireRevision(Long expected, Long current) {
        long cur = current == null ? 0L : current;
        if (expected == null || expected != cur) {
            throw new VersionConflictException(ExamErrorCodes.REVISION_CONFLICT,
                    messages.get(ExamErrorCodes.REVISION_CONFLICT));
        }
    }

    private String requireCode(String rawCode) {
        String code = rawCode == null ? "" : rawCode.trim();
        if (code.isEmpty()) {
            throw new ValidationException(List.of(new FieldError("code", "REQUIRED",
                    messages.get("validation.required"))));
        }
        examRepository.findByCodeNormalizedAndDeletedAtIsNull(normalizeCode(code)).ifPresent(existing -> {
            throw codeTaken();
        });
        return code;
    }

    private ConflictException codeTaken() {
        return new ConflictException(ExamErrorCodes.CODE_TAKEN,
                messages.get(ExamErrorCodes.CODE_TAKEN));
    }

    private NotFoundException examNotFound(UUID id) {
        return new NotFoundException(messages.get("error.notFound", "EXAM", id));
    }

    private UUID actorId() {
        return currentUserProvider.getCurrentUser().map(u -> u.id()).orElse(null);
    }

    private static String normalizeCode(String code) {
        return code == null ? "" : code.trim().toLowerCase(Locale.ROOT);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static boolean isEnglish() {
        return Locale.ENGLISH.getLanguage()
                .equalsIgnoreCase(LocaleConfig.currentLocale().getLanguage());
    }
}
