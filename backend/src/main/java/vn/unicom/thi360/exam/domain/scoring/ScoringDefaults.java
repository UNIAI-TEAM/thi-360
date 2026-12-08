package vn.unicom.thi360.exam.domain.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.exam.domain.BlockExpectedScoring;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.spi.ScoringMode;
import vn.unicom.thi360.exam.spi.ScoringRule;
import vn.unicom.thi360.exam.spi.ScoringSettings;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Khởi tạo biểu điểm mặc định (bộ mặc định theo loại đề × dạng câu + chỉ tạo ghi đè cho phần khác mặc định của mẫu)
 * và chuyển đổi dữ liệu cũ sang mô hình UNI-1744 v2.
 */
public final class ScoringDefaults {

    /** Giữ lại cho migration lịch sử {@code V202612071001__ExamScoringBackfill}. */
    public record KindDefaults(String trueFalseMethod, List<BigDecimal> trueFalseTable, String multipleChoiceRule) {
        public KindDefaults {
            trueFalseTable = trueFalseTable == null ? List.of() : List.copyOf(trueFalseTable);
        }

        public static KindDefaults none() {
            return new KindDefaults(null, List.of(), null);
        }

        public static KindDefaults of(com.fasterxml.jackson.databind.JsonNode trueFalse, String multipleChoiceRule) {
            if (trueFalse == null || trueFalse.isNull() || trueFalse.isMissingNode()) {
                return new KindDefaults(null, List.of(), multipleChoiceRule);
            }
            List<BigDecimal> table = new ArrayList<>();
            for (com.fasterxml.jackson.databind.JsonNode value : trueFalse.path("table")) {
                if (value.isNumber()) table.add(value.decimalValue());
            }
            String method = trueFalse.hasNonNull("method") ? trueFalse.get("method").asText() : null;
            return new KindDefaults(method, table, multipleChoiceRule);
        }
    }

    private static final Set<String> PRACTICE_KINDS = Set.of("TSA", "HSCA", "VACT");
    private static final Set<String> SP2E_PRACTICE_TEMPLATES = Set.of("SP2E_ANH_2026", "SP2E_MATH_2026",
            "SP2E_LY_2026", "SP2E_HOA_2026", "SP2E_SINH_2026", "SP2E_SU_2026");
    private static final Set<String> SP2E_UNDEFINED_TEMPLATES = Set.of("SP2E_VAN_2026");

    private ScoringDefaults() {
    }

