package vn.unicom.thi360.exam.domain.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamPartOption;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.spi.ScoringMode;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Đánh giá biểu điểm UNI-1744 v2 trên cấu trúc bài thi: giải quy tắc theo thứ tự ưu tiên
 * (ghi đè cấp phần của môn &gt; ghi đè cấp phần &gt; ghi đè cấp môn &gt; mặc định loại đề &gt; quy tắc chung bài ôn tập),
 * tính tổng điểm từng môn (hoặc từng phần khi đề không chia môn / H-SCA Tiếng Anh) so với thang tính từ cấu trúc,
 * kiểm tra tự động và chặn hoàn tất/công bố khi thiếu quy tắc hoặc lệch thang. Thuần, không I/O.
 */
public final class ScoringEvaluation {

    private static final BigDecimal SCALE_EPSILON = new BigDecimal("0.0001");
    static final BigDecimal BAND_GAP_STEP = new BigDecimal("0.01");

    /** Cấp đã cung cấp quy tắc hiệu lực cho một ô. */
    public enum Level { PART_OVERRIDE, SUBJECT_OVERRIDE, KIND_DEFAULT, EXAM_FALLBACK }

    /** Chế độ tổ chức đơn vị của cột trái: theo môn (mặc định khi có môn) hoặc theo phần (khi không gắn môn / H-SCA Anh). */
    public enum SetupMode { BY_SUBJECT, BY_PART }

    /** Ngữ cảnh bài thi để tính thang điểm từ cấu trúc. */
    public record Context(
            String kindCode,
            String buildMode,
            String scope,
            BigDecimal examMaxScore,
            ExamScoringSheet defaultSheet) {

        public static Context of(String kindCode, String buildMode, String scope, BigDecimal examMaxScore) {
            return new Context(kindCode, buildMode, scope, examMaxScore, null);
        }

        public static Context minimal(String kindCode) {
            return new Context(kindCode, "STANDARD", null, null, null);
        }
    }

    /** Vấn đề của biểu điểm; {@code blocking} chặn công bố điểm. */
    public record Issue(String code, String cellKey, String field, boolean blocking, List<String> args) {
        public Issue {
            args = args == null ? List.of() : List.copyOf(args);
        }
    }

    /** Điểm thực tế của từng khối trong ô (khi ô {@code PART_TOTAL} giữ nguyên điểm khác nhau giữa các khối khớp tổng). */
    public record BlockPoint(String blockId, String blockName, int questionCount, BigDecimal pointsPerQuestion) {
    }

    /** Một ô {@code (phần, môn, dạng câu)} sau khi đánh giá. */
    public record EvaluatedCell(
            ScoringPositions.Cell cell,
            ExamScoringSheet.Override override,
            ScoringCatalog.ResolvedDefault kindDefault,
            ScoringRule effectiveRule,
            Level level,
            String ruleTemplateCode,
            String ruleTemplateName,
            ExamScoringSheet.InputMode inputMode,
            BigDecimal partTotal,
            BigDecimal maxPerQuestion,
            BigDecimal cellMax,
            boolean needsReview,
            ExamScoringSheet.Fingerprint previous,
            List<Issue> issues,
            List<BlockPoint> blockPoints) {

        public EvaluatedCell {
            blockPoints = blockPoints == null ? List.of() : List.copyOf(blockPoints);
        }

        public boolean isOverridden() {
            return level == Level.PART_OVERRIDE || level == Level.SUBJECT_OVERRIDE;
        }

        public boolean blocking() {
            return issues.stream().anyMatch(Issue::blocking);
        }

        /** Ô {@code PART_TOTAL} đang giữ nguyên điểm khác nhau từng khối khớp đúng tổng phần thay vì chia đều. */
        public boolean preservesBlockPoints() {
            return !blockPoints.isEmpty();
        }
    }

    /** Một đơn vị ở cột trái (một Môn, hoặc một Phần khi đề không chia môn / H-SCA Tiếng Anh). */
    public record UnitSummary(
            String unitId,
            String unitKind,
            String name,
            List<String> subjectCodes,
            int questionCount,
            BigDecimal actualTotal,
            BigDecimal targetScale,
            boolean scaleMatch,
            boolean hasOverride,
            boolean needsReview,
            int missingRuleCount,
            List<EvaluatedCell> cells) {
    }

    /** Kết quả kiểm tra tự động (cột phải bước 3 + bước 4). */
    public record AutoChecks(
            boolean scaleMatched,
            boolean questionCountMatched,
            boolean allTypesHaveRules,
            int needsReviewCount,
            List<String> mismatchedUnitIds,
            boolean canCompleteStep3) {
    }

    /** Kết quả đánh giá toàn bộ biểu điểm. */
    public record Result(
            SetupMode setupMode,
            List<EvaluatedCell> cells,
            List<UnitSummary> units,
            AutoChecks checks,
            List<Issue> sheetIssues,
            Map<String, ScoringRule> rulesByBlock,
            Map<String, BigDecimal> pointsByBlock,
            BigDecimal examTotal,
            BigDecimal examTargetScale,
            boolean examComplete) {

        public boolean blocking() {
            return sheetIssues.stream().anyMatch(Issue::blocking)
                    || cells.stream().anyMatch(EvaluatedCell::blocking);
        }

        public List<Issue> allIssues() {
            List<Issue> all = new ArrayList<>(sheetIssues);
            cells.forEach(c -> all.addAll(c.issues()));
            return all;
        }
    }

    private ScoringEvaluation() {
    }

    public static Result evaluate(ExamStructureDocument doc, ExamScoringSheet sheet, ScoringCatalog catalog,
            Context context) {
        ExamScoringSheet effective = sheet == null ? ExamScoringSheet.empty() : sheet;
        ScoringCatalog effectiveCatalog = catalog == null ? ScoringCatalog.standard() : catalog;
        Context ctx = context == null
                ? Context.minimal(effective.source() == null ? null : effective.source().kindCode())
                : context;
        String kindCode = ctx.kindCode() != null ? ctx.kindCode()
                : (effective.source() == null ? null : effective.source().kindCode());

        List<ScoringPositions.Position> positions = ScoringPositions.of(doc);
        Map<String, ScoringPositions.Position> posByBlock = new LinkedHashMap<>();
        for (ScoringPositions.Position pos : positions) {
            posByBlock.put(pos.blockId(), pos);
        }
        List<ScoringPositions.Cell> rawCells = ScoringPositions.cells(doc);
        List<EvaluatedCell> evaluatedCells = new ArrayList<>(rawCells.size());
        for (ScoringPositions.Cell cell : rawCells) {
            evaluatedCells.add(evaluateCell(cell, effective, effectiveCatalog, kindCode, posByBlock));
        }

        SetupMode setupMode = resolveSetupMode(kindCode, rawCells);

        ExamScoringSheet basisDefault = ctx.defaultSheet();
        if (basisDefault == null && doc != null) {
            ExamScoringSheet.Source src = effective.source() != null ? effective.source()
                    : new ExamScoringSheet.Source(null, kindCode, ctx.scope(), null, null, null, null);
            basisDefault = ScoringDefaults.fromTemplate(src, doc, effectiveCatalog);
        }

        Map<String, BigDecimal> defaultCellMaxByKey = Map.of();
        if (basisDefault != null) {
            if (basisDefault == effective) {
                Map<String, BigDecimal> map = new LinkedHashMap<>();
                for (EvaluatedCell ec : evaluatedCells) {
                    if (!ec.cell().omitted() && ec.cellMax() != null) {
                        map.put(cellUniqueKey(ec.cell()), ec.cellMax());
                    }
                }
                defaultCellMaxByKey = map;
            } else {
                defaultCellMaxByKey = computeDefaultTotals(doc, basisDefault, effectiveCatalog, kindCode, posByBlock);
            }
        }

        List<UnitSummary> units = buildUnits(doc, setupMode, evaluatedCells, ctx, kindCode, defaultCellMaxByKey);

        // Tính rulesByBlock, pointsByBlock cho ScoringSnapshot / ScoringSync.mirror / AttemptPaperAssembler.
        Map<String, ScoringRule> rulesByBlock = new LinkedHashMap<>();
        Map<String, BigDecimal> pointsByBlock = new LinkedHashMap<>();
        for (ScoringPositions.Position pos : positions) {
            ResolvedForBlock resolved = resolveForPosition(pos, effective, effectiveCatalog, kindCode, evaluatedCells);
            if (resolved.rule() != null) rulesByBlock.put(pos.blockId(), resolved.rule());
            pointsByBlock.put(pos.blockId(), resolved.perStructureQuestion());
        }

        // Tính tổng bài & thang tổng theo từng phần (chỉ tính 1 nhánh lựa chọn, không cộng dồn các nhánh).
        String normalizedKind = ScoringCatalog.normalizeKind(kindCode);
        boolean isReview = "REVIEW".equals(ctx.buildMode());
        boolean isSpt = "SPT".equals(normalizedKind);
        boolean hscaEnglishSeparate = isHscaEnglish(normalizedKind, rawCells) && units.size() > 1;
        ExamTotals totals = computeExamTotals(doc, evaluatedCells, ctx, isReview, isSpt, hscaEnglishSeparate,
                defaultCellMaxByKey);

        // Kiểm tra tự động (mục 5.4).
        List<String> mismatched = units.stream().filter(u -> !u.scaleMatch()).map(UnitSummary::unitId).toList();
        boolean scaleMatched = mismatched.isEmpty();
        boolean allTypesHaveRules = evaluatedCells.stream().filter(c -> !c.cell().omitted())
                .noneMatch(c -> c.effectiveRule() == null || !c.effectiveRule().missingValues().isEmpty());
        int reviewCount = (int) evaluatedCells.stream().filter(c -> !c.cell().omitted())
                .filter(EvaluatedCell::needsReview).count();

        boolean questionCountMatched = checkQuestionCountMatchesStructure(doc, evaluatedCells);
        List<Issue> sheetIssues = settingsIssues(effective.settings());
        boolean hasInvalidShape = evaluatedCells.stream().filter(c -> !c.cell().omitted())
                .flatMap(c -> c.issues().stream())
                .anyMatch(i -> i.blocking() && !"SCORING_NEEDS_REVIEW".equals(i.code()));
        boolean hasBlockingSettings = sheetIssues.stream().anyMatch(Issue::blocking);
        boolean canCompleteStep3 = scaleMatched && allTypesHaveRules && !hasInvalidShape && !hasBlockingSettings;

        AutoChecks checks = new AutoChecks(scaleMatched, questionCountMatched, allTypesHaveRules,
                reviewCount, mismatched, canCompleteStep3);

        return new Result(setupMode, evaluatedCells, units, checks, sheetIssues, rulesByBlock, pointsByBlock,
                totals.examTotal(), totals.examTargetScale(), totals.examComplete());
    }

