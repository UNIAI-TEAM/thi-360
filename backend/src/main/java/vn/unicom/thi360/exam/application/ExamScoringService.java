package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.exam.api.ExamErrorCodes;
import vn.unicom.thi360.exam.api.ExamScoringApi;
import vn.unicom.thi360.exam.domain.Exam;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ExamTemplate;
import vn.unicom.thi360.exam.domain.scoring.ExamKindScoringDefault;
import vn.unicom.thi360.exam.domain.scoring.ExamKindScoringDefaultId;
import vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet;
import vn.unicom.thi360.exam.domain.scoring.ScoringCatalog;
import vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation;
import vn.unicom.thi360.exam.domain.scoring.ScoringPositions;
import vn.unicom.thi360.exam.domain.scoring.ScoringRuleTemplate;
import vn.unicom.thi360.exam.domain.scoring.ScoringSnapshot;
import vn.unicom.thi360.exam.domain.scoring.ScoringStatus;
import vn.unicom.thi360.exam.infrastructure.ExamKindScoringDefaultRepository;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.exam.infrastructure.ExamStructureRepository;
import vn.unicom.thi360.exam.infrastructure.ScoringRuleTemplateRepository;
import vn.unicom.thi360.exam.spi.ScoringMode;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringRules;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.shared.web.LocaleConfig;

/**
 * Bước 3 "Thiết lập điểm" (UNI-1744 v2): đọc/lưu ghi đè môn và phần theo dạng câu, cập nhật bộ mặc định loại đề và
 * mẫu dùng chung, sao chép quy tắc sang nhiều môn/phần, khôi phục mặc định và chấm thử dùng chung {@link ScoringRules}.
 */
@Service
public class ExamScoringService {

    public static final String SCORING_INVALID = "EXAM_SCORING_INVALID";
    public static final String SCORING_BLOCKED = "EXAM_SCORING_INCOMPLETE";
    private static final int MAX_DECIMALS = 4;
    private static final Set<String> RESTORE_SCOPES = Set.of("EXAM", "UNIT", "CELL");

    private final ExamRepository exams;
    private final ExamStructureRepository structures;
    private final ExamScoringStore store;
    private final ExamKindScoringDefaultRepository defaultRepository;
    private final ScoringRuleTemplateRepository templateRepository;
    private final ExamService examService;
    private final ExamTemplateService templates;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUser;
    private final AppMessages messages;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ExamScoringService(ExamRepository exams, ExamStructureRepository structures, ExamScoringStore store,
            ExamKindScoringDefaultRepository defaultRepository, ScoringRuleTemplateRepository templateRepository,
            ExamService examService, ExamTemplateService templates, AuditRecorder audit,
            CurrentUserProvider currentUser, AppMessages messages, ObjectMapper mapper, Clock clock) {
        this.exams = exams;
        this.structures = structures;
        this.store = store;
        this.defaultRepository = defaultRepository;
        this.templateRepository = templateRepository;
        this.examService = examService;
        this.templates = templates;
        this.audit = audit;
        this.currentUser = currentUser;
        this.messages = messages;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public ExamScoringApi.Response get(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        return response(exam, doc, store.load(exam, doc));
    }

    @Transactional
    public ExamScoringApi.Response update(UUID examId, ExamScoringApi.UpdateRequest request) {
        Exam exam = exams.findByIdAndDeletedAtIsNullForUpdate(examId).orElseThrow(() -> notFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet before = store.load(exam, doc);
        ScoringCatalog catalog = store.scoringCatalog();
        ExamScoringSheet sheet = toSheet(exam, doc, before, request, catalog);
        UUID actor = currentUser.requireCurrentUser().id();
        Instant now = Instant.now(clock);
        persist(exam, sheet, actor, now);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_UPDATE")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(auditView(before))
                .after(auditView(sheet))
                .build());
        return response(requireExam(examId), document(examId), sheet);
    }

    @Transactional
    public ExamScoringApi.Response copyUnit(UUID examId, ExamScoringApi.CopyUnitRequest request) {
        Exam exam = exams.findByIdAndDeletedAtIsNullForUpdate(examId).orElseThrow(() -> notFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet before = store.load(exam, doc);
        ScoringCatalog catalog = store.scoringCatalog();
        ScoringEvaluation.Result eval = ScoringEvaluation.evaluate(doc, before, catalog,
                store.evaluationContext(exam, doc));

        ScoringEvaluation.UnitSummary sourceUnit = eval.units().stream()
                .filter(u -> u.unitId().equals(request.sourceUnitId()))
                .findFirst()
                .orElseThrow(() -> invalid(List.of(error("sourceUnitId", "UNKNOWN"))));

        // Tập hợp quy tắc ghi đè theo dạng câu của đơn vị nguồn (ưu tiên ghi đè cấp phần, rồi cấp môn).
        Map<QuestionType, ScoringEvaluation.EvaluatedCell> sourceByType = new LinkedHashMap<>();
        for (ScoringEvaluation.EvaluatedCell ec : sourceUnit.cells()) {
            if (ec.cell().omitted() || ec.override() == null) continue;
            sourceByType.putIfAbsent(ec.cell().questionType(), ec);
        }

        List<ExamScoringSheet.Override> nextOverrides = new ArrayList<>(before.overrides());
        for (String targetUnitId : request.targetUnitIds()) {
            if (targetUnitId == null || targetUnitId.equals(sourceUnit.unitId())) continue;
            ScoringEvaluation.UnitSummary targetUnit = eval.units().stream()
                    .filter(u -> u.unitId().equals(targetUnitId))
                    .findFirst()
                    .orElseThrow(() -> invalid(List.of(error("targetUnitIds", "UNKNOWN"))));

            // Xóa ghi đè cũ của đơn vị đích rồi sao chép quy tắc tương ứng theo dạng câu có ở đơn vị đích.
            Set<String> targetPartIds = new HashSet<>();
            Set<String> targetSubjects = new HashSet<>();
            targetUnit.cells().forEach(c -> {
                targetPartIds.add(c.cell().partId());
                if (c.cell().subjectCode() != null) targetSubjects.add(c.cell().subjectCode());
            });
            nextOverrides.removeIf(ov -> {
                if (eval.setupMode() == ScoringEvaluation.SetupMode.BY_PART) {
                    return ov.scope() == ExamScoringSheet.OverrideScope.PART && targetPartIds.contains(ov.partId());
                }
                return Objects.equals(ov.subjectCode(), targetUnit.unitId());
            });

            Set<String> addedKeys = new HashSet<>();
            for (ScoringEvaluation.EvaluatedCell targetCell : targetUnit.cells()) {
                if (targetCell.cell().omitted()) continue;
                ScoringEvaluation.EvaluatedCell srcCell = sourceByType.get(targetCell.cell().questionType());
                if (srcCell == null || srcCell.override() == null) continue;
                ExamScoringSheet.Override src = srcCell.override();
                ExamScoringSheet.Override copied;
                if (eval.setupMode() == ScoringEvaluation.SetupMode.BY_PART) {
                    copied = new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.PART,
                            targetCell.cell().partId(), targetCell.cell().subjectCode(),
                            targetCell.cell().questionType(), src.rule(), src.ruleTemplateCode(),
                            src.inputMode(), src.partTotal(), src.status(), src.source());
                } else {
                    // Nếu nguồn dùng PART_TOTAL (rule chỉ là shell), lấy effectiveRule đã chia điểm mỗi câu cho ghi đè cấp môn.
                    ScoringRule concreteRule = src.ruleTemplateCode() != null ? null
                            : (src.effectiveInputMode() == ExamScoringSheet.InputMode.PART_TOTAL
                                    ? srcCell.effectiveRule() : src.rule());
                    copied = new ExamScoringSheet.Override(ExamScoringSheet.OverrideScope.SUBJECT,
                            null, targetUnit.unitId(), targetCell.cell().questionType(),
                            concreteRule, src.ruleTemplateCode(), ExamScoringSheet.InputMode.PER_QUESTION, null,
                            src.status(), src.source());
                }
                if (addedKeys.add(copied.key())) nextOverrides.add(copied);
            }
        }

        ExamScoringSheet updated = before.withOverrides(nextOverrides);
        UUID actor = currentUser.requireCurrentUser().id();
        Instant now = Instant.now(clock);
        persist(exam, updated, actor, now);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_COPY_UNIT")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .after(Map.of("sourceUnitId", request.sourceUnitId(), "targetCount", request.targetUnitIds().size()))
                .build());
        return response(requireExam(examId), document(examId), updated);
    }

