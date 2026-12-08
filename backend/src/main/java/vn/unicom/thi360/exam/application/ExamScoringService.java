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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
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
import vn.unicom.thi360.exam.domain.scoring.ExamScoringSheet;
import vn.unicom.thi360.exam.domain.scoring.ScoringBasis;
import vn.unicom.thi360.exam.domain.scoring.ScoringEvaluation;
import vn.unicom.thi360.exam.domain.scoring.ScoringPositions;
import vn.unicom.thi360.exam.domain.scoring.ScoringSync;
import vn.unicom.thi360.exam.infrastructure.ExamRepository;
import vn.unicom.thi360.exam.infrastructure.ExamStructureRepository;
import vn.unicom.thi360.exam.spi.ScoringMode;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringRules;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.VersionConflictException;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

/**
 * Bước "Thiết lập điểm" của bài thi (UNI-3061): đọc, lưu, khôi phục mặc định và chấm thử biểu điểm của bản nháp.
 * Chấm thử dùng {@link ScoringRules} — cùng bộ xử lý với chấm thật.
 */
@Service
public class ExamScoringService {

    public static final String SCORING_INVALID = "EXAM_SCORING_INVALID";
    public static final String SCORING_BLOCKED = "EXAM_SCORING_INCOMPLETE";
    private static final int MAX_DECIMALS = 4;
    private static final Set<String> RESTORE_SCOPES = Set.of("EXAM", "PART", "SECTION", "ROW");

    private final ExamRepository exams;
    private final ExamStructureRepository structures;
    private final ExamScoringStore store;
    private final ExamService examService;
    private final ExamTemplateService templates;
    private final AuditRecorder audit;
    private final CurrentUserProvider currentUser;
    private final AppMessages messages;
    private final ObjectMapper mapper;
    private final Clock clock;

    public ExamScoringService(ExamRepository exams, ExamStructureRepository structures, ExamScoringStore store,
            ExamService examService, ExamTemplateService templates, AuditRecorder audit,
            CurrentUserProvider currentUser, AppMessages messages, ObjectMapper mapper, Clock clock) {
        this.exams = exams;
        this.structures = structures;
        this.store = store;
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
        Exam exam = exams.findByIdForUpdate(examId).orElseThrow(() -> notFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet before = store.load(exam, doc);
        ExamScoringSheet sheet = toSheet(exam, doc, before, request);
        UUID actor = currentUser.requireCurrentUser().id();
        Instant now = Instant.now(clock);
        persist(exam, sheet, actor, now);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_UPDATE")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .before(auditView(before))
                .after(auditView(sheet))
                .build());
        Exam saved = requireExam(examId);
        return response(saved, document(examId), sheet);
    }