    /** Tiện ích nhanh cho bản chụp / unit test không cần ngữ cảnh bài đầy đủ. */
    public static Result evaluate(ExamStructureDocument doc, ExamScoringSheet sheet) {
        String kindCode = sheet != null && sheet.source() != null ? sheet.source().kindCode() : null;
        return evaluate(doc, sheet, ScoringCatalog.standard(), Context.minimal(kindCode));
    }

    private static SetupMode resolveSetupMode(String kindCode, List<ScoringPositions.Cell> cells) {
        String normalized = ScoringCatalog.normalizeKind(kindCode);
        // Lead chốt #7 (uninote hsca, old.md): H-SCA Tiếng Anh tính và hiển thị điểm riêng từng phần Nghe / Đọc.
        if (isHscaEnglish(normalized, cells)) {
            return SetupMode.BY_PART;
        }
        boolean anySubject = cells.stream().anyMatch(c -> c.subjectCode() != null && !c.subjectCode().isBlank());
        return anySubject ? SetupMode.BY_SUBJECT : SetupMode.BY_PART;
    }

    private static boolean isHscaEnglish(String normalizedKind, List<ScoringPositions.Cell> cells) {
        if (!"HSCA".equals(normalizedKind) || cells.isEmpty()) return false;
        boolean hasEnglish = false;
        for (ScoringPositions.Cell c : cells) {
            if (c.subjectCode() == null || c.subjectCode().isBlank()) continue;
            if (!"ANH".equalsIgnoreCase(c.subjectCode())) return false;
            hasEnglish = true;
        }
        return hasEnglish;
    }

    private static EvaluatedCell evaluateCell(ScoringPositions.Cell cell, ExamScoringSheet sheet,
            ScoringCatalog catalog, String kindCode, Map<String, ScoringPositions.Position> posByBlock) {
        ScoringCatalog.ResolvedDefault kindDef = catalog.resolve(kindCode, cell.questionType());
        ExamScoringSheet.Override partSubjectOv = cell.subjectCode() != null
                ? sheet.findOverride(ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(),
                        cell.questionType()).orElse(null)
                : null;
        ExamScoringSheet.Override partWideOv = sheet.findOverride(ExamScoringSheet.OverrideScope.PART, cell.partId(),
                null, cell.questionType()).orElse(null);
        ExamScoringSheet.Override subjectOv = cell.subjectCode() != null
                ? sheet.findOverride(ExamScoringSheet.OverrideScope.SUBJECT, null, cell.subjectCode(),
                        cell.questionType()).orElse(null)
                : null;

        ExamScoringSheet.Override chosen = partSubjectOv != null ? partSubjectOv
                : (partWideOv != null ? partWideOv : subjectOv);

        ScoringRule baseRule = null;
        Level level = null;
        String tplCode = null;
        String tplName = null;
        ExamScoringSheet.InputMode inputMode = ExamScoringSheet.InputMode.PER_QUESTION;
        BigDecimal partTotal = null;

        if (chosen != null) {
            level = chosen.scope() == ExamScoringSheet.OverrideScope.PART
                    ? Level.PART_OVERRIDE : Level.SUBJECT_OVERRIDE;
            if (chosen.ruleTemplateCode() != null) {
                ScoringCatalog.TemplateEntry tpl = catalog.template(chosen.ruleTemplateCode());
                if (tpl != null) {
                    baseRule = tpl.rule();
                    tplCode = tpl.code();
                    tplName = tpl.name();
                }
            }
            if (baseRule == null) {
                baseRule = chosen.rule();
            }
            inputMode = chosen.effectiveInputMode();
            partTotal = inputMode == ExamScoringSheet.InputMode.PART_TOTAL ? chosen.partTotal() : null;
        } else if (kindDef != null && kindDef.rule() != null) {
            baseRule = kindDef.rule();
            level = Level.KIND_DEFAULT;
            tplCode = kindDef.ruleTemplateCode();
            tplName = kindDef.ruleTemplateName();
        } else if (sheet.examRule() != null) {
            baseRule = adapt(sheet.examRule(), cell.questionType());
            level = Level.EXAM_FALLBACK;
        }

        List<BlockPoint> preserved = preservedBlockPoints(cell, posByBlock, baseRule, inputMode, partTotal);
        ScoringRule effectiveRule;
        if (!preserved.isEmpty()) {
            BigDecimal maxBlockPts = preserved.stream().map(BlockPoint::pointsPerQuestion)
                    .max(BigDecimal::compareTo).orElse(null);
            effectiveRule = applyBlockPoints(baseRule, maxBlockPts);
        } else {
            effectiveRule = applyPartTotal(baseRule, inputMode, partTotal, cell.requiredCount());
        }

        BigDecimal maxPerQ = effectiveRule == null ? null : effectiveRule.maxPerQuestion(cell.unitsPerQuestion());
        BigDecimal cellMax;
        if (cell.omitted()) {
            cellMax = null;
        } else if (inputMode == ExamScoringSheet.InputMode.PART_TOTAL && partTotal != null) {
            cellMax = plain(partTotal);
        } else if (maxPerQ != null) {
            cellMax = plain(maxPerQ.multiply(BigDecimal.valueOf(cell.requiredCount())));
        } else {
            cellMax = null;
        }

        ExamScoringSheet.ReviewTrack track = sheet.findTrack(cell.partId(), cell.subjectCode(), cell.questionType())
                .orElse(null);
        boolean needsReview = track != null && track.isNeedsReview();
        ExamScoringSheet.Fingerprint prev = track == null ? null : track.previous();

        List<Issue> issues = cell.omitted() ? List.of()
                : cellIssues(cell, effectiveRule, needsReview, inputMode, partTotal, !preserved.isEmpty());

        return new EvaluatedCell(cell, chosen, kindDef, effectiveRule, level, tplCode, tplName,
                inputMode, partTotal, maxPerQ == null ? null : plain(maxPerQ), cellMax,
                needsReview, prev, issues, preserved);
    }