    @Transactional
    public ExamScoringApi.RestoreResponse restore(UUID examId, ExamScoringApi.RestoreRequest request) {
        if (!RESTORE_SCOPES.contains(request.scope())) {
            throw invalid(List.of(error("scope", "INVALID")));
        }
        Exam exam = exams.findByIdAndDeletedAtIsNullForUpdate(examId).orElseThrow(() -> notFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet current = store.load(exam, doc);
        ScoringCatalog catalog = store.scoringCatalog();
        ExamScoringSheet defaults = store.defaultsFor(exam, doc, false);
        ScoringEvaluation.Context ctx = store.evaluationContext(exam, doc);

        ScoringEvaluation.Result beforeEval = ScoringEvaluation.evaluate(doc, current, catalog, ctx);
        ExamScoringSheet restoredSheet = restored(current, defaults, beforeEval, request);
        ScoringEvaluation.Result afterEval = ScoringEvaluation.evaluate(doc, restoredSheet, catalog, ctx);

        List<ExamScoringApi.RestoreChange> changes = new ArrayList<>();
        for (int i = 0; i < beforeEval.cells().size(); i++) {
            ScoringEvaluation.EvaluatedCell was = beforeEval.cells().get(i);
            ScoringEvaluation.EvaluatedCell will = afterEval.cells().get(i);
            if (Objects.equals(was.effectiveRule(), will.effectiveRule())
                    && Objects.equals(was.level(), will.level())
                    && Objects.equals(was.partTotal(), will.partTotal())) {
                continue;
            }
            String label = was.cell().part().name() + " · " + was.cell().questionType().name();
            changes.add(new ExamScoringApi.RestoreChange(was.cell().cellKey(), label,
                    was.effectiveRule(), will.effectiveRule(), was.maxPerQuestion(), will.maxPerQuestion()));
        }
        if (!request.apply()) return new ExamScoringApi.RestoreResponse(changes, false, null);

        UUID actor = currentUser.requireCurrentUser().id();
        Instant at = Instant.now(clock);
        persist(exam, restoredSheet, actor, at);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_RESTORE")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .after(Map.of("scope", request.scope(), "targetId", request.targetId() == null ? "" : request.targetId(),
                        "changedCells", changes.size()))
                .build());
        return new ExamScoringApi.RestoreResponse(changes, true,
                response(requireExam(examId), document(examId), restoredSheet));
    }

    private static ExamScoringSheet restored(ExamScoringSheet current, ExamScoringSheet defaults,
            ScoringEvaluation.Result eval, ExamScoringApi.RestoreRequest request) {
        if ("EXAM".equals(request.scope())) {
            // Khôi phục toàn bộ về mặc định (xóa mọi ghi đè riêng của bài; giữ lại ghi đè chuẩn của mẫu nếu có).
            return new ExamScoringSheet(current.source(), defaults.examRule(), defaults.overrides(),
                    current.tracks(), current.settings());
        }
        List<ExamScoringSheet.Override> kept = new ArrayList<>(current.overrides());
        if ("UNIT".equals(request.scope())) {
            String unitId = request.targetId();
            kept.removeIf(ov -> {
                if (eval.setupMode() == ScoringEvaluation.SetupMode.BY_PART) {
                    return ov.scope() == ExamScoringSheet.OverrideScope.PART && Objects.equals(ov.partId(), unitId);
                }
                return Objects.equals(ov.subjectCode(), unitId);
            });
            // Khôi phục lại ghi đè chuẩn của mẫu cho unit đó nếu mẫu có (vd. THPTQG Toán Phần III = 0,5).
            for (ExamScoringSheet.Override defOv : defaults.overrides()) {
                boolean matches = eval.setupMode() == ScoringEvaluation.SetupMode.BY_PART
                        ? defOv.scope() == ExamScoringSheet.OverrideScope.PART && Objects.equals(defOv.partId(), unitId)
                        : Objects.equals(defOv.subjectCode(), unitId);
                if (matches && kept.stream().noneMatch(k -> k.key().equals(defOv.key()))) {
                    kept.add(defOv);
                }
            }
        } else if ("CELL".equals(request.scope())) {
            String cellKey = request.targetId();
            // Xóa ghi đè cấp phần (và ghi đè cấp môn nếu ô chỉ đang hưởng ghi đè môn) để quay về kế thừa mặc định.
            ScoringEvaluation.EvaluatedCell target = eval.cells().stream()
                    .filter(c -> c.cell().cellKey().equals(cellKey)).findFirst().orElse(null);
            if (target != null) {
                kept.removeIf(ov -> ov.questionType() == target.cell().questionType()
                        && ((ov.scope() == ExamScoringSheet.OverrideScope.PART
                                && Objects.equals(ov.partId(), target.cell().partId())
                                && (ov.subjectCode() == null
                                        || Objects.equals(ov.subjectCode(), target.cell().subjectCode())))
                        || (target.level() == ScoringEvaluation.Level.SUBJECT_OVERRIDE
                                && ov.scope() == ExamScoringSheet.OverrideScope.SUBJECT
                                && Objects.equals(ov.subjectCode(), target.cell().subjectCode()))));
            }
        }
        return current.withOverrides(kept);
    }

    @Transactional
    public ExamScoringApi.KindDefault updateKindDefault(String kindCode, String questionTypeRaw,
            ExamScoringApi.UpdateKindDefaultRequest request) {
        String kind = ScoringCatalog.normalizeKind(kindCode);
        QuestionType type;
        try {
            type = QuestionType.valueOf(questionTypeRaw);
        } catch (IllegalArgumentException ex) {
            throw invalid(List.of(error("questionType", "INVALID")));
        }
        if (type == QuestionType.QUESTION_SET) {
            throw invalid(List.of(error("questionType", "INVALID")));
        }
        ScoringStatus status;
        try {
            status = ScoringStatus.valueOf(request.status());
        } catch (IllegalArgumentException ex) {
            throw invalid(List.of(error("status", "INVALID")));
        }

        List<FieldError> errors = new ArrayList<>();
        if (request.rule() == null && (request.ruleTemplateCode() == null || request.ruleTemplateCode().isBlank())) {
            errors.add(error("rule", "REQUIRED"));
        }
        validateRule("rule", request.rule(), null, errors);
        if (request.rule() != null && request.rule().mode() != null
                && ScoringEvaluation.modeMismatch(request.rule().mode(), type) != null) {
            errors.add(error("rule.mode", "INVALID"));
        }
        if (!errors.isEmpty()) throw invalid(errors);

        UUID actor = currentUser.requireCurrentUser().id();
        Instant now = Instant.now(clock);

        String templateCode = request.ruleTemplateCode();
        ScoringRule savedRule = request.rule();
        if (templateCode != null && !templateCode.isBlank()) {
            ScoringRuleTemplate tpl = templateRepository.findById(templateCode)
                    .orElseThrow(() -> invalid(List.of(error("ruleTemplateCode", "UNKNOWN"))));
            if (tpl.getQuestionType() != type) {
                throw invalid(List.of(error("ruleTemplateCode", "INVALID")));
            }
            if (request.updateSharedTemplate() && request.rule() != null) {
                tpl.update(tpl.getName(), tpl.getNameEn(), request.rule(), status, request.source(), actor, now);
                templateRepository.saveAndFlush(tpl);
                audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_TEMPLATE_UPDATE")
                        .target("SCORING_TEMPLATE", tpl.getCode(), tpl.getName())
                        .after(Map.of("code", tpl.getCode(), "status", status.name()))
                        .build());
                savedRule = null; // Default tiếp tục trỏ vào mẫu dùng chung đã cập nhật.
            } else if (!request.updateSharedTemplate()) {
                // Nếu chỉ chọn gắn mẫu có sẵn (không sửa nội dung mẫu): lưu tham chiếu mẫu, bỏ rule trực tiếp.
                if (request.rule() == null || vn.unicom.thi360.exam.domain.scoring.ScoringDefaults
                        .rulesEquivalent(request.rule(), tpl.getRule())) {
                    savedRule = null;
                } else {
                    // Sửa khác mẫu mà không muốn đổi mẫu dùng chung → tách khỏi mẫu.
                    templateCode = null;
                }
            }
        } else {
            templateCode = null;
        }

        ExamKindScoringDefaultId id = new ExamKindScoringDefaultId(kind, type);
        ExamKindScoringDefault entity = defaultRepository.findById(id).orElse(null);
        if (entity == null) {
            entity = new ExamKindScoringDefault(kind, type, templateCode, savedRule, status, request.source(), actor, now);
        } else {
            entity.replace(templateCode, savedRule, status, request.source(), actor, now);
        }
        entity = defaultRepository.saveAndFlush(entity);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_DEFAULT_UPDATE")
                .target("EXAM_KIND", kind, kind + ":" + type.name())
                .after(Map.of("kindCode", kind, "questionType", type.name(), "status", status.name(),
                        "ruleTemplateCode", templateCode == null ? "" : templateCode))
                .build());

        ScoringCatalog fresh = store.scoringCatalog();
        ScoringCatalog.ResolvedDefault resolved = fresh.resolve(kind, type);
        return new ExamScoringApi.KindDefault(type.name(),
                resolved == null ? entity.getRule() : resolved.rule(),
                resolved == null ? entity.getRuleTemplateCode() : resolved.ruleTemplateCode(),
                resolved == null ? null : resolved.ruleTemplateName(),
                entity.getStatus().name(), entity.getSource(), 0, 0, entity.getRevision());
    }

    @Transactional(readOnly = true)
    public ExamScoringApi.TrialResponse trial(UUID examId, ExamScoringApi.TrialRequest request) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        ScoringCatalog catalog = store.scoringCatalog();
        ExamScoringSheet sheet = store.load(exam, doc);
        if (request.draft() != null) sheet = toSheet(exam, doc, sheet, request.draft(), catalog);
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, sheet, catalog,
                store.evaluationContext(exam, doc));

        Map<String, ScoringEvaluation.EvaluatedCell> byKey = new HashMap<>();
        Map<String, ScoringEvaluation.EvaluatedCell> byBlock = new HashMap<>();
        for (ScoringEvaluation.EvaluatedCell ec : result.cells()) {
            byKey.putIfAbsent(ec.cell().cellKey(), ec);
            for (String bId : ec.cell().blockIds()) byBlock.putIfAbsent(bId, ec);
        }

        List<ExamScoringApi.TrialLine> lines = new ArrayList<>();
        BigInteger totalNum = BigInteger.ZERO;
        BigInteger totalDen = BigInteger.ONE;
        BigInteger maxNum = BigInteger.ZERO;
        BigInteger maxDen = BigInteger.ONE;
        List<FieldError> unknown = new ArrayList<>();
        for (int i = 0; i < request.answers().size(); i++) {
            ExamScoringApi.TrialAnswer answer = request.answers().get(i);
            ScoringRule rule = answer.rule();
            ScoringEvaluation.EvaluatedCell cell = null;
            if (rule == null) {
                cell = answer.cellKey() != null ? byKey.get(answer.cellKey()) : byBlock.get(answer.blockId());
                if (cell == null) {
                    unknown.add(error("answers[" + i + "].cellKey", "UNKNOWN"));
                    continue;
                }
                rule = answer.blockId() != null && result.rulesByBlock().containsKey(answer.blockId())
                        ? result.rulesByBlock().get(answer.blockId())
                        : cell.effectiveRule();
            }
            Integer defaultUnits = cell == null ? null : cell.cell().unitsPerQuestion();
            ScoringRules.Scored scored = ScoringRules.apply(rule, tally(answer, defaultUnits));
            BigDecimal earned = scored.earned();
            // Cộng chính xác theo phân số như ExactRational ở chấm thật (1/3 + 1/3 + 1/3 = 1, 7 × 10/7 = 10).
            BigInteger[] added = addFraction(totalNum, totalDen, scored.numerator(), scored.divisor());
            totalNum = added[0];
            totalDen = added[1];
            if (rule != null && rule.hasExactSplit() && rule.unitPoints() == null) {
                BigInteger[] addedMax = addFraction(maxNum, maxDen, rule.splitTotal(), rule.splitCount());
                maxNum = addedMax[0];
                maxDen = addedMax[1];
            } else if (scored.max() != null) {
                BigInteger[] addedMax = addFraction(maxNum, maxDen, scored.max(), 1);
                maxNum = addedMax[0];
                maxDen = addedMax[1];
            }
            String key = answer.cellKey() != null ? answer.cellKey()
                    : (cell != null ? cell.cell().cellKey() : answer.blockId());
            lines.add(new ExamScoringApi.TrialLine(key, earned, scored.max(), scored.outcome().name(),
                    scored.reason(), cell == null || cell.level() == null ? null : cell.level().name(), rule));
        }
        if (!unknown.isEmpty()) throw invalid(unknown);
        BigDecimal total = fractionToDecimal(totalNum, totalDen);
        BigDecimal max = fractionToDecimal(maxNum, maxDen);
        return new ExamScoringApi.TrialResponse(lines, total, plainDecimal(max),
                sheet.settings().bandOf(total));
    }

    static BigInteger[] addFraction(BigInteger num, BigInteger den, BigDecimal itemNum, int itemDiv) {
        if (itemNum.signum() == 0) return new BigInteger[] { num, den };
        int scale = itemNum.scale();
        BigInteger unscaled = itemNum.unscaledValue();
        BigInteger p = scale >= 0 ? unscaled : unscaled.multiply(BigInteger.TEN.pow(-scale));
        BigInteger q = scale >= 0 ? BigInteger.TEN.pow(scale).multiply(BigInteger.valueOf(itemDiv))
                : BigInteger.valueOf(itemDiv);
        BigInteger n = num.multiply(q).add(p.multiply(den));
        if (n.signum() == 0) return new BigInteger[] { BigInteger.ZERO, BigInteger.ONE };
        BigInteger d = den.multiply(q);
        BigInteger g = n.abs().gcd(d);
        return new BigInteger[] { n.divide(g), d.divide(g) };
    }

    static BigDecimal fractionToDecimal(BigInteger num, BigInteger den) {
        if (num.signum() == 0) return BigDecimal.ZERO;
        BigDecimal value;
        try {
            value = new BigDecimal(num).divide(new BigDecimal(den));
        } catch (ArithmeticException nonTerminating) {
            value = new BigDecimal(num).divide(new BigDecimal(den), 10, RoundingMode.HALF_UP);
        }
        return plainDecimal(value);
    }

    private static BigDecimal plainDecimal(BigDecimal value) {
        if (value.signum() == 0) return BigDecimal.ZERO;
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    static ScoringRules.Tally tally(ExamScoringApi.TrialAnswer answer, Integer defaultUnits) {
        boolean blank = Boolean.TRUE.equals(answer.blank());
        if (answer.correctSelected() != null || answer.wrongSelected() != null) {
            int total = answer.totalCorrect() == null ? 2 : Math.max(1, answer.totalCorrect());
            return blank ? ScoringRules.Tally.choices(0, 0, total)
                    : ScoringRules.Tally.choices(Math.max(0, nz(answer.correctSelected())),
                            Math.max(0, nz(answer.wrongSelected())), total);
        }
        Integer units = answer.units() != null ? answer.units() : defaultUnits;
        int n = units == null ? 1 : Math.max(1, units);
        int correct = Math.max(0, Math.min(n, nz(answer.correctUnits())));
        if (n == 1) return ScoringRules.Tally.single(blank, correct >= 1);
        return ScoringRules.Tally.units(n, blank ? 0 : correct, blank);
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** Chặn công bố khi biểu điểm còn ô thiếu quy tắc, chưa đủ dữ liệu hoặc "Cần kiểm tra lại". */
    public void requirePublishable(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, store.load(exam, doc),
                store.scoringCatalog(), store.evaluationContext(exam, doc));
        if (!result.blocking()) return;
        List<FieldError> errors = new ArrayList<>();
        for (ScoringEvaluation.Issue issue : result.allIssues()) {
            if (!issue.blocking()) continue;
            String field = issue.cellKey() == null ? issue.field() : "scoring.cells[" + issue.cellKey() + "]"
                    + (issue.field() == null ? "" : "." + issue.field());
            errors.add(new FieldError(field, issue.code(), messages.get(issue.code())));
        }
        throw new BusinessRuleException(SCORING_BLOCKED, messages.get(SCORING_BLOCKED), errors);
    }

    public com.fasterxml.jackson.databind.node.ObjectNode publishSnapshot(UUID examId) {
        requirePublishable(examId);
        return currentSnapshot(examId);
    }

    public com.fasterxml.jackson.databind.node.ObjectNode currentSnapshot(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        return ScoringSnapshot.write(mapper, doc, store.load(exam, doc), store.scoringCatalog(),
                store.evaluationContext(exam, doc));
    }

    public Map<String, ScoringRule> draftRules(UUID examId) {
        Exam exam = exams.findByIdAndDeletedAtIsNull(examId).orElse(null);
        if (exam == null) return Map.of();
        ExamStructureDocument doc = document(examId);
        return ScoringEvaluation.evaluate(doc, store.load(exam, doc), store.scoringCatalog(),
                store.evaluationContext(exam, doc)).rulesByBlock();
    }

    public ExamScoringSheet sheet(UUID examId) {
        Exam exam = requireExam(examId);
        return store.load(exam, document(examId));
    }

    private void persist(Exam exam, ExamScoringSheet sheet, UUID actor, Instant now) {
        store.save(exam.getId(), sheet, actor, now);
        exam.markScoringChanged(actor, now);
        exams.saveAndFlush(exam);
        examService.applyScoringMirror(exam.getId(), sheet, actor, now);
    }

    // ------------------------------------------------------------------ kiểm tra dữ liệu đầu vào

    private ExamScoringSheet toSheet(Exam exam, ExamStructureDocument doc, ExamScoringSheet current,
            ExamScoringApi.UpdateRequest request, ScoringCatalog catalog) {
        List<FieldError> errors = new ArrayList<>();
        List<ScoringPositions.Cell> allCells = ScoringPositions.cells(doc);
        Map<String, ScoringPositions.Position> posByBlock = new LinkedHashMap<>();
        for (ScoringPositions.Position pos : ScoringPositions.of(doc)) {
            posByBlock.put(pos.blockId(), pos);
        }
        Set<String> partIds = new HashSet<>();
        Set<String> subjectCodes = new HashSet<>();
        for (ScoringPositions.Cell cell : allCells) {
            partIds.add(cell.partId());
            if (cell.subjectCode() != null) subjectCodes.add(cell.subjectCode());
        }
        doc.parts().stream().filter(Objects::nonNull).forEach(p -> partIds.add(p.id()));

        validateRule("examRule", request.examRule(), current.examRule(), errors);

        List<ExamScoringSheet.Override> overrides = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        List<ExamScoringApi.Override> inputs = request.overrides() == null ? List.of() : request.overrides();
        for (int i = 0; i < inputs.size(); i++) {
            ExamScoringApi.Override input = inputs.get(i);
            String field = "overrides[" + i + "]";
            if (input == null) continue;
            ExamScoringSheet.OverrideScope scope;
            try {
                scope = ExamScoringSheet.OverrideScope.valueOf(input.scope());
            } catch (Exception ex) {
                errors.add(error(field + ".scope", "INVALID"));
                continue;
            }
            QuestionType type;
            try {
                type = QuestionType.valueOf(input.questionType());
            } catch (Exception ex) {
                errors.add(error(field + ".questionType", "INVALID"));
                continue;
            }
            if (type == QuestionType.QUESTION_SET) {
                errors.add(error(field + ".questionType", "INVALID"));
                continue;
            }
            if (scope == ExamScoringSheet.OverrideScope.PART) {
                if (input.partId() == null || !partIds.contains(input.partId())) {
                    errors.add(error(field + ".partId", "UNKNOWN"));
                    continue;
                }
            } else {
                if (input.subjectCode() == null || !subjectCodes.contains(input.subjectCode())) {
                    errors.add(error(field + ".subjectCode", "UNKNOWN"));
                    continue;
                }
            }
            String partId = scope == ExamScoringSheet.OverrideScope.PART ? input.partId() : null;
            boolean matchesActiveCell = matchesCell(allCells, scope, partId, input.subjectCode(), type, false);
            if (!matchesActiveCell) {
                if (matchesCell(allCells, scope, partId, input.subjectCode(), type, true)) {
                    current.findOverride(scope, partId, input.subjectCode(), type)
                            .ifPresent(existing -> {
                                if (seenKeys.add(existing.key())) overrides.add(existing);
                            });
                }
                continue;
            }
            String key = ExamScoringSheet.Override.keyOf(scope, partId, input.subjectCode(), type);
            if (!seenKeys.add(key)) {
                errors.add(error(field, "DUPLICATE"));
                continue;
            }
            if (input.rule() == null && (input.ruleTemplateCode() == null || input.ruleTemplateCode().isBlank())) {
                errors.add(error(field + ".rule", "REQUIRED"));
                continue;
            }
            if (input.ruleTemplateCode() != null && !input.ruleTemplateCode().isBlank()
                    && catalog.template(input.ruleTemplateCode()) == null) {
                errors.add(error(field + ".ruleTemplateCode", "UNKNOWN"));
                continue;
            }
            ExamScoringSheet.InputMode inputMode = ExamScoringSheet.InputMode.PER_QUESTION;
            if (input.inputMode() != null) {
                try {
                    inputMode = ExamScoringSheet.InputMode.valueOf(input.inputMode());
                } catch (IllegalArgumentException ex) {
                    errors.add(error(field + ".inputMode", "INVALID"));
                }
            }
            if (input.partTotal() != null && !validAmount(input.partTotal(), false)) {
                errors.add(error(field + ".partTotal", "INVALID"));
            }
            BigDecimal effectiveMaxOverride = null;
            if (inputMode == ExamScoringSheet.InputMode.PART_TOTAL && input.partTotal() != null
                    && validAmount(input.partTotal(), false)) {
                effectiveMaxOverride = partTotalMaxPerQuestion(allCells, posByBlock, scope, partId,
                        input.subjectCode(), type, input.rule(), input.partTotal());
            }
            ScoringRule legacy = current.findOverride(scope, partId, input.subjectCode(), type)
                    .map(ExamScoringSheet.Override::rule).orElse(null);
            validateRule(field + ".rule", input.rule(), legacy, effectiveMaxOverride, errors);
            ScoringStatus status = ScoringStatus.CONVENTION;
            if (input.status() != null) {
                try {
                    status = ScoringStatus.valueOf(input.status());
                } catch (IllegalArgumentException ex) {
                    errors.add(error(field + ".status", "INVALID"));
                }
            }
            overrides.add(new ExamScoringSheet.Override(scope, partId, input.subjectCode(), type,
                    input.rule(), input.ruleTemplateCode(), inputMode,
                    inputMode == ExamScoringSheet.InputMode.PART_TOTAL ? input.partTotal() : null,
                    status, input.source()));
        }

        // Xóa cờ needsReview cho các ô người soạn đã xác nhận "Đã kiểm tra".
        Set<String> reviewed = request.reviewedCellKeys() == null ? Set.of() : new HashSet<>(request.reviewedCellKeys());
        List<ExamScoringSheet.ReviewTrack> tracks = new ArrayList<>();
        Map<String, ScoringPositions.Cell> currentCellMap = new LinkedHashMap<>();
        ScoringPositions.cells(doc).forEach(c -> currentCellMap.putIfAbsent(c.cellKey(), c));
        for (ExamScoringSheet.ReviewTrack tr : current.tracks()) {
            if (reviewed.contains(tr.cellKey())) {
                ScoringPositions.Cell c = currentCellMap.get(tr.cellKey());
                tracks.add(tr.clearReview(c != null ? c.fingerprint() : tr.fingerprint()));
            } else {
                tracks.add(tr);
            }
        }

        ScoringSettings settings = request.settings() == null ? current.settings() : request.settings();
        if (settings.bands().size() > 50) errors.add(error("settings.bands", "TOO_MANY"));
        if (!errors.isEmpty()) throw invalid(errors);

        return new ExamScoringSheet(current.source() != null ? current.source() : store.source(exam, false),
                request.examRule(), overrides, tracks, settings);
    }

    private static boolean matchesCell(List<ScoringPositions.Cell> cells, ExamScoringSheet.OverrideScope scope,
            String partId, String subjectCode, QuestionType type, boolean omitted) {
        if (scope == ExamScoringSheet.OverrideScope.PART) {
            return cells.stream().anyMatch(c -> c.omitted() == omitted
                    && Objects.equals(c.partId(), partId)
                    && (subjectCode == null || Objects.equals(c.subjectCode(), subjectCode))
                    && c.questionType() == type);
        }
        return cells.stream().anyMatch(c -> c.omitted() == omitted
                && Objects.equals(c.subjectCode(), subjectCode)
                && c.questionType() == type);
    }

    private static BigDecimal partTotalMaxPerQuestion(List<ScoringPositions.Cell> cells,
            Map<String, ScoringPositions.Position> posByBlock, ExamScoringSheet.OverrideScope scope,
            String partId, String subjectCode, QuestionType type, ScoringRule baseRule, BigDecimal partTotal) {
        if (scope != ExamScoringSheet.OverrideScope.PART) return null;
        for (ScoringPositions.Cell c : cells) {
            if (!c.omitted() && Objects.equals(c.partId(), partId)
                    && (subjectCode == null || Objects.equals(c.subjectCode(), subjectCode))
                    && c.questionType() == type && c.requiredCount() > 0) {
                return ScoringEvaluation.partTotalMaxPerQuestion(c, posByBlock, baseRule, partTotal);
            }
        }
        return null;
    }

    private void validateRule(String field, ScoringRule rule, ScoringRule legacy, List<FieldError> errors) {
        validateRule(field, rule, legacy, null, errors);
    }

    private void validateRule(String field, ScoringRule rule, ScoringRule legacy, BigDecimal effectiveMaxOverride,
            List<FieldError> errors) {
        if (rule == null) return;
        if (rule.mode() == null) {
            errors.add(error(field + ".mode", "REQUIRED"));
            return;
        }
        if (rule.mode() == ScoringMode.QUESTION_POINTS && !rule.equals(legacy)) {
            errors.add(error(field + ".mode", "NOT_ALLOWED"));
            return;
        }
        check(field + ".points", rule.points(), false, errors);
        check(field + ".unitPoints", rule.unitPoints(), false, errors);
        if (rule.levels() != null) {
            if (rule.levels().size() > 21) errors.add(error(field + ".levels", "TOO_MANY"));
            for (int i = 0; i < rule.levels().size(); i++) {
                check(field + ".levels[" + i + "]", rule.levels().get(i), false, errors);
            }
        }
        BigDecimal max = rule.maxPerQuestion(1);
        BigDecimal penaltyMax = effectiveMaxOverride != null ? effectiveMaxOverride : max;
        if (rule.multiAnswer() != null) {
            ScoringRule.MultiAnswerConfig ma = rule.multiAnswer();
            if (ma.tables() != null) {
                for (Map.Entry<Integer, List<BigDecimal>> entry : ma.tables().entrySet()) {
                    Integer n = entry.getKey();
                    if (n == null || n < 2 || n > 6) {
                        errors.add(error(field + ".multiAnswer.tables." + n, "INVALID"));
                        continue;
                    }
                    List<BigDecimal> vals = entry.getValue();
                    if (vals != null) {
                        for (int k = 0; k < vals.size(); k++) {
                            checkWithin(field + ".multiAnswer.tables." + n + "[" + k + "]", vals.get(k), max, errors);
                        }
                    }
                }
            }
            if (ma.wrongPolicy() == ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG) {
                BigDecimal penalty = ma.wrongPenalty();
                if (penalty == null) {
                    errors.add(fieldError(field + ".multiAnswer.wrongPenalty", "SCORING_MULTI_PENALTY_NOT_POSITIVE"));
                } else if (!validAmount(penalty, false)) {
                    errors.add(error(field + ".multiAnswer.wrongPenalty", "INVALID"));
                } else if (penalty.signum() <= 0) {
                    errors.add(fieldError(field + ".multiAnswer.wrongPenalty", "SCORING_MULTI_PENALTY_NOT_POSITIVE"));
                } else if (penaltyMax != null && penalty.compareTo(penaltyMax) > 0) {
                    errors.add(fieldError(field + ".multiAnswer.wrongPenalty", "SCORING_MULTI_PENALTY_EXCEEDS_MAX"));
                }
            } else {
                check(field + ".multiAnswer.wrongPenalty", ma.wrongPenalty(), false, errors);
            }
        }
        checkPenalty(field + ".wrongPoints", rule.wrongPoints(), max, errors);
        checkPenalty(field + ".blankPoints", rule.blankPoints(), max, errors);
    }

    private void check(String field, BigDecimal value, boolean allowNegative, List<FieldError> errors) {
        if (value != null && !validAmount(value, allowNegative)) errors.add(error(field, "INVALID"));
    }

    private void checkWithin(String field, BigDecimal value, BigDecimal max, List<FieldError> errors) {
        if (value == null) return;
        if (!validAmount(value, false) || (max != null && value.compareTo(max) > 0)) {
            errors.add(error(field, "INVALID"));
        }
    }

    private void checkPenalty(String field, BigDecimal value, BigDecimal max, List<FieldError> errors) {
        if (value == null) return;
        if (!validAmount(value, true) || (max != null && value.abs().compareTo(max) > 0)) {
            errors.add(error(field, "INVALID"));
        }
    }

    static boolean validAmount(BigDecimal value, boolean allowNegative) {
        if (!allowNegative && value.signum() < 0) return false;
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() <= MAX_DECIMALS && value.abs().compareTo(BigDecimal.valueOf(100_000)) < 0;
    }

    private FieldError error(String field, String code) {
        return new FieldError(field, code, messages.get(SCORING_INVALID));
    }

    private FieldError fieldError(String field, String code) {
        return new FieldError(field, code, messages.get(code));
    }

    private BusinessRuleException invalid(List<FieldError> errors) {
        return new BusinessRuleException(SCORING_INVALID, messages.get(SCORING_INVALID), errors);
    }

    // ------------------------------------------------------------------ trình bày phản hồi bước 3

    ExamScoringApi.Response response(Exam exam, ExamStructureDocument doc, ExamScoringSheet sheet) {
        ScoringCatalog catalog = store.scoringCatalog();
        ScoringEvaluation.Context ctx = store.evaluationContext(exam, doc);
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, sheet, catalog, ctx);
        String kindCode = store.kindCodeOf(exam);
        boolean english = java.util.Locale.ENGLISH.getLanguage()
                .equalsIgnoreCase(LocaleConfig.currentLocale().getLanguage());

        // Đếm số đơn vị (môn/phần) đang dùng và đang ghi đè từng dạng câu hỏi cho bảng mặc định loại đề (mục 5.2).
        Map<QuestionType, Set<String>> unitsUsingType = new LinkedHashMap<>();
        Map<QuestionType, Set<String>> unitsOverridingType = new LinkedHashMap<>();
        Map<String, String> unitIdByCellKey = new LinkedHashMap<>();
        for (ScoringEvaluation.UnitSummary u : result.units()) {
            for (ScoringEvaluation.EvaluatedCell ec : u.cells()) {
                unitIdByCellKey.put(cellUniqueId(ec.cell()), u.unitId());
                if (ec.cell().omitted()) continue;
                QuestionType qt = ec.cell().questionType();
                unitsUsingType.computeIfAbsent(qt, ignored -> new LinkedHashSet<>()).add(u.unitId());
                if (ec.isOverridden()) {
                    unitsOverridingType.computeIfAbsent(qt, ignored -> new LinkedHashSet<>()).add(u.unitId());
                }
            }
        }

        // Chỉ liệt kê quy tắc mặc định cho các dạng câu thực sự xuất hiện trong cấu trúc bài (tính cả phần tự chọn / nhánh).
        Set<QuestionType> defaultTypes = new LinkedHashSet<>(unitsUsingType.keySet());
        Map<QuestionType, ScoringCatalog.ResolvedDefault> kindDefMap = catalog.defaultsForKind(kindCode);

        Map<QuestionType, Long> defaultRevisions = new HashMap<>();
        if (kindCode != null) {
            for (ExamKindScoringDefault row : defaultRepository
                    .findByIdKindCodeOrderByIdQuestionTypeAsc(ScoringCatalog.normalizeKind(kindCode))) {
                defaultRevisions.put(row.getQuestionType(), row.getRevision());
            }
        }

        List<ExamScoringApi.KindDefault> kindDefaults = new ArrayList<>();
        ScoringStatus overallDefaultStatus = null;
        for (QuestionType qt : defaultTypes) {
            ScoringCatalog.ResolvedDefault rd = kindDefMap.get(qt);
            ScoringStatus st = rd != null && rd.status() != null ? rd.status() : ScoringStatus.UNDEFINED;
            overallDefaultStatus = ScoringStatus.worst(overallDefaultStatus, st);
            kindDefaults.add(new ExamScoringApi.KindDefault(
                    qt.name(),
                    rd == null ? null : rd.rule(),
                    rd == null ? null : rd.ruleTemplateCode(),
                    rd == null ? null : localizedTemplateName(catalog, rd.ruleTemplateCode(), rd.ruleTemplateName(), english),
                    st.name(),
                    rd == null ? null : rd.source(),
                    unitsUsingType.getOrDefault(qt, Set.of()).size(),
                    unitsOverridingType.getOrDefault(qt, Set.of()).size(),
                    defaultRevisions.getOrDefault(qt, 0L)));
        }
        if (overallDefaultStatus == null) {
            overallDefaultStatus = ScoringStatus.OFFICIAL;
        }

        Map<String, Long> tplRevisions = new HashMap<>();
        templateRepository.findAllByOrderByCodeAsc().forEach(t -> tplRevisions.put(t.getCode(), t.getRevision()));
        List<ExamScoringApi.RuleTemplate> templateViews = catalog.allTemplates().stream()
                .map(t -> new ExamScoringApi.RuleTemplate(t.code(), t.name(), t.nameEn(), t.questionType().name(),
                        t.rule(), t.status().name(), t.source(), catalog.kindsUsingTemplate(t.code()),
                        tplRevisions.getOrDefault(t.code(), 0L)))
                .toList();

        Map<String, String> subjectNames = store.subjectNames(english);
        List<ExamScoringApi.Unit> unitViews = result.units().stream()
                .map(u -> new ExamScoringApi.Unit(u.unitId(), u.unitKind(),
                        "SUBJECT".equals(u.unitKind()) ? subjectNames.getOrDefault(u.unitId(), u.name()) : u.name(),
                        u.subjectCodes(),
                        u.questionCount(), u.actualTotal(), u.targetScale(), u.scaleMatch(),
                        u.hasOverride(), u.needsReview(), u.missingRuleCount()))
                .toList();

        List<ExamScoringApi.Cell> cellViews = result.cells().stream().map(ec -> {
            ScoringPositions.Cell c = ec.cell();
            String uid = unitIdByCellKey.getOrDefault(cellUniqueId(c),
                    result.setupMode() == ScoringEvaluation.SetupMode.BY_PART ? c.partId()
                            : (c.subjectCode() != null ? c.subjectCode() : c.partId()));
            return new ExamScoringApi.Cell(
                    c.cellKey(), uid, c.partId(), c.part().name(), c.part().order(), c.subjectCode(),
                    c.option() == null ? null : c.option().id(),
                    c.option() == null ? null : c.option().code(),
                    c.option() == null ? null : c.option().name(),
                    c.questionType().name(), c.requiredCount(), c.onPaperCount(), c.unitsPerQuestion(),
                    c.omitted(), c.fromCluster(), c.blockIds(),
                    ec.effectiveRule(), ec.kindDefault() == null ? null : ec.kindDefault().rule(),
                    ec.level() == null ? null : ec.level().name(),
                    ec.ruleTemplateCode(),
                    localizedTemplateName(catalog, ec.ruleTemplateCode(), ec.ruleTemplateName(), english),
                    ec.inputMode().name(), ec.partTotal(), ec.maxPerQuestion(), ec.cellMax(),
                    ec.status() == null ? null : ec.status().name(), ec.source(),
                    ec.isOverridden(), ec.needsReview(),
                    fingerprint(c.fingerprint()), fingerprint(ec.previous()),
                    ec.issues().stream().map(this::issue).toList(),
                    ec.blockPoints().stream()
                            .map(bp -> new ExamScoringApi.BlockPoint(bp.blockId(), bp.blockName(),
                                    bp.questionCount(), bp.pointsPerQuestion()))
                            .toList());
        }).toList();

        List<ExamScoringApi.Override> overrideViews = sheet.overrides().stream()
                .map(ov -> new ExamScoringApi.Override(ov.scope().name(), ov.partId(), ov.subjectCode(),
                        ov.questionType().name(), ov.rule(), ov.ruleTemplateCode(),
                        ov.effectiveInputMode().name(), ov.partTotal(),
                        ov.status() == null ? null : ov.status().name(), ov.source()))
                .toList();

        ExamScoringSheet.Source source = sheet.source() != null ? sheet.source() : store.source(exam, false);
        String label = null;
        if (source.templateCode() != null) {
            ExamTemplate tpl = templates.findProvenance(source.templateCode());
            label = tpl == null ? null : tpl.getLabel();
        }
        ExamScoringApi.Source sourceView = new ExamScoringApi.Source(source.templateCode(), label, kindCode,
                store.kindNameOf(exam, english), source.scope(), source.partCode(), source.subjectCode(),
                source.structureYear(), Boolean.TRUE.equals(source.migrated()));

        ScoringEvaluation.AutoChecks ch = result.checks();
        ExamScoringApi.AutoChecks checksView = new ExamScoringApi.AutoChecks(
                ch.scaleMatched(), ch.questionCountMatched(), ch.allTypesHaveRules(),
                ch.conventionRuleCount(), ch.undefinedRuleCount(), ch.needsReviewCount(),
                ch.mismatchedUnitIds(), ch.canCompleteStep3());

        return new ExamScoringApi.Response(
                exam.getId(),
                exam.getRevision() == null ? 0 : exam.getRevision(),
                sourceView,
                result.setupMode().name(),
                kindDefaults,
                overallDefaultStatus.name(),
                templateViews,
                unitViews,
                cellViews,
                overrideViews,
                sheet.examRule(),
                sheet.settings(),
                checksView,
                result.sheetIssues().stream().map(this::issue).toList(),
                result.examTotal(),
                result.examTargetScale(),
                result.examComplete(),
                result.blocking(),
                result.units().stream().anyMatch(ScoringEvaluation.UnitSummary::hasOverride));
    }

    private static String localizedTemplateName(ScoringCatalog catalog, String code, String fallback, boolean english) {
        if (code == null) return fallback;
        ScoringCatalog.TemplateEntry tpl = catalog.template(code);
        if (tpl == null) return fallback;
        if (english && tpl.nameEn() != null && !tpl.nameEn().isBlank()) return tpl.nameEn();
        return tpl.name() != null ? tpl.name() : fallback;
    }

    private static String cellUniqueId(ScoringPositions.Cell c) {
        String opt = c.option() == null ? "" : (c.option().id() != null ? c.option().id() : c.option().code());
        return c.cellKey() + "|" + (opt == null ? "" : opt);
    }

    private ExamScoringApi.Issue issue(ScoringEvaluation.Issue issue) {
        return new ExamScoringApi.Issue(issue.code(), issue.cellKey(), issue.field(), issue.blocking(), issue.args());
    }

    private static ExamScoringApi.Fingerprint fingerprint(ExamScoringSheet.Fingerprint fp) {
        return fp == null ? null : new ExamScoringApi.Fingerprint(fp.questionCount(), fp.unitsPerQuestion(), fp.omitted());
    }

    private Map<String, Object> auditView(ExamScoringSheet sheet) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("overrides", sheet.overrides().size());
        view.put("examRule", sheet.examRule() != null);
        view.put("bands", sheet.settings().bands().size());
        return view;
    }

    private ExamStructureDocument document(UUID examId) {
        ExamStructureCodec codec = new ExamStructureCodec(mapper);
        return structures.findById(examId)
                .map(structure -> new ExamStructureDocument(codec.read(structure.getParts()).parts(),
                        codec.readQuotas(structure.getExamQuotas())))
                .orElse(new ExamStructureDocument(List.of()));
    }

    private Exam requireExam(UUID examId) {
        return exams.findByIdAndDeletedAtIsNull(examId).orElseThrow(() -> notFound(examId));
    }

    private NotFoundException notFound(UUID id) {
        return new NotFoundException(messages.get("error.notFound", "EXAM", id));
    }

    private void requireRevision(Long expected, Long current) {
        long cur = current == null ? 0L : current;
        if (expected == null || expected != cur) {
            throw new VersionConflictException(ExamErrorCodes.REVISION_CONFLICT,
                    messages.get(ExamErrorCodes.REVISION_CONFLICT));
        }
    }
}