    @Transactional
    public ExamScoringApi.RestoreResponse restore(UUID examId, ExamScoringApi.RestoreRequest request) {
        if (!RESTORE_SCOPES.contains(request.scope())) {
            throw invalid(List.of(new FieldError("scope", "INVALID", messages.get(SCORING_INVALID))));
        }
        Exam exam = exams.findByIdForUpdate(examId).orElseThrow(() -> notFound(examId));
        requireRevision(request.expectedRevision(), exam.getRevision());
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet current = store.load(exam, doc);
        ExamScoringSheet defaults = store.defaultsFor(exam, doc, false);
        Predicate<ScoringPositions.Position> inScope = position -> switch (request.scope()) {
            case "PART" -> Objects.equals(position.partId(), request.targetId());
            case "SECTION" -> Objects.equals(position.sectionId(), request.targetId());
            case "ROW" -> Objects.equals(position.blockId(), request.targetId());
            default -> true;
        };
        ScoringEvaluation.Result now = ScoringEvaluation.evaluate(doc, current);
        ExamScoringSheet restoredSheet = restored(current, defaults, doc, request, inScope);
        ScoringEvaluation.Result after = ScoringEvaluation.evaluate(doc, restoredSheet);
        List<ExamScoringApi.RestoreChange> changes = new ArrayList<>();
        for (int i = 0; i < now.positions().size(); i++) {
            ScoringEvaluation.Evaluated was = now.positions().get(i);
            ScoringEvaluation.Evaluated will = after.positions().get(i);
            if (!inScope.test(was.position())) continue;
            if (Objects.equals(was.rule(), will.rule()) && Objects.equals(rowOf(was), rowOf(will))) continue;
            changes.add(new ExamScoringApi.RestoreChange(was.position().blockId(), was.position().block().name(),
                    was.rule(), will.rule(), was.maxPerQuestion(), will.maxPerQuestion()));
        }
        if (!request.apply()) return new ExamScoringApi.RestoreResponse(changes, false, null);
        UUID actor = currentUser.requireCurrentUser().id();
        Instant at = Instant.now(clock);
        persist(exam, restoredSheet, actor, at);
        audit.record(AuditEvent.builder("EXAM", "EXAM.SCORING_RESTORE")
                .target("EXAM", exam.getId().toString(), exam.getCode())
                .after(Map.of("scope", request.scope(), "targetId", request.targetId() == null ? "" : request.targetId(),
                        "changedRows", changes.size()))
                .build());
        return new ExamScoringApi.RestoreResponse(changes, true,
                response(requireExam(examId), document(examId), restoredSheet));
    }

    private static ExamScoringSheet.Row rowOf(ScoringEvaluation.Evaluated evaluated) {
        return evaluated.row();
    }

    private static ExamScoringSheet restored(ExamScoringSheet current, ExamScoringSheet defaults,
            ExamStructureDocument doc, ExamScoringApi.RestoreRequest request,
            Predicate<ScoringPositions.Position> inScope) {
        if ("EXAM".equals(request.scope())) return defaults;
        Map<String, ExamScoringSheet.Row> rows = new LinkedHashMap<>();
        current.rows().forEach(row -> rows.put(row.blockId(), row));
        for (ScoringPositions.Position position : ScoringPositions.of(doc)) {
            if (!inScope.test(position)) continue;
            rows.remove(position.blockId());
            defaults.row(position.blockId()).ifPresent(row -> rows.put(position.blockId(), row));
        }
        List<ExamScoringSheet.ScopeRule> scopes = current.scopeRules().stream().filter(scope -> switch (request.scope()) {
            case "PART" -> !Objects.equals(scope.partId(), request.targetId());
            case "SECTION" -> !Objects.equals(scope.sectionId(), request.targetId());
            default -> true;
        }).toList();
        return new ExamScoringSheet(current.source(), current.examRule(), scopes, new ArrayList<>(rows.values()),
                current.settings());
    }