    /**
     * Khi ô dùng {@code PART_TOTAL} và gồm nhiều khối active có điểm khác nhau mà tổng hiện tại của chúng đã bằng đúng
     * {@code partTotal} (vd. Văn THPTQG 5×0,8 + 1×2 + 1×4 = 10), giữ nguyên điểm từng khối thay vì chia đều; chỉ chia
     * đều lại khi người soạn đổi {@code partTotal} khác tổng hiện tại.
     */
    private static List<BlockPoint> preservedBlockPoints(ScoringPositions.Cell cell,
            Map<String, ScoringPositions.Position> posByBlock, ScoringRule baseRule,
            ExamScoringSheet.InputMode inputMode, BigDecimal partTotal) {
        if (cell.omitted() || baseRule == null || inputMode != ExamScoringSheet.InputMode.PART_TOTAL
                || partTotal == null || partTotal.signum() <= 0 || !ScoringDefaults.supportsPartTotal(baseRule.mode())) {
            return List.of();
        }
        List<BlockPoint> items = new ArrayList<>();
        Set<BigDecimal> distinct = new LinkedHashSet<>();
        ExactFraction sum = ExactFraction.ZERO;
        int totalCount = 0;
        for (String blockId : cell.blockIds()) {
            ScoringPositions.Position pos = posByBlock.get(blockId);
            if (pos == null || pos.omitted()) continue;
            BigDecimal perQ = blockPerQuestionPoints(pos);
            Integer count = pos.scoredCount();
            if (perQ == null || count == null || count <= 0) {
                return List.of();
            }
            items.add(new BlockPoint(pos.blockId(), pos.block().name(), count, perQ));
            distinct.add(perQ);
            sum = sum.add(ExactFraction.of(perQ).multiply(count));
            totalCount += count;
        }
        if (items.size() < 2 || distinct.size() < 2) {
            return List.of();
        }
        if (totalCount == cell.requiredCount()) {
            return sum.equals(ExactFraction.of(partTotal)) ? List.copyOf(items) : List.of();
        }
        return List.of();
    }

    private static BigDecimal blockPerQuestionPoints(ScoringPositions.Position pos) {
        if (pos == null || pos.omitted()) return null;
        BigDecimal raw = pos.block().requiredPointsPerQuestion();
        if (raw == null || raw.signum() <= 0) return null;
        return pos.block().questionType() == QuestionType.CLOZE
                && pos.unitsPerQuestion() != null && pos.unitsPerQuestion() > 0
                ? plain(raw.multiply(BigDecimal.valueOf(pos.unitsPerQuestion())))
                : plain(raw);
    }

    static ScoringRule applyBlockPoints(ScoringRule rule, BigDecimal points) {
        if (rule == null || points == null) return rule;
        BigDecimal value = plain(points);
        if (rule.mode() == ScoringMode.PER_UNIT) {
            return new ScoringRule(rule.mode(), value, null, rule.levels(), rule.multiAnswer(),
                    rule.wrongPoints(), rule.blankPoints(), rule.children());
        }
        if (rule.mode() == ScoringMode.MULTI_ANSWER && rule.multiAnswer() != null) {
            ScoringRule.MultiAnswerConfig scaled = scaleMultiAnswer(rule.multiAnswer(), rule.maxPerQuestion(1), value);
            return new ScoringRule(rule.mode(), value, rule.unitPoints(), rule.levels(), scaled,
                    rule.wrongPoints(), rule.blankPoints(), rule.children());
        }
        return new ScoringRule(rule.mode(), value, rule.unitPoints(), rule.levels(), rule.multiAnswer(),
                rule.wrongPoints(), rule.blankPoints(), rule.children());
    }

    static ScoringRule applyPartTotal(ScoringRule rule, ExamScoringSheet.InputMode inputMode, BigDecimal partTotal,
            int count) {
        if (rule == null || inputMode != ExamScoringSheet.InputMode.PART_TOTAL || partTotal == null || count <= 0) {
            return rule;
        }
        if (!ScoringDefaults.supportsPartTotal(rule.mode())) return rule;
        BigDecimal each = splitTotal(partTotal, count);
        BigDecimal exactTotal = splitExact(partTotal, count) ? null : plain(partTotal);
        Integer exactCount = exactTotal == null ? null : count;
        if (rule.mode() == ScoringMode.PER_UNIT) {
            return new ScoringRule(rule.mode(), each, null, rule.levels(), rule.multiAnswer(),
                    rule.wrongPoints(), rule.blankPoints(), rule.children(),
                    exactTotal, exactCount);
        }
        if (rule.mode() == ScoringMode.MULTI_ANSWER && rule.multiAnswer() != null) {
            ScoringRule.MultiAnswerConfig scaled = scaleMultiAnswer(rule.multiAnswer(), rule.maxPerQuestion(1), each);
            return new ScoringRule(rule.mode(), each, rule.unitPoints(), rule.levels(), scaled,
                    rule.wrongPoints(), rule.blankPoints(), rule.children(),
                    exactTotal, exactCount);
        }
        return new ScoringRule(rule.mode(), each, rule.unitPoints(), rule.levels(), rule.multiAnswer(),
                rule.wrongPoints(), rule.blankPoints(), rule.children(),
                exactTotal, exactCount);
    }