    /**
     * Tạo biểu điểm cho bài nạp từ mẫu trên nền {@link ScoringCatalog}: mọi phần trùng mặc định của loại đề sẽ kế
     * thừa (không tạo ghi đè); chỉ tạo ghi đè cấp phần khi mẫu có mức điểm riêng (vd. THPTQG Toán Phần III Trả lời
     * ngắn = 0,5 thay vì mặc định 0,25; BCA Tiếng Anh = 0,75; SP2E GDKT&amp;PL Đúng/Sai 0,8).
     */
    public static ExamScoringSheet fromTemplate(ExamScoringSheet.Source source, ExamStructureDocument doc,
            ScoringCatalog catalog) {
        ScoringCatalog effectiveCatalog = catalog == null ? ScoringCatalog.standard() : catalog;
        String kindCode = source == null ? null : source.kindCode();
        String templateCode = source == null ? null : source.templateCode();
        List<ScoringPositions.Position> positions = ScoringPositions.of(doc);
        Map<String, ScoringPositions.Position> posByBlock = new LinkedHashMap<>();
        positions.forEach(p -> posByBlock.put(p.blockId(), p));

        List<ExamScoringSheet.Override> overrides = new ArrayList<>();
        List<ExamScoringSheet.ReviewTrack> tracks = new ArrayList<>();
        Map<String, Boolean> seenOverrideKeys = new LinkedHashMap<>();

        for (ScoringPositions.Cell cell : ScoringPositions.cells(doc)) {
            tracks.add(new ExamScoringSheet.ReviewTrack(cell.partId(), cell.subjectCode(), cell.questionType(),
                    null, cell.fingerprint(), null));
            if (cell.omitted()) continue;

            ScoringCatalog.ResolvedDefault kindDef = effectiveCatalog.resolve(kindCode, cell.questionType());
            // V-ACT IRT: luôn kế thừa quy tắc IRT 300 đ/phần, không tạo ghi đè từ requiredPointsPerQuestion cũ (10 đ).
            if (kindDef != null && kindDef.rule() != null && kindDef.rule().mode() == ScoringMode.IRT) {
                continue;
            }
            // SP2E Toán nhiều đáp án: kế thừa mặc định UNDEFINED của SP2E (người soạn tự nhập),
            // trừ khi khối đã khai rõ expectedScoring.multipleChoiceRule = ALL_OR_NOTHING.
            if ("SP2E".equals(ScoringCatalog.normalizeKind(kindCode))
                    && cell.questionType() == QuestionType.MULTIPLE_CHOICE
                    && cell.blockIds().stream().map(posByBlock::get).filter(Objects::nonNull)
                            .noneMatch(p -> p.block().expectedScoring() != null
                                    && "ALL_OR_NOTHING".equals(p.block().expectedScoring().multipleChoiceRule()))) {
                continue;
            }

            List<ScoringRule> blockRules = new ArrayList<>();
            BigDecimal sumTotal = BigDecimal.ZERO;
            Map<String, Integer> sectionCounts = new LinkedHashMap<>();
            Map<String, ExactFraction> sectionTotals = new LinkedHashMap<>();
            boolean allHavePoints = true;
            boolean anyHasPoints = false;
            for (String blockId : cell.blockIds()) {
                ScoringPositions.Position pos = posByBlock.get(blockId);
                if (pos == null || pos.omitted()) continue;
                QuestionBlock block = pos.block();
                BigDecimal pts = block.requiredPointsPerQuestion();
                if (pts == null || pts.signum() <= 0) {
                    allHavePoints = false;
                    continue;
                }
                anyHasPoints = true;
                ScoringRule derived = deriveBlockRule(cell.questionType(), pts, block.expectedScoring(), kindCode,
                        pos.unitsPerQuestion(), kindDef);
                blockRules.add(derived);
                int count = pos.scoredCount() == null ? 0 : pos.scoredCount();
                if (block.questionType() == QuestionType.QUESTION_SET && block.childAnswerType() == null
                        && !block.childConditions().isEmpty()) {
                    count = cell.requiredCount();
                }
                BigDecimal maxEach = derived.maxPerQuestion(pos.unitsPerQuestion());
                if (maxEach != null) {
                    sumTotal = sumTotal.add(maxEach.multiply(BigDecimal.valueOf(count)));
                    String secKey = poolSectionKey(pos);
                    sectionCounts.merge(secKey, count, Integer::sum);
                    sectionTotals.merge(secKey, ExactFraction.of(maxEach).multiply(count), ExactFraction::add);
                } else {
                    allHavePoints = false;
                }
            }

            if (!anyHasPoints) continue;

            String overrideKey = ExamScoringSheet.Override.keyOf(ExamScoringSheet.OverrideScope.PART,
                    cell.partId(), cell.subjectCode(), cell.questionType());
            if (seenOverrideKeys.containsKey(overrideKey)) continue;

            ScoringRule first = blockRules.getFirst();
            boolean uniform = blockRules.stream().allMatch(r -> rulesEquivalent(r, first));
            ScoringStatus status = statusForTemplate(first, kindCode, templateCode, kindDef);
            String src = templateCode != null ? templateCode : (kindCode != null ? kindCode : "Mẫu đề");

            BigDecimal effectivePartTotal = null;
            if (!uniform && allHavePoints && supportsPartTotal(first.mode())) {
                if (ScoringPositions.isCollapsedPoolCell(cell, posByBlock)) {
                    // Ô kho subjectPool đã thu gọn: tổng mặc định phải tính theo số câu phải làm của một lựa chọn môn
                    // hợp lệ, không cộng dồn tất cả các môn trên kho.
                    effectivePartTotal = uniformPoolSelectionTotal(sectionCounts, sectionTotals, cell.requiredCount());
                } else if (sumTotal.signum() > 0) {
                    effectivePartTotal = sumTotal;
                }
            }

            if (uniform) {
                if (kindDef != null && rulesEquivalent(first, kindDef.rule())
                        && (templateCode == null || !SP2E_UNDEFINED_TEMPLATES.contains(templateCode))) {
                    continue; // Trùng mặc định loại đề → kế thừa.
                }
                String matchedTpl = matchTemplateCode(first, effectiveCatalog);
                seenOverrideKeys.put(overrideKey, Boolean.TRUE);
                overrides.add(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(), cell.questionType(),
                        matchedTpl != null ? null : first, matchedTpl,
                        ExamScoringSheet.InputMode.PER_QUESTION, null, status, src));
            } else if (effectivePartTotal != null && effectivePartTotal.signum() > 0) {
                // Nhiều nhóm cùng phần × dạng câu khác điểm nhau → dùng cách nhập "Tổng điểm phần" để giữ đúng tổng.
                ScoringRule shell = shellForPartTotal(first);
                seenOverrideKeys.put(overrideKey, Boolean.TRUE);
                overrides.add(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(), cell.questionType(),
                        shell, null, ExamScoringSheet.InputMode.PART_TOTAL, effectivePartTotal.stripTrailingZeros(),
                        status, src));
            } else {
                // Không giữ được tổng qua chia đều → giữ quy tắc dòng đầu và đánh dấu "Cần kiểm tra lại".
                seenOverrideKeys.put(overrideKey, Boolean.TRUE);
                overrides.add(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(), cell.questionType(),
                        first, null, ExamScoringSheet.InputMode.PER_QUESTION, null, status, src));
                tracks.set(tracks.size() - 1, new ExamScoringSheet.ReviewTrack(cell.partId(), cell.subjectCode(),
                        cell.questionType(), Boolean.TRUE, cell.fingerprint(), null));
            }
        }
        return new ExamScoringSheet(source, null, overrides, tracks, ScoringSettings.defaults());
    }

    static String poolSectionKey(ScoringPositions.Position pos) {
        if (pos == null) return "";
        String subject = pos.subjectCode() == null ? "" : pos.subjectCode();
        String sectionId = pos.sectionId() == null ? "" : pos.sectionId();
        return subject + "|" + sectionId;
    }

    /**
     * Tính tổng điểm thống nhất cho một lựa chọn môn hợp lệ (tổng số câu bằng {@code targetRequired}) trong ô kho
     * {@code subjectPool} đã thu gọn. Chỉ trả giá trị khi mọi tổ hợp môn khớp {@code targetRequired} đều cho cùng một
     * tổng điểm và mọi môn trong ô đều tham gia ít nhất một tổ hợp hợp lệ.
     */
    private static BigDecimal uniformPoolSelectionTotal(Map<String, Integer> sectionCounts,
            Map<String, ExactFraction> sectionTotals, int targetRequired) {
        if (targetRequired <= 0 || sectionCounts.isEmpty() || sectionCounts.size() > 16) return null;
        List<String> keys = new ArrayList<>(sectionCounts.keySet());
        int n = keys.size();
        int[] counts = new int[n];
        ExactFraction[] totals = new ExactFraction[n];
        for (int i = 0; i < n; i++) {
            String k = keys.get(i);
            counts[i] = sectionCounts.getOrDefault(k, 0);
            totals[i] = sectionTotals.getOrDefault(k, ExactFraction.ZERO);
        }
        int[] suffixCount = new int[n + 1];
        for (int i = n - 1; i >= 0; i--) {
            suffixCount[i] = suffixCount[i + 1] + counts[i];
        }
        boolean[] picked = new boolean[n];
        boolean[] covered = new boolean[n];
        ExactFraction[] unique = new ExactFraction[1];
        boolean[] flags = new boolean[2]; // [0] = foundAny, [1] = conflict
        searchPoolTotals(0, 0, ExactFraction.ZERO, targetRequired, counts, suffixCount, totals, picked, covered,
                unique, flags);
        if (!flags[0] || flags[1] || unique[0] == null) return null;
        for (boolean c : covered) {
            if (!c) return null;
        }
        BigDecimal value = unique[0].toDecimal();
        return value.signum() > 0 ? value : null;
    }

    private static void searchPoolTotals(int idx, int sumCount, ExactFraction sumPoints, int target,
            int[] counts, int[] suffixCount, ExactFraction[] totals, boolean[] picked, boolean[] covered,
            ExactFraction[] unique, boolean[] flags) {
        if (flags[1]) return;
        if (sumCount == target) {
            flags[0] = true;
            if (unique[0] == null) {
                unique[0] = sumPoints;
            } else if (!unique[0].equals(sumPoints)) {
                flags[1] = true;
                return;
            }
            for (int i = 0; i < idx; i++) {
                if (picked[i]) covered[i] = true;
            }
            return;
        }
        if (sumCount > target || idx >= counts.length || sumCount + suffixCount[idx] < target) return;
        picked[idx] = true;
        searchPoolTotals(idx + 1, sumCount + counts[idx], sumPoints.add(totals[idx]), target,
                counts, suffixCount, totals, picked, covered, unique, flags);
        picked[idx] = false;
        searchPoolTotals(idx + 1, sumCount, sumPoints, target,
                counts, suffixCount, totals, picked, covered, unique, flags);
    }

    /** Giữ chữ ký cũ cho {@code V202612071001__ExamScoringBackfill} và kiểm thử chuyển đổi. */
    public static ExamScoringSheet fromTemplate(ExamScoringSheet.Source source, ExamStructureDocument doc,
            KindDefaults ignored) {
        return fromTemplate(source, doc, ScoringCatalog.standard());
    }

    /** Giữ chữ ký cũ cho {@code V202612071001__ExamScoringBackfill}. */
    public static ExamScoringSheet migratedDraft(ExamScoringSheet.Source source, ExamStructureDocument doc,
            KindDefaults ignored) {
        return fromTemplate(source, doc, ScoringCatalog.standard());
    }

    /**
     * Phiên bản đã công bố trước UNI-3061: giữ cách chấm theo điểm phiên bản câu ({@link ScoringMode#QUESTION_POINTS})
     * ở mức phần × dạng câu để đề cũ cho cùng điểm với cùng bộ đáp án.
     */
    public static ExamScoringSheet migratedVersion(ExamScoringSheet.Source source, ExamStructureDocument doc) {
        List<ScoringPositions.Position> positions = ScoringPositions.of(doc);
        Map<String, ScoringPositions.Position> posByBlock = new LinkedHashMap<>();
        positions.forEach(p -> posByBlock.put(p.blockId(), p));
        List<ExamScoringSheet.Override> overrides = new ArrayList<>();
        List<ExamScoringSheet.ReviewTrack> tracks = new ArrayList<>();
        Map<String, Boolean> seen = new LinkedHashMap<>();
        for (ScoringPositions.Cell cell : ScoringPositions.cells(doc)) {
            tracks.add(new ExamScoringSheet.ReviewTrack(cell.partId(), cell.subjectCode(), cell.questionType(),
                    null, cell.fingerprint(), null));
            BigDecimal pts = null;
            for (String blockId : cell.blockIds()) {
                ScoringPositions.Position pos = posByBlock.get(blockId);
                if (pos != null && pos.block().requiredPointsPerQuestion() != null) {
                    pts = pos.block().requiredPointsPerQuestion();
                    break;
                }
            }
            String key = ExamScoringSheet.Override.keyOf(ExamScoringSheet.OverrideScope.PART,
                    cell.partId(), cell.subjectCode(), cell.questionType());
            if (!seen.containsKey(key)) {
                seen.put(key, Boolean.TRUE);
                overrides.add(new ExamScoringSheet.Override(
                        ExamScoringSheet.OverrideScope.PART, cell.partId(), cell.subjectCode(), cell.questionType(),
                        ScoringRule.questionPoints(pts), null, ExamScoringSheet.InputMode.PER_QUESTION, null,
                        pts == null ? ScoringStatus.CONVENTION : ScoringStatus.OFFICIAL, "Chuyển đổi phiên bản cũ"));
            }
        }
        return new ExamScoringSheet(source, null, overrides, tracks, ScoringSettings.defaults());
    }

    static ScoringRule deriveBlockRule(QuestionType type, BigDecimal points, BlockExpectedScoring expected,
            String kindCode, Integer units, ScoringCatalog.ResolvedDefault kindDef) {
        if (type == QuestionType.ESSAY) return ScoringRule.manual(points);
        String kind = ScoringCatalog.normalizeKind(kindCode);
        if ("TSA".equals(kind)) {
            if (type == QuestionType.TRUE_FALSE || type == QuestionType.MATCHING
                    || type == QuestionType.CLOZE || type == QuestionType.MULTIPLE_CHOICE) {
                return ScoringRule.allOrNothing(points);
            }
            return ScoringRule.fixed(points);
        }
        return switch (type) {
            case SINGLE_CHOICE, SHORT_ANSWER, QUESTION_SET -> ScoringRule.fixed(points);
            case MULTIPLE_CHOICE -> {
                if ("HSCA".equals(kind)) yield ScoringRule.hscaMultiAnswer(points);
                yield ScoringRule.allOrNothing(points);
            }
            case TRUE_FALSE -> deriveTrueFalse(points, expected, units, kindDef);
            case MATCHING -> {
                if (units != null && units > 0) {
                    BigDecimal perUnit = points.divide(BigDecimal.valueOf(units), 6, RoundingMode.HALF_UP)
                            .stripTrailingZeros();
                    yield ScoringRule.perUnit(null, perUnit);
                }
                yield ScoringRule.perUnit(points, null);
            }
            case CLOZE -> ScoringRule.perUnit(null, points);
            case ESSAY -> ScoringRule.manual(points);
        };
    }

    private static ScoringRule deriveTrueFalse(BigDecimal points, BlockExpectedScoring expected, Integer units,
            ScoringCatalog.ResolvedDefault kindDef) {
        if (expected != null && ("COUNT_TABLE".equals(expected.trueFalseMethod())
                || (expected.trueFalseTable() != null && !expected.trueFalseTable().isEmpty()))) {
            List<BigDecimal> table = expected.trueFalseTable();
            if (table != null && !table.isEmpty()) {
                BigDecimal last = table.getLast();
                List<BigDecimal> levels = new ArrayList<>();
                levels.add(BigDecimal.ZERO);
                for (BigDecimal v : table) {
                    levels.add(last == null || last.signum() == 0 ? v
                            : v.multiply(points).divide(last, 6, RoundingMode.HALF_UP).stripTrailingZeros());
                }
                return ScoringRule.countTable(levels);
            }
        }
        if (kindDef != null && kindDef.rule() != null && kindDef.rule().mode() == ScoringMode.COUNT_TABLE
                && kindDef.rule().levels() != null && !kindDef.rule().levels().isEmpty()) {
            BigDecimal defMax = kindDef.rule().maxPerQuestion(units);
            if (defMax != null && points.compareTo(defMax) == 0) {
                return kindDef.rule();
            }
        }
        if (units != null && units > 0) {
            BigDecimal perUnit = points.divide(BigDecimal.valueOf(units), 6, RoundingMode.HALF_UP).stripTrailingZeros();
            return ScoringRule.perUnit(null, perUnit);
        }
        return ScoringRule.perUnit(points, null);
    }

    private static ScoringStatus statusForTemplate(ScoringRule rule, String kindCode, String templateCode,
            ScoringCatalog.ResolvedDefault kindDef) {
        if (rule == null || !rule.missingValues().isEmpty()) return ScoringStatus.UNDEFINED;
        if (templateCode != null && SP2E_UNDEFINED_TEMPLATES.contains(templateCode)) return ScoringStatus.UNDEFINED;
        if (kindDef != null && kindDef.status() != null) return kindDef.status();
        if (kindCode != null && PRACTICE_KINDS.contains(ScoringCatalog.normalizeKind(kindCode))) {
            return ScoringStatus.CONVENTION;
        }
        if (templateCode != null && SP2E_PRACTICE_TEMPLATES.contains(templateCode)) {
            return ScoringStatus.CONVENTION;
        }
        return ScoringStatus.OFFICIAL;
    }

    private static String matchTemplateCode(ScoringRule rule, ScoringCatalog catalog) {
        if (rule == null || catalog == null) return null;
        for (ScoringCatalog.TemplateEntry tpl : catalog.allTemplates()) {
            if (rulesEquivalent(rule, tpl.rule())) return tpl.code();
        }
        return null;
    }

    public static boolean supportsPartTotal(ScoringMode mode) {
        return mode == ScoringMode.FIXED_POINTS || mode == ScoringMode.ALL_OR_NOTHING
                || mode == ScoringMode.MULTI_ANSWER || mode == ScoringMode.MANUAL || mode == ScoringMode.PER_UNIT;
    }

    public static ScoringRule shellForPartTotal(ScoringRule rule) {
        return new ScoringRule(rule.mode(), null, rule.mode() == ScoringMode.PER_UNIT ? null : rule.unitPoints(),
                rule.levels(), rule.multiAnswer(), rule.partMaxPoints(), rule.wrongPoints(), rule.blankPoints());
    }

    /** So sánh hai quy tắc theo giá trị số (1 == 1.0 == 1.00). */
    public static boolean rulesEquivalent(ScoringRule a, ScoringRule b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        if (a.mode() != b.mode()) return false;
        if (!decEq(a.points(), b.points())) return false;
        if (!decEq(a.unitPoints(), b.unitPoints())) return false;
        if (!decEq(a.partMaxPoints(), b.partMaxPoints())) return false;
        if (!decEq(a.wrongPoints(), b.wrongPoints())) return false;
        if (!decEq(a.blankPoints(), b.blankPoints())) return false;
        if (!decEq(a.splitTotal(), b.splitTotal())) return false;
        if (!Objects.equals(a.splitCount(), b.splitCount())) return false;
        if (!listDecEq(a.levels(), b.levels())) return false;
        return multiEq(a.multiAnswer(), b.multiAnswer());
    }

    private static boolean decEq(BigDecimal a, BigDecimal b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        return a.compareTo(b) == 0;
    }

    private static boolean listDecEq(List<BigDecimal> a, List<BigDecimal> b) {
        if (a == null && b == null) return true;
        if (a == null || b == null || a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!decEq(a.get(i), b.get(i))) return false;
        }
        return true;
    }

    private static boolean multiEq(ScoringRule.MultiAnswerConfig a, ScoringRule.MultiAnswerConfig b) {
        if (a == null && b == null) return true;
        if (a == null || b == null) return false;
        if (a.wrongPolicy() != b.wrongPolicy()) return false;
        if (!decEq(a.wrongPenalty(), b.wrongPenalty())) return false;
        if (a.isNonNegative() != b.isNonNegative()) return false;
        Map<Integer, List<BigDecimal>> ta = a.tables();
        Map<Integer, List<BigDecimal>> tb = b.tables();
        if (ta == null && tb == null) return true;
        if (ta == null || tb == null || !Objects.equals(ta.keySet(), tb.keySet())) return false;
        for (Integer k : ta.keySet()) {
            if (!listDecEq(ta.get(k), tb.get(k))) return false;
        }
        return true;
    }
}
