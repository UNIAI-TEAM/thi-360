package vn.unicom.thi360.exam.spi;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Một quy tắc chấm của biểu điểm bài thi (UNI-1744 v2).
 *
 * @param mode          phương thức chấm
 * @param points        điểm tối đa mỗi câu (FIXED_POINTS, ALL_OR_NOTHING, MULTI_ANSWER, MANUAL, QUESTION_POINTS; PER_UNIT khi chia đều)
 * @param unitPoints    điểm mỗi ý hoặc cặp (PER_UNIT); có giá trị thì thắng {@code points}
 * @param levels        bảng bậc thang theo số ý đúng (COUNT_TABLE), phần tử {@code k} là điểm khi đúng {@code k} ý
 * @param multiAnswer   cấu hình chấm nhiều đáp án đúng (MULTI_ANSWER)
 * @param wrongPoints   điểm khi sai (FIXED_POINTS, ALL_OR_NOTHING); mặc định 0, số âm là trừ điểm
 * @param blankPoints   điểm khi bỏ trống; mặc định 0
 * @param children      quy tắc hiệu lực theo từng dạng câu con (dùng khi đóng băng bản chụp cho câu chùm nhiều dạng)
 * @param splitTotal    tổng điểm gốc khi ô nhập theo {@code PART_TOTAL} chia không hết (để chấm và kiểm tổng chính xác)
 * @param splitCount    số câu chia đều của {@code splitTotal}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonDeserialize(using = ScoringRuleDeserializer.class)