    private static ScoringRule.MultiAnswerConfig scaleMultiAnswer(ScoringRule.MultiAnswerConfig config,
            BigDecimal oldMax, BigDecimal newMax) {
        if (config.tables() == null || config.tables().isEmpty() || newMax == null || newMax.signum() <= 0) {
            return config;
        }
        if (oldMax == null || oldMax.signum() <= 0 || oldMax.compareTo(newMax) == 0) {
            return config;
        }
        Map<Integer, List<BigDecimal>> scaledTables = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<BigDecimal>> entry : config.tables().entrySet()) {
            Integer n = entry.getKey();
            List<BigDecimal> row = entry.getValue();
            if (row == null) {
                scaledTables.put(n, null);
                continue;
            }
            List<BigDecimal> nextRow = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                BigDecimal v = row.get(i);
                if (v == null) {
                    nextRow.add(null);
                } else if (n != null && i == n - 1 && v.compareTo(oldMax) == 0) {
                    nextRow.add(plain(newMax));
                } else {
                    nextRow.add(plain(v.multiply(newMax).divide(oldMax, 10, RoundingMode.HALF_UP)));
                }
            }
            scaledTables.put(n, List.copyOf(nextRow));
        }
        return new ScoringRule.MultiAnswerConfig(scaledTables, config.wrongPolicy(), config.wrongPenalty());
    }

    /**
     * Điểm tối đa mỗi câu hiệu lực của một ô ở chế độ {@code PART_TOTAL}: nếu ô giữ nguyên điểm riêng từng nhóm
     * khớp đúng tổng phần thì lấy điểm/câu lớn nhất trên các nhóm (trùng {@link #evaluateCell} và giao diện web);
     * ngược lại chia đều {@code partTotal / requiredCount}.
     */
    public static BigDecimal partTotalMaxPerQuestion(ScoringPositions.Cell cell,
            Map<String, ScoringPositions.Position> posByBlock, ScoringRule baseRule, BigDecimal partTotal) {
        if (cell == null || partTotal == null || cell.requiredCount() <= 0) return null;
        List<BlockPoint> preserved = preservedBlockPoints(
                cell, posByBlock, baseRule, ExamScoringSheet.InputMode.PART_TOTAL, partTotal);
        if (!preserved.isEmpty()) {
            return preserved.stream()
                    .map(BlockPoint::pointsPerQuestion)
                    .max(BigDecimal::compareTo)
                    .orElse(null);
        }
        return splitTotal(partTotal, cell.requiredCount());
    }

    public static BigDecimal splitTotal(BigDecimal total, int count) {
        return total.divide(BigDecimal.valueOf(count), 10, RoundingMode.HALF_UP).stripTrailingZeros();
    }

    public static boolean splitExact(BigDecimal total, int count) {
        try {
            total.divide(BigDecimal.valueOf(count));
            return true;
        } catch (ArithmeticException inexact) {
            return false;
        }
    }

    private static List<Issue> cellIssues(ScoringPositions.Cell cell, ScoringRule rule,
            boolean needsReview, ExamScoringSheet.InputMode inputMode, BigDecimal partTotal,
            boolean preservesBlockPoints) {
        List<Issue> issues = new ArrayList<>();
        String key = cell.cellKey();
        if (rule == null) {
            issues.add(new Issue("SCORING_RULE_MISSING", key, null, true, List.of()));
            return issues;
        }
        if (needsReview) {
            issues.add(new Issue("SCORING_NEEDS_REVIEW", key, null, true, List.of()));
        }
        for (String field : rule.missingValues()) {
            issues.add(new Issue("SCORING_RULE_INCOMPLETE", key, field, true, List.of(field)));
        }
        String mismatch = modeMismatch(rule.mode(), cell.questionType());
        if (mismatch != null) {
            issues.add(new Issue(mismatch, key, "mode", true, List.of(rule.mode().name())));
        }
        if (rule.mode() == ScoringMode.COUNT_TABLE && rule.levels() != null) {
            if (cell.unitsPerQuestion() != null && rule.levels().size() != cell.unitsPerQuestion() + 1) {
                issues.add(new Issue("SCORING_LEVELS_SIZE", key, "levels", true,
                        List.of(String.valueOf(cell.unitsPerQuestion() + 1), String.valueOf(rule.levels().size()))));
            }
            if (!nonDecreasing(rule.levels())) {
                issues.add(new Issue("SCORING_LEVELS_ORDER", key, "levels", true, List.of()));
            }
        }
        if (rule.mode() == ScoringMode.PER_UNIT && rule.unitPoints() != null && cell.unitsPerQuestion() == null) {
            issues.add(new Issue("SCORING_UNITS_UNKNOWN", key, "unitPoints", false, List.of()));
        }
        if (rule.mode() != ScoringMode.QUESTION_POINTS) {
            BigDecimal max = rule.maxPerQuestion(cell.unitsPerQuestion());
            if (max != null && max.signum() <= 0) {
                issues.add(new Issue("SCORING_MAX_NOT_POSITIVE", key, "points", true, List.of()));
            }
            if (rule.mode() == ScoringMode.MULTI_ANSWER && rule.multiAnswer() != null
                    && rule.multiAnswer().wrongPolicy() == ScoringRule.WrongSelectionPolicy.DEDUCT_PER_WRONG) {
                BigDecimal penalty = rule.multiAnswer().wrongPenalty();
                if (penalty != null) {
                    if (penalty.signum() <= 0) {
                        issues.add(new Issue("SCORING_MULTI_PENALTY_NOT_POSITIVE", key, "multiAnswer.wrongPenalty",
                                true, List.of()));
                    } else if (max != null && penalty.compareTo(max) > 0) {
                        issues.add(new Issue("SCORING_MULTI_PENALTY_EXCEEDS_MAX", key, "multiAnswer.wrongPenalty",
                                true, List.of(plain(max).toPlainString())));
                    }
                }
            }
        }
        if (!preservesBlockPoints && inputMode == ExamScoringSheet.InputMode.PART_TOTAL && partTotal != null
                && cell.requiredCount() > 0 && !splitExact(partTotal, cell.requiredCount())) {
            issues.add(new Issue("SCORING_TOTAL_SPLIT_INEXACT", key, "partTotal", false,
                    List.of(partTotal.toPlainString(), String.valueOf(cell.requiredCount()))));
        }
        return issues;
    }

    public static String modeMismatch(ScoringMode mode, QuestionType type) {
        if (mode == ScoringMode.QUESTION_POINTS) return null;
        boolean essay = type == QuestionType.ESSAY;
        if (essay != (mode == ScoringMode.MANUAL)) return "SCORING_MODE_TYPE";
        if (mode == ScoringMode.MULTI_ANSWER && type != QuestionType.MULTIPLE_CHOICE) return "SCORING_MODE_TYPE";
        if ((mode == ScoringMode.COUNT_TABLE || mode == ScoringMode.PER_UNIT) && type != null
                && type != QuestionType.TRUE_FALSE && type != QuestionType.MATCHING && type != QuestionType.CLOZE) {
            return "SCORING_MODE_TYPE";
        }
        return null;
    }

    static boolean nonDecreasing(List<BigDecimal> levels) {
        for (int i = 1; i < levels.size(); i++) {
            BigDecimal prev = levels.get(i - 1);
            BigDecimal cur = levels.get(i);
            if (prev != null && cur != null && cur.compareTo(prev) < 0) return false;
        }
        return true;
    }

    static ScoringRule adapt(ScoringRule rule, QuestionType type) {
        if (rule.mode() == ScoringMode.QUESTION_POINTS) return rule;
        if (type == QuestionType.ESSAY && rule.mode() != ScoringMode.MANUAL) {
            return ScoringRule.manual(rule.maxPerQuestion(1));
        }
        if (type != QuestionType.ESSAY && rule.mode() == ScoringMode.MANUAL) {
            return ScoringRule.fixed(rule.points());
        }
        return rule;
    }

    private record ResolvedForBlock(ScoringRule rule, BigDecimal perStructureQuestion) {
    }

    private static ResolvedForBlock resolveForPosition(ScoringPositions.Position pos, ExamScoringSheet sheet,
            ScoringCatalog catalog, String kindCode, List<EvaluatedCell> cells) {
        QuestionBlock block = pos.block();
        if (block.questionType() == QuestionType.QUESTION_SET && block.childAnswerType() == null) {
            // Câu chùm không định rõ 1 dạng câu con: giải theo từng dạng câu con (từ childConditions + bộ mặc định).
            QuestionType primaryType = !block.childConditions().isEmpty()
                    && block.childConditions().getFirst().answerType() != null
                    ? block.childConditions().getFirst().answerType() : QuestionType.SINGLE_CHOICE;
            EvaluatedCell primaryCell = findCellFor(pos.partId(), pos.subjectCode(), primaryType, cells);
            ScoringRule base = primaryCell != null ? primaryCell.effectiveRule()
                    : resolveDirect(pos.partId(), pos.subjectCode(), primaryType, sheet, catalog, kindCode);
            if (base == null) return new ResolvedForBlock(null, null);

            Map<QuestionType, ScoringRule> childRules = new EnumMap<>(QuestionType.class);
            Set<QuestionType> candidateTypes = new LinkedHashSet<>();
            for (ChildCondition cond : block.childConditions()) {
                if (cond.answerType() != null) candidateTypes.add(cond.answerType());
            }
            candidateTypes.addAll(catalog.defaultsForKind(kindCode).keySet());
            for (ExamScoringSheet.Override ov : sheet.overrides()) {
                if (ov.questionType() != null) candidateTypes.add(ov.questionType());
            }
            for (QuestionType childType : candidateTypes) {
                if (childType == QuestionType.QUESTION_SET) continue;
                EvaluatedCell childCell = findCellFor(pos.partId(), pos.subjectCode(), childType, cells);
                ScoringRule childRule = childCell != null ? childCell.effectiveRule()
                        : resolveDirect(pos.partId(), pos.subjectCode(), childType, sheet, catalog, kindCode);
                if (childRule != null && !ScoringDefaults.rulesEquivalent(childRule, base)) {
                    childRules.put(childType, childRule);
                }
            }
            ScoringRule combined = childRules.isEmpty() ? base : base.withChildren(childRules);
            BigDecimal perQ = base.maxPerQuestion(1);
            return new ResolvedForBlock(combined, perQ);
        }

        QuestionType type = ScoringPositions.effectiveCellType(pos);
        EvaluatedCell cell = findCellFor(pos.partId(), pos.subjectCode(), pos.blockId(), type, cells);
        ScoringRule rule = cell != null ? ruleForBlock(pos, cell)
                : resolveDirect(pos.partId(), pos.subjectCode(), type, sheet, catalog, kindCode);
        if (rule == null) return new ResolvedForBlock(null, null);
        BigDecimal maxPerQ = rule.maxPerQuestion(pos.unitsPerQuestion());
        BigDecimal perStructure = perStructureQuestion(pos, rule, maxPerQ);
        return new ResolvedForBlock(rule, perStructure);
    }

    private static ScoringRule ruleForBlock(ScoringPositions.Position pos, EvaluatedCell cell) {
        if (!pos.omitted() && cell.preservesBlockPoints() && cell.effectiveRule() != null) {
            for (BlockPoint bp : cell.blockPoints()) {
                if (Objects.equals(bp.blockId(), pos.blockId())) {
                    return applyBlockPoints(cell.effectiveRule(), bp.pointsPerQuestion());
                }
            }
            if (cell.cell().blockIds().contains(pos.blockId())) {
                BigDecimal perQ = blockPerQuestionPoints(pos);
                if (perQ != null) {
                    return applyBlockPoints(cell.effectiveRule(), perQ);
                }
            }
        }
        return cell.effectiveRule();
    }

    private static EvaluatedCell findCellFor(String partId, String subjectCode, QuestionType type,
            List<EvaluatedCell> cells) {
        return findCellFor(partId, subjectCode, null, type, cells);
    }

    private static EvaluatedCell findCellFor(String partId, String subjectCode, String blockId, QuestionType type,
            List<EvaluatedCell> cells) {
        if (blockId != null) {
            for (EvaluatedCell c : cells) {
                if (Objects.equals(c.cell().partId(), partId)
                        && c.cell().questionType() == type
                        && c.cell().blockIds().contains(blockId)) {
                    return c;
                }
            }
        }
        for (EvaluatedCell c : cells) {
            if (Objects.equals(c.cell().partId(), partId)
                    && Objects.equals(c.cell().subjectCode(), subjectCode)
                    && c.cell().questionType() == type) {
                return c;
            }
        }
        for (EvaluatedCell c : cells) {
            if (Objects.equals(c.cell().partId(), partId)
                    && c.cell().subjectCode() == null
                    && c.cell().questionType() == type) {
                return c;
            }
        }
        for (EvaluatedCell c : cells) {
            if (Objects.equals(c.cell().partId(), partId) && c.cell().questionType() == type) {
                return c;
            }
        }
        return null;
    }

    private static ScoringRule resolveDirect(String partId, String subjectCode, QuestionType type,
            ExamScoringSheet sheet, ScoringCatalog catalog, String kindCode) {
        ExamScoringSheet.Override ov = (subjectCode != null
                ? sheet.findOverride(ExamScoringSheet.OverrideScope.PART, partId, subjectCode, type).orElse(null)
                : null);
        if (ov == null) ov = sheet.findOverride(ExamScoringSheet.OverrideScope.PART, partId, null, type).orElse(null);
        if (ov == null && subjectCode != null) {
            ov = sheet.findOverride(ExamScoringSheet.OverrideScope.SUBJECT, null, subjectCode, type).orElse(null);
        }
        if (ov != null) {
            if (ov.ruleTemplateCode() != null) {
                ScoringRule tplRule = catalog.resolveTemplateRule(ov.ruleTemplateCode());
                if (tplRule != null) return tplRule;
            }
            return ov.rule();
        }
        ScoringCatalog.ResolvedDefault def = catalog.resolve(kindCode, type);
        if (def != null && def.rule() != null) return def.rule();
        return sheet.examRule() == null ? null : adapt(sheet.examRule(), type);
    }

    private static BigDecimal perStructureQuestion(ScoringPositions.Position pos, ScoringRule rule,
            BigDecimal maxPerQ) {
        if (pos.block().questionType() == QuestionType.CLOZE) {
            if (rule.mode() == ScoringMode.PER_UNIT && rule.unitPoints() != null) return plain(rule.unitPoints());
            Integer units = pos.unitsPerQuestion();
            return maxPerQ == null || units == null || units <= 0 ? null
                    : plain(maxPerQ.divide(BigDecimal.valueOf(units), 10, RoundingMode.HALF_UP));
        }
        return maxPerQ == null ? null : plain(maxPerQ);
    }

    private static Map<String, BigDecimal> computeDefaultTotals(ExamStructureDocument doc,
            ExamScoringSheet defaultSheet, ScoringCatalog catalog, String kindCode,
            Map<String, ScoringPositions.Position> posByBlock) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        for (ScoringPositions.Cell cell : ScoringPositions.cells(doc)) {
            EvaluatedCell ec = evaluateCell(cell, defaultSheet, catalog, kindCode, posByBlock);
            if (!cell.omitted() && ec.cellMax() != null) {
                map.put(cellUniqueKey(cell), ec.cellMax());
            }
        }
        return map;
    }

    private static String cellUniqueKey(ScoringPositions.Cell cell) {
        String opt = cell.option() == null ? "" : ScoringPositions.optionKey(cell.option());
        return cell.cellKey() + "|" + (opt == null ? "" : opt);
    }

    private static List<UnitSummary> buildUnits(ExamStructureDocument doc, SetupMode setupMode,
            List<EvaluatedCell> evaluatedCells, Context ctx, String kindCode,
            Map<String, BigDecimal> defaultCellMaxByKey) {
        String normalizedKind = ScoringCatalog.normalizeKind(kindCode);
        boolean isReview = "REVIEW".equals(ctx.buildMode());
        boolean isSpt = "SPT".equals(normalizedKind);

        Map<String, List<EvaluatedCell>> activeByPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : evaluatedCells) {
            if (!ec.cell().omitted()) {
                activeByPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
            }
        }

        Map<String, List<EvaluatedCell>> grouped = new LinkedHashMap<>();
        Map<String, String> kinds = new LinkedHashMap<>();
        Map<String, String> names = new LinkedHashMap<>();
        Map<String, ExamPart> partByUnit = new LinkedHashMap<>();

        if (setupMode == SetupMode.BY_PART) {
            if (doc != null) {
                for (ExamPart part : doc.parts()) {
                    if (part == null) continue;
                    grouped.put(part.id(), new ArrayList<>());
                    kinds.put(part.id(), "PART");
                    names.put(part.id(), part.name() != null ? part.name() : part.id());
                    partByUnit.put(part.id(), part);
                }
            }
            for (EvaluatedCell ec : evaluatedCells) {
                String uid = ec.cell().partId();
                grouped.computeIfAbsent(uid, ignored -> new ArrayList<>()).add(ec);
                kinds.putIfAbsent(uid, "PART");
                names.putIfAbsent(uid, ec.cell().part().name() != null ? ec.cell().part().name() : uid);
                partByUnit.putIfAbsent(uid, ec.cell().part());
            }
        } else {
            for (EvaluatedCell ec : evaluatedCells) {
                boolean hasSubject = ec.cell().subjectCode() != null && !ec.cell().subjectCode().isBlank();
                String uid = hasSubject ? ec.cell().subjectCode() : ec.cell().partId();
                grouped.computeIfAbsent(uid, ignored -> new ArrayList<>()).add(ec);
                kinds.putIfAbsent(uid, hasSubject ? "SUBJECT" : "PART");
                names.putIfAbsent(uid, hasSubject ? uid
                        : (ec.cell().part().name() != null ? ec.cell().part().name() : uid));
                if (!hasSubject) {
                    partByUnit.putIfAbsent(uid, ec.cell().part());
                }
            }
        }

        List<UnitSummary> units = new ArrayList<>(grouped.size());
        for (Map.Entry<String, List<EvaluatedCell>> entry : grouped.entrySet()) {
            String unitId = entry.getKey();
            String unitKind = kinds.getOrDefault(unitId, "SUBJECT");
            List<EvaluatedCell> unitCells = entry.getValue();
            List<EvaluatedCell> activeCells = unitCells.stream().filter(c -> !c.cell().omitted()).toList();
            boolean hasOmitted = unitCells.stream().anyMatch(c -> c.cell().omitted());

            LinkedHashSet<String> subjectCodeSet = new LinkedHashSet<>();
            for (EvaluatedCell c : unitCells) {
                if (c.cell().subjectCode() != null && !c.cell().subjectCode().isBlank()) {
                    subjectCodeSet.add(c.cell().subjectCode());
                }
            }
            List<String> subjectCodes = List.copyOf(subjectCodeSet);

            int questionCount;
            BigDecimal actualTotal;
            BigDecimal targetScale;
            if ("PART".equals(unitKind)) {
                ExamPart part = partByUnit.get(unitId);
                questionCount = part != null ? partRequiredQuestionCount(part, activeCells)
                        : unitQuestionCount(activeCells);
                actualTotal = part != null ? partActualTotal(part, activeCells) : unitTotal(activeCells);
                if (isReview) {
                    targetScale = null;
                } else if (isSpt) {
                    targetScale = part != null ? partDefaultTotal(part, activeCells, defaultCellMaxByKey)
                            : defaultUnitTotal(activeCells, defaultCellMaxByKey);
                } else if (part != null && part.maxPoints() != null && !hasOmitted) {
                    targetScale = plain(part.maxPoints());
                } else {
                    targetScale = part != null ? partDefaultTotal(part, activeCells, defaultCellMaxByKey)
                            : defaultUnitTotal(activeCells, defaultCellMaxByKey);
                }
            } else {
                questionCount = unitQuestionCount(activeCells);
                actualTotal = unitTotal(activeCells);
                if (isReview) {
                    targetScale = null;
                } else if (isSpt) {
                    // Lead chốt #2: SPT giữ thang tính từ cấu trúc (7, 8, 3…), không quy về 10.
                    targetScale = defaultUnitTotal(activeCells, defaultCellMaxByKey);
                } else {
                    targetScale = subjectTargetScale(unitId, activeCells, activeByPart, hasOmitted,
                            defaultCellMaxByKey, grouped.size() == 1 ? ctx.examMaxScore() : null);
                }
            }

            boolean scaleMatch;
            if (targetScale == null) {
                scaleMatch = true;
            } else if (actualTotal == null) {
                scaleMatch = false;
            } else {
                scaleMatch = actualTotal.subtract(targetScale).abs().compareTo(SCALE_EPSILON) <= 0;
            }

            boolean hasOverride = activeCells.stream().anyMatch(EvaluatedCell::isOverridden);
            boolean needsReview = activeCells.stream().anyMatch(EvaluatedCell::needsReview);
            int missingCount = (int) activeCells.stream()
                    .filter(c -> c.effectiveRule() == null || !c.effectiveRule().missingValues().isEmpty()).count();

            units.add(new UnitSummary(unitId, unitKind, names.get(unitId), subjectCodes, questionCount, actualTotal,
                    targetScale, scaleMatch, hasOverride, needsReview, missingCount, unitCells));
        }
        return units;
    }

    /**
     * Tính thang điểm cho một đơn vị Môn trên các phần chứa môn đó:
     * <ul>
     *   <li>Phần chỉ gồm duy nhất môn này, hoặc môn này là một nhánh tự chọn trọn phần (vd. BCA Phần 3 mỗi môn 15/15,
     *       HSA/QDA Phần 3 Tiếng Anh 50/50): lấy {@code part.maxPoints} (khi có và không bỏ qua ô).</li>
     *   <li>Phần chia nhiều môn (vd. BCA Phần 2 Toán 35 + Sử 10 + Anh 15, V-ACT Phần 1 Tiếng Việt 300 + Anh 300,
     *       TSA Phần 3 Lí 14 + Hóa 13 + Sinh 13, QDA Phần 3 mỗi môn KH 25/25, HSA Phần 3 mỗi môn KH 17/17):
     *       lấy tổng mặc định của môn từ cấu trúc/mẫu; nếu chưa có thì chia tỷ lệ theo số câu từ {@code part.maxPoints}.</li>
     * </ul>
     */
    private static BigDecimal subjectTargetScale(String subjectCode, List<EvaluatedCell> activeCells,
            Map<String, List<EvaluatedCell>> activeByPart, boolean hasOmitted,
            Map<String, BigDecimal> defaultCellMaxByKey, BigDecimal singleUnitExamMaxScore) {
        if (activeCells.isEmpty()) return null;
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : activeCells) {
            byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
        }
        BigDecimal sum = BigDecimal.ZERO;
        boolean resolved = true;
        for (Map.Entry<String, List<EvaluatedCell>> entry : byPart.entrySet()) {
            String partId = entry.getKey();
            List<EvaluatedCell> subjPartCells = entry.getValue();
            ExamPart part = subjPartCells.getFirst().cell().part();
            List<EvaluatedCell> partActive = activeByPart.getOrDefault(partId, List.of());

            boolean soleSubject = distinctSubjects(partActive).size() <= 1;
            boolean fullBranch = isCompleteSingleSubjectBranch(part, subjectCode, subjPartCells, partActive);

            BigDecimal contrib;
            if ((soleSubject || fullBranch) && part.maxPoints() != null && !hasOmitted) {
                contrib = plain(part.maxPoints());
            } else {
                contrib = defaultUnitTotal(subjPartCells, defaultCellMaxByKey);
                if (contrib == null && part.maxPoints() != null && !hasOmitted) {
                    Integer partReq = part.questionCountRequired() != null
                            ? part.questionCountRequired() : part.questionCount();
                    int subjQ = unitQuestionCount(subjPartCells);
                    if (partReq != null && partReq > 0 && subjQ > 0) {
                        contrib = plain(part.maxPoints().multiply(BigDecimal.valueOf(subjQ))
                                .divide(BigDecimal.valueOf(partReq), 4, RoundingMode.HALF_UP));
                    }
                }
            }
            if (contrib == null) {
                resolved = false;
                break;
            }
            sum = sum.add(contrib);
        }
        if (resolved) return plain(sum);
        if (singleUnitExamMaxScore != null && !hasOmitted) return plain(singleUnitExamMaxScore);
        return defaultUnitTotal(activeCells, defaultCellMaxByKey);
    }

    private static Set<String> distinctSubjects(List<EvaluatedCell> cells) {
        Set<String> set = new LinkedHashSet<>();
        for (EvaluatedCell ec : cells) {
            if (ec.cell().subjectCode() != null && !ec.cell().subjectCode().isBlank()) {
                set.add(ec.cell().subjectCode());
            }
        }
        return set;
    }

    private static boolean isCompleteSingleSubjectBranch(ExamPart part, String subjectCode,
            List<EvaluatedCell> subjPartCells, List<EvaluatedCell> partActive) {
        // Kiểm tra phần có các ô chung của môn khác không.
        boolean otherShared = partActive.stream().anyMatch(ec -> !ec.cell().fromPool() && ec.cell().option() == null
                && !Objects.equals(subjectCode, ec.cell().subjectCode()));
        if (otherShared) return false;

        // 1) Môn là toàn bộ một phương án tự chọn (vd. HSA Phần 3 Tiếng Anh 50 câu).
        boolean allInSameOption = subjPartCells.stream().allMatch(ec -> ec.cell().option() != null)
                && subjPartCells.stream().map(ec -> ScoringPositions.optionKey(ec.cell().option())).distinct().count() == 1;
        if (allInSameOption) {
            ExamPartOption opt = subjPartCells.getFirst().cell().option();
            String optKey = ScoringPositions.optionKey(opt);
            Set<String> subjectsInOpt = new LinkedHashSet<>();
            for (EvaluatedCell ec : partActive) {
                if (ec.cell().option() != null && optKey.equals(ScoringPositions.optionKey(ec.cell().option()))
                        && ec.cell().subjectCode() != null) {
                    subjectsInOpt.add(ec.cell().subjectCode());
                }
            }
            if (subjectsInOpt.size() == 1 && (opt.chooseSubjects() == null || opt.chooseSubjects() <= 1)) {
                return true;
            }
        }

        // 2) Môn nằm trong subjectPool và một mình đã đủ số câu yêu cầu của phần (vd. BCA Phần 3: 15/15, QDA Phần 3 Anh: 50/50).
        boolean allFromPool = subjPartCells.stream().allMatch(ec -> ec.cell().fromPool());
        if (allFromPool) {
            Integer partReq = part.questionCountRequired() != null ? part.questionCountRequired() : part.questionCount();
            int subjQ = unitQuestionCount(subjPartCells);
            if (partReq != null && partReq > 0 && subjQ == partReq) {
                return true;
            }
        }
        return false;
    }

    private record ExamTotals(BigDecimal examTotal, BigDecimal examTargetScale, boolean examComplete) {
    }

    private static ExamTotals computeExamTotals(ExamStructureDocument doc, List<EvaluatedCell> evaluatedCells,
            Context ctx, boolean isReview, boolean isSpt, boolean hscaEnglishSeparate,
            Map<String, BigDecimal> defaultCellMaxByKey) {
        if (hscaEnglishSeparate) {
            return new ExamTotals(null, null, evaluatedCells.stream()
                    .filter(c -> !c.cell().omitted()).allMatch(c -> c.cellMax() != null));
        }
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        if (doc != null) {
            for (ExamPart part : doc.parts()) {
                if (part != null) byPart.put(part.id(), new ArrayList<>());
            }
        }
        for (EvaluatedCell ec : evaluatedCells) {
            byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
        }

        BigDecimal total = BigDecimal.ZERO;
        BigDecimal target = BigDecimal.ZERO;
        boolean complete = true;
        boolean hasAnyTarget = false;
        boolean anyOmitted = evaluatedCells.stream().anyMatch(c -> c.cell().omitted());

        for (Map.Entry<String, List<EvaluatedCell>> entry : byPart.entrySet()) {
            List<EvaluatedCell> partCells = entry.getValue();
            List<EvaluatedCell> active = partCells.stream().filter(c -> !c.cell().omitted()).toList();
            if (active.isEmpty()) continue;
            ExamPart part = active.getFirst().cell().part();
            boolean partHasOmitted = partCells.stream().anyMatch(c -> c.cell().omitted());

            BigDecimal pTotal = partActualTotal(part, active);
            if (pTotal == null) complete = false;
            else total = total.add(pTotal);

            BigDecimal pTarget;
            if (isReview) {
                pTarget = null;
            } else if (isSpt) {
                pTarget = partDefaultTotal(part, active, defaultCellMaxByKey);
            } else if (part.maxPoints() != null && !partHasOmitted) {
                pTarget = plain(part.maxPoints());
            } else {
                pTarget = partDefaultTotal(part, active, defaultCellMaxByKey);
            }
            if (pTarget != null) {
                target = target.add(pTarget);
                hasAnyTarget = true;
            }
        }
        if (!hasAnyTarget && !isReview && ctx.examMaxScore() != null && !anyOmitted) {
            target = plain(ctx.examMaxScore());
            hasAnyTarget = true;
        }
        return new ExamTotals(complete ? plain(total) : null, hasAnyTarget ? plain(target) : null, complete);
    }

    /** Tổng số câu phải làm của một đơn vị môn (phương án tự chọn cùng môn chỉ tính 1 phương án). */
    private static int unitQuestionCount(List<EvaluatedCell> activeCells) {
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : activeCells) {
            byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
        }
        int total = 0;
        for (List<EvaluatedCell> partCells : byPart.values()) {
            int shared = 0;
            Map<String, Integer> byOpt = new LinkedHashMap<>();
            for (EvaluatedCell ec : partCells) {
                if (ec.cell().option() == null) {
                    shared += ec.cell().requiredCount();
                } else {
                    String optId = ScoringPositions.optionKey(ec.cell().option());
                    byOpt.merge(optId, ec.cell().requiredCount(), Integer::sum);
                }
            }
            total += shared;
            if (!byOpt.isEmpty()) {
                total += byOpt.values().stream().mapToInt(Integer::intValue).max().orElse(0);
            }
        }
        return total;
    }

    /** Tổng điểm thực tế của một đơn vị môn (phương án tự chọn cùng môn chỉ tính 1 phương án; null nếu có ô thiếu điểm). */
    private static BigDecimal unitTotal(List<EvaluatedCell> activeCells) {
        if (activeCells.isEmpty()) return BigDecimal.ZERO;
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : activeCells) {
            byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
        }
        BigDecimal total = BigDecimal.ZERO;
        for (List<EvaluatedCell> partCells : byPart.values()) {
            BigDecimal shared = BigDecimal.ZERO;
            Map<String, BigDecimal> byOpt = new LinkedHashMap<>();
            for (EvaluatedCell ec : partCells) {
                if (ec.cellMax() == null) return null;
                if (ec.cell().option() == null) {
                    shared = shared.add(ec.cellMax());
                } else {
                    String optId = ScoringPositions.optionKey(ec.cell().option());
                    byOpt.merge(optId, ec.cellMax(), BigDecimal::add);
                }
            }
            total = total.add(shared);
            if (!byOpt.isEmpty()) {
                BigDecimal maxOpt = byOpt.values().stream().max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
                total = total.add(maxOpt);
            }
        }
        return plain(total);
    }

    private static BigDecimal defaultUnitTotal(List<EvaluatedCell> activeCells, Map<String, BigDecimal> defaults) {
        if (defaults == null || defaults.isEmpty() || activeCells.isEmpty()) return null;
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : activeCells) {
            byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
        }
        BigDecimal total = BigDecimal.ZERO;
        for (List<EvaluatedCell> partCells : byPart.values()) {
            BigDecimal shared = BigDecimal.ZERO;
            Map<String, BigDecimal> byOpt = new LinkedHashMap<>();
            for (EvaluatedCell ec : partCells) {
                BigDecimal defVal = defaults.get(cellUniqueKey(ec.cell()));
                if (defVal == null) return null;
                if (ec.cell().option() == null) {
                    shared = shared.add(defVal);
                } else {
                    String optId = ScoringPositions.optionKey(ec.cell().option());
                    byOpt.merge(optId, defVal, BigDecimal::add);
                }
            }
            total = total.add(shared);
            if (!byOpt.isEmpty()) {
                total = total.add(byOpt.values().stream().max(BigDecimal::compareTo).orElse(BigDecimal.ZERO));
            }
        }
        return plain(total);
    }

    /** Tổng điểm thực tế của một Phần (chỉ cộng 1 nhánh lựa chọn hoặc 1 tổ hợp môn hợp lệ của kho subjectPool). */
    private static BigDecimal partActualTotal(ExamPart part, List<EvaluatedCell> activeCells) {
        return partPoints(part, activeCells, EvaluatedCell::cellMax);
    }

    private static BigDecimal partDefaultTotal(ExamPart part, List<EvaluatedCell> activeCells,
            Map<String, BigDecimal> defaults) {
        if (defaults == null || defaults.isEmpty()) return null;
        return partPoints(part, activeCells, ec -> defaults.get(cellUniqueKey(ec.cell())));
    }

    private static BigDecimal partPoints(ExamPart part, List<EvaluatedCell> activeCells,
            java.util.function.Function<EvaluatedCell, BigDecimal> scoreFn) {
        if (activeCells.isEmpty()) return BigDecimal.ZERO;
        BigDecimal shared = BigDecimal.ZERO;
        int sharedQ = 0;
        List<EvaluatedCell> poolCells = new ArrayList<>();
        Map<String, List<EvaluatedCell>> byOpt = new LinkedHashMap<>();
        Map<String, ExamPartOption> optByKey = new LinkedHashMap<>();

        for (EvaluatedCell ec : activeCells) {
            if (ec.cell().option() != null) {
                String k = ScoringPositions.optionKey(ec.cell().option());
                byOpt.computeIfAbsent(k, ignored -> new ArrayList<>()).add(ec);
                optByKey.putIfAbsent(k, ec.cell().option());
            } else if (ec.cell().fromPool()) {
                poolCells.add(ec);
            } else {
                BigDecimal val = scoreFn.apply(ec);
                if (val == null) return null;
                shared = shared.add(val);
                sharedQ += ec.cell().requiredCount();
            }
        }

        BigDecimal total = shared;

        if (!poolCells.isEmpty()) {
            BigDecimal poolPts = poolBranchPoints(part, poolCells, sharedQ, scoreFn);
            if (poolPts == null) return null;
            total = total.add(poolPts);
        }

        if (!byOpt.isEmpty()) {
            BigDecimal maxOpt = null;
            for (Map.Entry<String, List<EvaluatedCell>> e : byOpt.entrySet()) {
                BigDecimal optPts = optionBranchPoints(optByKey.get(e.getKey()), e.getValue(), scoreFn);
                if (optPts == null) return null;
                if (maxOpt == null || optPts.compareTo(maxOpt) > 0) maxOpt = optPts;
            }
            if (maxOpt != null) total = total.add(maxOpt);
        }

        return plain(total);
    }

    private record SubjectBucket(int questions, BigDecimal points) {
    }

    private static BigDecimal poolBranchPoints(ExamPart part, List<EvaluatedCell> poolCells, int sharedQ,
            java.util.function.Function<EvaluatedCell, BigDecimal> scoreFn) {
        Map<String, Integer> qBySubj = new LinkedHashMap<>();
        Map<String, BigDecimal> pBySubj = new LinkedHashMap<>();
        for (EvaluatedCell ec : poolCells) {
            BigDecimal val = scoreFn.apply(ec);
            if (val == null) return null;
            String key = ec.cell().subjectCode() == null ? ec.cell().cellKey() : ec.cell().subjectCode();
            qBySubj.merge(key, ec.cell().requiredCount(), Integer::sum);
            pBySubj.merge(key, val, BigDecimal::add);
        }
        int sumQ = qBySubj.values().stream().mapToInt(Integer::intValue).sum();
        Integer partReq = part.questionCountRequired() != null ? part.questionCountRequired() : part.questionCount();
        int poolReq = (partReq != null && partReq > sharedQ) ? (partReq - sharedQ) : sumQ;
        if (sumQ <= poolReq) {
            return pBySubj.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        }

        List<SubjectBucket> buckets = new ArrayList<>(qBySubj.size());
        for (String key : qBySubj.keySet()) {
            buckets.add(new SubjectBucket(qBySubj.get(key), pBySubj.get(key)));
        }
        BigDecimal best = maxSubsetPointsForCount(buckets, poolReq);
        if (best != null) return best;
        return buckets.stream().map(SubjectBucket::points).max(BigDecimal::compareTo).orElse(BigDecimal.ZERO);
    }

    private static BigDecimal maxSubsetPointsForCount(List<SubjectBucket> buckets, int targetCount) {
        if (targetCount <= 0) return BigDecimal.ZERO;
        if (buckets.size() > 16) return null;
        int n = buckets.size();
        int[] suffixQ = new int[n + 1];
        for (int i = n - 1; i >= 0; i--) {
            suffixQ[i] = suffixQ[i + 1] + buckets.get(i).questions();
        }
        BigDecimal[] best = { null };
        searchMaxSubsetPoints(0, 0, BigDecimal.ZERO, targetCount, buckets, suffixQ, best);
        return best[0];
    }

    private static void searchMaxSubsetPoints(int idx, int sumQ, BigDecimal sumP, int target,
            List<SubjectBucket> buckets, int[] suffixQ, BigDecimal[] best) {
        if (sumQ == target) {
            if (best[0] == null || sumP.compareTo(best[0]) > 0) best[0] = sumP;
            return;
        }
        if (sumQ > target || idx >= buckets.size() || sumQ + suffixQ[idx] < target) return;
        SubjectBucket b = buckets.get(idx);
        searchMaxSubsetPoints(idx + 1, sumQ + b.questions(), sumP.add(b.points()), target, buckets, suffixQ, best);
        searchMaxSubsetPoints(idx + 1, sumQ, sumP, target, buckets, suffixQ, best);
    }

    private static BigDecimal optionBranchPoints(ExamPartOption opt, List<EvaluatedCell> optCells,
            java.util.function.Function<EvaluatedCell, BigDecimal> scoreFn) {
        Map<String, Integer> qBySubj = new LinkedHashMap<>();
        Map<String, BigDecimal> pBySubj = new LinkedHashMap<>();
        for (EvaluatedCell ec : optCells) {
            BigDecimal val = scoreFn.apply(ec);
            if (val == null) return null;
            String key = ec.cell().subjectCode() == null ? ec.cell().cellKey() : ec.cell().subjectCode();
            qBySubj.merge(key, ec.cell().requiredCount(), Integer::sum);
            pBySubj.merge(key, val, BigDecimal::add);
        }
        if (opt != null && opt.countsByPick() != null && !opt.countsByPick().isEmpty()
                && qBySubj.size() >= opt.countsByPick().size()) {
            List<SubjectBucket> sorted = new ArrayList<>();
            for (String k : qBySubj.keySet()) {
                sorted.add(new SubjectBucket(qBySubj.get(k), pBySubj.get(k)));
            }
            sorted.sort(Comparator.comparing(SubjectBucket::points).reversed());
            ExactFraction sum = ExactFraction.ZERO;
            for (int i = 0; i < opt.countsByPick().size(); i++) {
                int pickQ = opt.countsByPick().get(i);
                SubjectBucket b = sorted.get(i);
                if (pickQ == b.questions() || b.questions() <= 0) {
                    sum = sum.add(ExactFraction.of(b.points()));
                } else {
                    sum = sum.add(ExactFraction.of(b.points(), b.questions()).multiply(pickQ));
                }
            }
            return sum.toDecimal();
        }
        if (opt != null && opt.chooseSubjects() != null && opt.chooseSubjects() > 0
                && qBySubj.size() > opt.chooseSubjects()) {
            return pBySubj.values().stream()
                    .sorted(Comparator.reverseOrder())
                    .limit(opt.chooseSubjects())
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
        }
        return pBySubj.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static int partRequiredQuestionCount(ExamPart part, List<EvaluatedCell> activeCells) {
        int sharedQ = 0;
        List<EvaluatedCell> poolCells = new ArrayList<>();
        Map<String, List<EvaluatedCell>> byOpt = new LinkedHashMap<>();
        Map<String, ExamPartOption> optByKey = new LinkedHashMap<>();
        for (EvaluatedCell ec : activeCells) {
            if (ec.cell().option() != null) {
                String k = ScoringPositions.optionKey(ec.cell().option());
                byOpt.computeIfAbsent(k, ignored -> new ArrayList<>()).add(ec);
                optByKey.putIfAbsent(k, ec.cell().option());
            } else if (ec.cell().fromPool()) {
                poolCells.add(ec);
            } else {
                sharedQ += ec.cell().requiredCount();
            }
        }
        int total = sharedQ;
        if (!poolCells.isEmpty()) {
            Map<String, Integer> qBySubj = new LinkedHashMap<>();
            for (EvaluatedCell ec : poolCells) {
                String key = ec.cell().subjectCode() == null ? ec.cell().cellKey() : ec.cell().subjectCode();
                qBySubj.merge(key, ec.cell().requiredCount(), Integer::sum);
            }
            int sumQ = qBySubj.values().stream().mapToInt(Integer::intValue).sum();
            Integer partReq = part.questionCountRequired() != null ? part.questionCountRequired() : part.questionCount();
            int poolReq = (partReq != null && partReq > sharedQ) ? (partReq - sharedQ) : sumQ;
            if (sumQ <= poolReq) {
                total += sumQ;
            } else {
                List<SubjectBucket> buckets = qBySubj.values().stream()
                        .map(q -> new SubjectBucket(q, BigDecimal.ZERO)).toList();
                total += maxSubsetPointsForCount(buckets, poolReq) != null ? poolReq : sumQ;
            }
        }
        if (!byOpt.isEmpty()) {
            int maxOpt = 0;
            for (Map.Entry<String, List<EvaluatedCell>> e : byOpt.entrySet()) {
                ExamPartOption opt = optByKey.get(e.getKey());
                Map<String, Integer> qBySubj = new LinkedHashMap<>();
                for (EvaluatedCell ec : e.getValue()) {
                    String key = ec.cell().subjectCode() == null ? ec.cell().cellKey() : ec.cell().subjectCode();
                    qBySubj.merge(key, ec.cell().requiredCount(), Integer::sum);
                }
                int optQ;
                if (opt != null && opt.countsByPick() != null && !opt.countsByPick().isEmpty()
                        && qBySubj.size() >= opt.countsByPick().size()) {
                    optQ = opt.countsByPick().stream().mapToInt(Integer::intValue).sum();
                } else if (opt != null && opt.chooseSubjects() != null && opt.chooseSubjects() > 0
                        && qBySubj.size() > opt.chooseSubjects()) {
                    optQ = qBySubj.values().stream().sorted(Comparator.reverseOrder())
                            .limit(opt.chooseSubjects()).mapToInt(Integer::intValue).sum();
                } else {
                    optQ = qBySubj.values().stream().mapToInt(Integer::intValue).sum();
                }
                maxOpt = Math.max(maxOpt, optQ);
            }
            total += maxOpt;
        }
        return total;
    }

    private static boolean checkQuestionCountMatchesStructure(ExamStructureDocument doc, List<EvaluatedCell> cells) {
        if (doc == null) return true;
        Map<String, List<EvaluatedCell>> byPart = new LinkedHashMap<>();
        for (EvaluatedCell ec : cells) {
            if (!ec.cell().omitted()) {
                byPart.computeIfAbsent(ec.cell().partId(), ignored -> new ArrayList<>()).add(ec);
            }
        }
        for (ExamPart part : doc.parts()) {
            if (part == null) continue;
            List<EvaluatedCell> partCells = byPart.getOrDefault(part.id(), List.of());
            if (partCells.isEmpty()) continue;
            Integer expected = part.questionCountRequired() != null ? part.questionCountRequired()
                    : part.questionCount();
            if (expected != null && partRequiredQuestionCount(part, partCells) != expected) {
                return false;
            }
        }
        return true;
    }

    static List<Issue> settingsIssues(ScoringSettings settings) {
        List<Issue> issues = new ArrayList<>();
        if (settings == null) return issues;
        List<ScoringSettings.Band> bands = settings.bands().stream()
                .sorted((a, b) -> compareNullable(a.from(), b.from())).toList();
        for (int i = 0; i < bands.size(); i++) {
            ScoringSettings.Band band = bands.get(i);
            String field = "settings.bands[" + i + "]";
            if (band.from() == null || band.to() == null || band.from().compareTo(band.to()) > 0
                    || band.label() == null || band.label().isBlank()) {
                issues.add(new Issue("SCORING_BAND_INVALID", null, field, true, List.of()));
                continue;
            }
            if (i == 0) continue;
            ScoringSettings.Band previous = bands.get(i - 1);
            if (previous.to() == null) continue;
            if (band.from().compareTo(previous.to()) <= 0) {
                issues.add(new Issue("SCORING_BAND_OVERLAP", null, field, true,
                        List.of(previous.label(), band.label())));
            } else if (band.from().subtract(previous.to()).compareTo(BAND_GAP_STEP) > 0) {
                issues.add(new Issue("SCORING_BAND_GAP", null, field, false,
                        List.of(previous.to().toPlainString(), band.from().toPlainString())));
            }
        }
        return issues;
    }

    private static int compareNullable(BigDecimal a, BigDecimal b) {
        if (Objects.equals(a, b)) return 0;
        if (a == null) return 1;
        if (b == null) return -1;
        return a.compareTo(b);
    }

    public static BigDecimal plain(BigDecimal value) {
        if (value == null) return null;
        if (value.signum() == 0) return BigDecimal.ZERO;
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