    @Transactional(readOnly = true)
    public ExamScoringApi.TrialResponse trial(UUID examId, ExamScoringApi.TrialRequest request) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        ExamScoringSheet sheet = store.load(exam, doc);
        if (request.draft() != null) sheet = toSheet(exam, doc, sheet, request.draft());
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, sheet);
        Map<String, ScoringEvaluation.Evaluated> byBlock = new HashMap<>();
        result.positions().forEach(position -> byBlock.put(position.position().blockId(), position));
        List<ExamScoringApi.TrialLine> lines = new ArrayList<>();
        BigInteger totalNum = BigInteger.ZERO;
        BigInteger totalDen = BigInteger.ONE;
        BigDecimal max = BigDecimal.ZERO;
        List<FieldError> unknown = new ArrayList<>();
        for (int i = 0; i < request.answers().size(); i++) {
            ExamScoringApi.TrialAnswer answer = request.answers().get(i);
            ScoringEvaluation.Evaluated position = byBlock.get(answer.blockId());
            if (position == null) {
                unknown.add(new FieldError("answers[" + i + "].blockId", "UNKNOWN", messages.get(SCORING_INVALID)));
                continue;
            }
            ScoringRules.Scored scored = ScoringRules.apply(position.rule(), tally(answer, position));
            BigDecimal earned = scored.earned();
            // Cộng chính xác theo phân số như ExactRational ở chấm thật (1/3 + 1/3 + 1/3 = 1, không lệch 0,9999999999).
            BigInteger[] added = addFraction(totalNum, totalDen, scored.numerator(), scored.divisor());
            totalNum = added[0];
            totalDen = added[1];
            if (scored.max() != null) max = max.add(scored.max());
            lines.add(new ExamScoringApi.TrialLine(answer.blockId(), earned, scored.max(), scored.outcome().name(),
                    scored.reason(), position.level() == null ? null : position.level().name(), position.rule()));
        }
        if (!unknown.isEmpty()) throw invalid(unknown);
        BigDecimal total = fractionToDecimal(totalNum, totalDen);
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

    static ScoringRules.Tally tally(ExamScoringApi.TrialAnswer answer, ScoringEvaluation.Evaluated position) {
        boolean blank = Boolean.TRUE.equals(answer.blank());
        if (answer.correctSelected() != null || answer.wrongSelected() != null) {
            int total = answer.totalCorrect() == null ? 1 : Math.max(1, answer.totalCorrect());
            return blank ? ScoringRules.Tally.choices(0, 0, total)
                    : ScoringRules.Tally.choices(Math.max(0, nz(answer.correctSelected())),
                            Math.max(0, nz(answer.wrongSelected())), total);
        }
        Integer units = answer.units() != null ? answer.units() : position.position().unitsPerQuestion();
        int n = units == null ? 1 : Math.max(1, units);
        int correct = Math.max(0, Math.min(n, nz(answer.correctUnits())));
        if (n == 1) return ScoringRules.Tally.single(blank, correct >= 1);
        return ScoringRules.Tally.units(n, blank ? 0 : correct, blank);
    }

    private static int nz(Integer value) {
        return value == null ? 0 : value;
    }

    /** Chặn công bố khi biểu điểm còn dòng thiếu/chưa đủ quy tắc/cần kiểm tra lại (gọi trong giao dịch công bố). */
    public void requirePublishable(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, store.load(exam, doc));
        if (!result.blocking()) return;
        List<FieldError> errors = new ArrayList<>();
        for (ScoringEvaluation.Issue issue : result.allIssues()) {
            if (!issue.blocking()) continue;
            String field = issue.blockId() == null ? issue.field() : "scoring.rows[" + issue.blockId() + "]"
                    + (issue.field() == null ? "" : "." + issue.field());
            errors.add(new FieldError(field, issue.code(), messages.get(issue.code())));
        }
        throw new BusinessRuleException(SCORING_BLOCKED, messages.get(SCORING_BLOCKED), errors);
    }

    /** Kiểm tra biểu điểm đủ để công bố và trả bản chụp ghi vào {@code exam_version.config->'scoring'}. */
    public com.fasterxml.jackson.databind.node.ObjectNode publishSnapshot(UUID examId) {
        requirePublishable(examId);
        return currentSnapshot(examId);
    }

    /** Biểu điểm của bản nháp ở dạng đóng băng khi công bố, để so bản nháp với phiên bản đã công bố. */
    public com.fasterxml.jackson.databind.node.ObjectNode currentSnapshot(UUID examId) {
        Exam exam = requireExam(examId);
        ExamStructureDocument doc = document(examId);
        return vn.unicom.thi360.exam.domain.scoring.ScoringSnapshot.write(mapper, doc, store.load(exam, doc));
    }

    /** Quy tắc hiệu lực theo mã nhóm của bản nháp (xem trước và chấm thử bài xem trước). */
    public Map<String, ScoringRule> draftRules(UUID examId) {
        Exam exam = exams.findById(examId).orElse(null);
        if (exam == null) return Map.of();
        ExamStructureDocument doc = document(examId);
        return ScoringEvaluation.evaluate(doc, store.load(exam, doc)).rulesByBlock();
    }

    /** Biểu điểm hiện hành của bản nháp (đọc trong giao dịch của người gọi). */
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

    // ------------------------------------------------------------------ chuyển đổi và kiểm tra dữ liệu gửi lên

    private ExamScoringSheet toSheet(Exam exam, ExamStructureDocument doc, ExamScoringSheet current,
            ExamScoringApi.UpdateRequest request) {
        List<FieldError> errors = new ArrayList<>();
        Map<String, ScoringPositions.Position> positions = new LinkedHashMap<>();
        Set<String> partIds = new HashSet<>();
        Set<String> sectionIds = new HashSet<>();
        for (ScoringPositions.Position position : ScoringPositions.of(doc)) {
            positions.put(position.blockId(), position);
            partIds.add(position.partId());
            if (position.sectionId() != null) sectionIds.add(position.sectionId());
        }
        doc.parts().stream().filter(Objects::nonNull).forEach(part -> partIds.add(part.id()));
        validateRule("examRule", request.examRule(), current.examRule(), errors);
        List<ExamScoringSheet.ScopeRule> scopes = new ArrayList<>();
        Set<String> scopeKeys = new HashSet<>();
        List<ExamScoringApi.ScopeRule> scopeInputs = request.scopeRules() == null ? List.of() : request.scopeRules();
        for (int i = 0; i < scopeInputs.size(); i++) {
            ExamScoringApi.ScopeRule input = scopeInputs.get(i);
            String field = "scopeRules[" + i + "]";
            if (input == null || !partIds.contains(input.partId())
                    || (input.sectionId() != null && !sectionIds.contains(input.sectionId()))) {
                errors.add(error(field, "UNKNOWN"));
                continue;
            }
            if (!scopeKeys.add(input.partId() + "/" + input.sectionId())) {
                errors.add(error(field, "DUPLICATE"));
                continue;
            }
            validateRule(field + ".rule", input.rule(), null, errors);
            scopes.add(new ExamScoringSheet.ScopeRule(input.partId(), input.sectionId(), input.rule()));
        }
        ExamScoringSheet defaults = store.defaultsFor(exam, doc, false);
        List<ExamScoringSheet.Row> rows = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<ExamScoringApi.RowInput> rowInputs = request.rows() == null ? List.of() : request.rows();
        for (int i = 0; i < rowInputs.size(); i++) {
            ExamScoringApi.RowInput input = rowInputs.get(i);
            String field = "rows[" + i + "]";
            ScoringPositions.Position position = input == null ? null : positions.get(input.blockId());
            if (position == null) {
                errors.add(error(field + ".blockId", "UNKNOWN"));
                continue;
            }
            if (!seen.add(input.blockId())) {
                errors.add(error(field + ".blockId", "DUPLICATE"));
                continue;
            }
            if (input.rule() == null && input.groupTotal() == null) continue;
            if (input.rule() == null) {
                errors.add(error(field + ".rule", "REQUIRED"));
                continue;
            }
            validateRule(field + ".rule", input.rule(),
                    current.row(input.blockId()).map(ExamScoringSheet.Row::rule).orElse(null), errors);
            if (input.groupTotal() != null && !validAmount(input.groupTotal(), false)) {
                errors.add(error(field + ".groupTotal", "INVALID"));
            }
            ScoringBasis basis = null;
            if (input.basis() != null) {
                try {
                    basis = ScoringBasis.valueOf(input.basis());
                } catch (IllegalArgumentException ex) {
                    errors.add(error(field + ".basis", "INVALID"));
                }
            }
            ExamScoringSheet.Row previous = current.row(input.blockId()).orElse(null);
            ExamScoringSheet.Row candidate = new ExamScoringSheet.Row(input.blockId(), input.rule(),
                    input.groupTotal(), basis, null, null, position.fingerprint(), null);
            boolean customized = ExamScoringStore.differs(candidate, defaults.row(input.blockId()).orElse(null));
            if (basis == null) {
                basis = previous != null && previous.basis() != null && !customized ? previous.basis()
                        : customized ? ExamScoringStore.customBasis()
                        : defaults.row(input.blockId()).map(ExamScoringSheet.Row::basis).orElse(ScoringBasis.PRACTICE);
            }
            boolean review = previous != null && previous.isNeedsReview() && !Boolean.FALSE.equals(input.needsReview());
            rows.add(new ExamScoringSheet.Row(input.blockId(), input.rule(), input.groupTotal(), basis,
                    customized ? Boolean.TRUE : null, review ? Boolean.TRUE : null, position.fingerprint(),
                    review ? previous.previous() : null));
        }
        ScoringSettings settings = request.settings() == null ? current.settings() : request.settings();
        validateSettings(settings, errors);
        if (!errors.isEmpty()) throw invalid(errors);
        return new ExamScoringSheet(current.source() != null ? current.source() : store.source(exam, false),
                request.examRule(), scopes, rows, settings);
    }

    /** {@code legacy}: quy tắc đang lưu; quy tắc chuyển đổi (QUESTION_POINTS) chỉ được giữ nguyên, không tạo mới. */
    private void validateRule(String field, ScoringRule rule, ScoringRule legacy, List<FieldError> errors) {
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
        if (rule.multiAnswer() != null) {
            checkWithin(field + ".multiAnswer.oneCorrect", rule.multiAnswer().oneCorrect(), max, errors);
            checkWithin(field + ".multiAnswer.missing", rule.multiAnswer().missing(), max, errors);
            checkWithin(field + ".multiAnswer.mixed", rule.multiAnswer().mixed(), max, errors);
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

    /** Điểm sai/bỏ trống: có thể âm (trừ điểm) nhưng không vượt điểm tối đa của câu theo trị tuyệt đối. */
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

    private void validateSettings(ScoringSettings settings, List<FieldError> errors) {
        if (settings.bands().size() > 50) errors.add(error("settings.bands", "TOO_MANY"));
    }

    private FieldError error(String field, String code) {
        return new FieldError(field, code, messages.get(SCORING_INVALID));
    }

    private BusinessRuleException invalid(List<FieldError> errors) {
        return new BusinessRuleException(SCORING_INVALID, messages.get(SCORING_INVALID), errors);
    }

    // ------------------------------------------------------------------ trình bày

    ExamScoringApi.Response response(Exam exam, ExamStructureDocument doc, ExamScoringSheet sheet) {
        ScoringEvaluation.Result result = ScoringEvaluation.evaluate(doc, sheet);
        ExamScoringSheet defaults = store.defaultsFor(exam, doc, false);
        Map<String, BigDecimal> defaultMax = ScoringEvaluation.evaluate(doc, defaults).positions().stream()
                .filter(position -> position.row() != null)
                .collect(HashMap::new, (map, position) -> map.put(position.position().blockId(),
                        position.maxPerQuestion()), HashMap::putAll);
        List<ExamScoringApi.Row> rows = new ArrayList<>();
        Map<String, BigDecimal> sections = new LinkedHashMap<>();
        Map<String, BigDecimal> options = new LinkedHashMap<>();
        Map<String, BigDecimal> parts = new LinkedHashMap<>();
        Set<String> incomplete = new HashSet<>();
        boolean choices = false;
        for (ScoringEvaluation.Evaluated evaluated : result.positions()) {
            ScoringPositions.Position position = evaluated.position();
            ExamScoringSheet.Row row = evaluated.row();
            rows.add(new ExamScoringApi.Row(position.blockId(), position.block().name(), position.partId(),
                    position.part().name(), position.part().order(), position.sectionId(), position.subjectCode(),
                    position.option() == null ? null : position.option().id(),
                    position.option() == null ? null : position.option().code(),
                    position.option() == null ? null : position.option().name(), position.pool(),
                    position.block().questionType() == null ? null : position.block().questionType().name(),
                    position.block().childAnswerType() == null ? null : position.block().childAnswerType().name(),
                    position.structureCount(), position.scoredCount(), position.unitsPerQuestion(), position.omitted(),
                    row == null ? null : row.rule(), row == null ? null : row.groupTotal(), evaluated.rule(),
                    evaluated.level() == null ? null : evaluated.level().name(), evaluated.maxPerQuestion(),
                    evaluated.rowMax(), evaluated.basis() == null ? null : evaluated.basis().name(),
                    row != null && row.isCustomized(), row != null && row.isNeedsReview(),
                    fingerprint(row == null ? position.fingerprint() : row.fingerprint()),
                    fingerprint(row == null ? null : row.previous()), defaultMax.get(position.blockId()),
                    defaults.row(position.blockId()).isPresent(), evaluated.issues().stream().map(this::issue).toList()));
            if (position.omitted()) continue;
            String sectionKey = position.sectionId();
            if (sectionKey != null) add(sections, sectionKey, evaluated.rowMax(), incomplete);
            if (position.option() != null) {
                choices = true;
                add(options, position.option().id(), evaluated.rowMax(), incomplete);
            } else if (position.pool()) {
                choices = true;
            } else {
                add(parts, position.partId(), evaluated.rowMax(), incomplete);
            }
        }
        BigDecimal examTotal = null;
        boolean complete = !choices && parts.keySet().stream().noneMatch(incomplete::contains);
        if (complete) {
            examTotal = parts.values().stream().filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        sections.replaceAll((key, value) -> incomplete.contains(key) ? null : value);
        options.replaceAll((key, value) -> incomplete.contains(key) ? null : value);
        parts.replaceAll((key, value) -> incomplete.contains(key) ? null : value);
        ExamScoringSheet.Source source = sheet.source();
        String label = null;
        if (source != null && source.templateCode() != null) {
            ExamTemplate template = templates.findProvenance(source.templateCode());
            label = template == null ? null : template.getLabel();
        }
        ExamScoringApi.Source sourceView = source == null ? null : new ExamScoringApi.Source(source.templateCode(),
                label, source.kindCode(), source.scope(), source.partCode(), source.subjectCode(),
                source.structureYear(), Boolean.TRUE.equals(source.migrated()));
        List<ExamScoringApi.ScopeRule> scopes = sheet.scopeRules().stream()
                .map(scope -> new ExamScoringApi.ScopeRule(scope.partId(), scope.sectionId(), scope.rule())).toList();
        return new ExamScoringApi.Response(exam.getId(), exam.getRevision() == null ? 0 : exam.getRevision(),
                sourceView, sheet.examRule(), scopes, rows, sheet.settings(),
                result.sheetIssues().stream().map(this::issue).toList(),
                new ExamScoringApi.Totals(sections, options, parts, examTotal, complete), result.blocking(),
                !defaults.rows().isEmpty() || defaults.examRule() != null);
    }

    private static void add(Map<String, BigDecimal> totals, String key, BigDecimal value, Set<String> incomplete) {
        if (value == null) {
            incomplete.add(key);
            totals.putIfAbsent(key, BigDecimal.ZERO);
            return;
        }
        totals.merge(key, value, BigDecimal::add);
    }

    private ExamScoringApi.Issue issue(ScoringEvaluation.Issue issue) {
        return new ExamScoringApi.Issue(issue.code(), issue.blockId(), issue.field(), issue.blocking(), issue.args());
    }

    private static ExamScoringApi.Fingerprint fingerprint(ExamScoringSheet.Fingerprint fingerprint) {
        return fingerprint == null ? null : new ExamScoringApi.Fingerprint(fingerprint.questionType(),
                fingerprint.childAnswerType(), fingerprint.questionCount(), fingerprint.unitsPerQuestion(),
                fingerprint.omitted());
    }

    private Map<String, Object> auditView(ExamScoringSheet sheet) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("rows", sheet.rows().size());
        view.put("scopeRules", sheet.scopeRules().size());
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
        return exams.findById(examId).orElseThrow(() -> notFound(examId));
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