public record ScoringRule(
        ScoringMode mode,
        BigDecimal points,
        BigDecimal unitPoints,
        List<BigDecimal> levels,
        MultiAnswerConfig multiAnswer,
        BigDecimal wrongPoints,
        BigDecimal blankPoints,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<QuestionType, ScoringRule> children,
        @Schema(hidden = true) BigDecimal splitTotal,
        @Schema(hidden = true) Integer splitCount) {

    public ScoringRule {
        levels = levels == null ? null : Collections.unmodifiableList(new ArrayList<>(levels));
        children = children == null || children.isEmpty() ? null : Collections.unmodifiableMap(new EnumMap<>(children));
    }

    public ScoringRule(ScoringMode mode, BigDecimal points, BigDecimal unitPoints, List<BigDecimal> levels,
            MultiAnswerConfig multiAnswer, BigDecimal wrongPoints, BigDecimal blankPoints,
            Map<QuestionType, ScoringRule> children) {
        this(mode, points, unitPoints, levels, multiAnswer, wrongPoints, blankPoints, children,
                null, null);
    }

    public ScoringRule(ScoringMode mode, BigDecimal points, BigDecimal unitPoints, List<BigDecimal> levels,
            MultiAnswerConfig multiAnswer, BigDecimal wrongPoints, BigDecimal blankPoints) {
        this(mode, points, unitPoints, levels, multiAnswer, wrongPoints, blankPoints, null, null, null);
    }

    /** Có tỷ số chia tổng phần chính xác ({@code splitTotal / splitCount}) cho ô {@code PART_TOTAL} chia không hết. */
    @JsonIgnore
    public boolean hasExactSplit() {
        return splitTotal != null && splitCount != null && splitCount > 0;
    }

    /** Cách xử lý khi thí sinh chọn đáp án sai (hoặc chọn thừa) trong câu nhiều đáp án đúng. */
    @Schema(name = "ScoringWrongSelectionPolicy")
    public enum WrongSelectionPolicy {
        /** Không ảnh hưởng: điểm vẫn tính theo số đáp án đúng chọn được. */
        IGNORE,
        /** Trừ điểm theo mỗi đáp án sai (mức trừ {@code wrongPenalty}). */
        DEDUCT_PER_WRONG,
        /** Mất điểm cả câu: chọn bất kỳ đáp án sai nào thì câu được 0 điểm. */
        ZERO_QUESTION
    }

    /**
     * Cấu hình chấm câu nhiều đáp án đúng (UNI-1744 v2 mục 3).
     *
     * @param tables       bảng điểm theo số đáp án đúng của câu (khóa 2, 3, 4); danh sách có độ dài bằng khóa,
     *                     phần tử {@code k-1} là điểm khi chọn đúng {@code k} đáp án
     * @param wrongPolicy  cách xử lý khi chọn sai (hoặc chọn thừa)
     * @param wrongPenalty mức trừ điểm cho mỗi đáp án sai (dương, dùng khi {@code wrongPolicy == DEDUCT_PER_WRONG})
     * @param nonNegative  điểm câu không âm, mặc định bật ({@code true})
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    @Schema(name = "ScoringMultiAnswerConfig")
    public record MultiAnswerConfig(
            Map<Integer, List<BigDecimal>> tables,
            WrongSelectionPolicy wrongPolicy,
            BigDecimal wrongPenalty,
            Boolean nonNegative) {

        public MultiAnswerConfig {
            if (tables != null) {
                Map<Integer, List<BigDecimal>> copy = new TreeMap<>();
                for (Map.Entry<Integer, List<BigDecimal>> entry : tables.entrySet()) {
                    if (entry.getKey() != null) {
                        copy.put(entry.getKey(), entry.getValue() == null ? null
                                : Collections.unmodifiableList(new ArrayList<>(entry.getValue())));
                    }
                }
                tables = Collections.unmodifiableMap(copy);
            }
        }

        public boolean isNonNegative() {
            return !Boolean.FALSE.equals(nonNegative);
        }

        /** Sinh bảng điểm chia đều theo tỷ lệ: điểm tối đa × k ÷ N cho N = 2, 3, 4. */
        public static Map<Integer, List<BigDecimal>> proportionalTables(BigDecimal maxPoints) {
            Map<Integer, List<BigDecimal>> out = new LinkedHashMap<>();
            if (maxPoints == null) return out;
            for (int n : List.of(2, 3, 4)) {
                List<BigDecimal> row = new ArrayList<>(n);
                for (int k = 1; k <= n; k++) {
                    if (k == n) {
                        row.add(maxPoints.stripTrailingZeros());
                    } else {
                        row.add(maxPoints.multiply(BigDecimal.valueOf(k))
                                .divide(BigDecimal.valueOf(n), 4, RoundingMode.HALF_UP)
                                .stripTrailingZeros());
                    }
                }
                out.put(n, List.copyOf(row));
            }
            return out;
        }
    }

    /** Quy tắc chấm một câu con dạng {@code type} của câu chùm: quy tắc riêng của dạng đó, không có thì quy tắc này. */
    public ScoringRule forChild(QuestionType type) {
        ScoringRule own = children == null || type == null ? null : children.get(type);
        return own != null ? own : this;
    }

    /** Cùng quy tắc, với quy tắc riêng theo dạng câu con (khi đóng băng bản chụp). */
    public ScoringRule withChildren(Map<QuestionType, ScoringRule> newChildren) {
        return new ScoringRule(mode, points, unitPoints, levels, multiAnswer, wrongPoints, blankPoints,
                newChildren, splitTotal, splitCount);
    }

    public static ScoringRule fixed(BigDecimal points) {
        return new ScoringRule(ScoringMode.FIXED_POINTS, points, null, null, null, BigDecimal.ZERO,
                BigDecimal.ZERO);
    }

    public static ScoringRule allOrNothing(BigDecimal points) {
        return new ScoringRule(ScoringMode.ALL_OR_NOTHING, points, null, null, null, BigDecimal.ZERO,
                BigDecimal.ZERO);
    }

    public static ScoringRule perUnit(BigDecimal points, BigDecimal unitPoints) {
        return new ScoringRule(ScoringMode.PER_UNIT, points, unitPoints, null, null, null, BigDecimal.ZERO);
    }

    public static ScoringRule countTable(List<BigDecimal> levels) {
        return new ScoringRule(ScoringMode.COUNT_TABLE, null, null, levels, null, null, BigDecimal.ZERO);
    }

    public static ScoringRule multiAnswer(BigDecimal points, MultiAnswerConfig config) {
        return new ScoringRule(ScoringMode.MULTI_ANSWER, points, null, null, config, null, BigDecimal.ZERO);
    }

    /** Quy tắc nhiều đáp án H-SCA (BA chốt 08/12): chọn đúng 1 = nửa điểm, các mức giữa = 0, đủ = tối đa, chọn sai = 0. */
    public static ScoringRule hscaMultiAnswer(BigDecimal points) {
        BigDecimal half = points.divide(BigDecimal.valueOf(2), 6, RoundingMode.HALF_UP).stripTrailingZeros();
        BigDecimal full = points.stripTrailingZeros();
        Map<Integer, List<BigDecimal>> tables = new LinkedHashMap<>();
        tables.put(2, List.of(half, full));
        tables.put(3, List.of(half, BigDecimal.ZERO, full));
        tables.put(4, List.of(half, BigDecimal.ZERO, BigDecimal.ZERO, full));
        return multiAnswer(full, new MultiAnswerConfig(tables, WrongSelectionPolicy.ZERO_QUESTION, null, Boolean.TRUE));
    }

    public static ScoringRule manual(BigDecimal points) {
        return new ScoringRule(ScoringMode.MANUAL, points, null, null, null, null, null);
    }

    /** Điểm theo phiên bản câu được giao; {@code fallback} là điểm mỗi câu khi phiên bản câu không mang điểm. */
    public static ScoringRule questionPoints(BigDecimal fallback) {
        return new ScoringRule(ScoringMode.QUESTION_POINTS, fallback, null, null, null, null, null);
    }

    /**
     * Điểm tối đa của một câu theo quy tắc. {@code units} là số ý/vị trí của câu (null khi chưa biết); trả
     * {@code null} khi chưa tính được (thiếu giá trị hoặc thiếu số ý).
     */
    public BigDecimal maxPerQuestion(Integer units) {
        if (mode == null) return null;
        return switch (mode) {
            case FIXED_POINTS, ALL_OR_NOTHING, MANUAL, QUESTION_POINTS -> points;
            case MULTI_ANSWER -> points != null ? points : maxMultiAnswer(multiAnswer);
            case PER_UNIT -> unitPoints != null
                    ? (units == null ? null : unitPoints.multiply(BigDecimal.valueOf(units)))
                    : points;
            case COUNT_TABLE -> levels == null || levels.isEmpty() ? null : max(levels);
        };
    }

    /**
     * Các giá trị còn thiếu để quy tắc chấm được: danh sách mã trường, rỗng khi đủ.
     */
    @JsonIgnore
    public List<String> missingValues() {
        List<String> missing = new ArrayList<>();
        if (mode == null) {
            missing.add("mode");
            return missing;
        }
        switch (mode) {
            case FIXED_POINTS, ALL_OR_NOTHING -> {
                if (points == null) missing.add("points");
                if (wrongPoints == null) missing.add("wrongPoints");
                if (blankPoints == null) missing.add("blankPoints");
            }
            case PER_UNIT -> {
                if (points == null && unitPoints == null) missing.add("unitPoints");
            }
            case COUNT_TABLE -> {
                if (levels == null || levels.isEmpty() || levels.contains(null)) missing.add("levels");
            }
            case MULTI_ANSWER -> {
                if (points == null) missing.add("points");
                if (multiAnswer == null || multiAnswer.tables() == null || multiAnswer.tables().isEmpty()) {
                    missing.add("multiAnswer.tables");
                } else {
                    boolean badTable = false;
                    for (Map.Entry<Integer, List<BigDecimal>> entry : multiAnswer.tables().entrySet()) {
                        Integer n = entry.getKey();
                        List<BigDecimal> row = entry.getValue();
                        if (n == null || n < 2 || row == null || row.size() != n || row.contains(null)) {
                            badTable = true;
                            break;
                        }
                    }
                    if (badTable) missing.add("multiAnswer.tables");
                }
                if (multiAnswer == null || multiAnswer.wrongPolicy() == null) {
                    missing.add("multiAnswer.wrongPolicy");
                } else if (multiAnswer.wrongPolicy() == WrongSelectionPolicy.DEDUCT_PER_WRONG
                        && multiAnswer.wrongPenalty() == null) {
                    missing.add("multiAnswer.wrongPenalty");
                }
            }
            case MANUAL -> {
                if (points == null) missing.add("points");
            }
            case QUESTION_POINTS -> {
                // Điểm lấy theo phiên bản câu.
            }
        }
        if (children != null) {
            children.forEach((type, child) -> child.missingValues()
                    .forEach(field -> missing.add("children." + type.name() + "." + field)));
        }
        return missing;
    }

    private static BigDecimal max(List<BigDecimal> values) {
        BigDecimal best = null;
        for (BigDecimal value : values) {
            if (value != null && (best == null || value.compareTo(best) > 0)) best = value;
        }
        return best;
    }

    private static BigDecimal maxMultiAnswer(MultiAnswerConfig config) {
        if (config == null || config.tables() == null) return null;
        BigDecimal best = null;
        for (List<BigDecimal> row : config.tables().values()) {
            if (row == null) continue;
            BigDecimal rowMax = max(row);
            if (rowMax != null && (best == null || rowMax.compareTo(best) > 0)) best = rowMax;
        }
        return best;
    }
}
