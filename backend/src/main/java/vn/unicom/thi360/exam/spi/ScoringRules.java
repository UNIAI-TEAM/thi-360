package vn.unicom.thi360.exam.spi;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Bộ xử lý điểm thuần dùng chung cho chấm thật (module attempt), xem trước và chấm thử ở bước "Thiết lập điểm"
 * (module exam): cùng một quy tắc và cùng một kết quả trả lời luôn ra cùng điểm (UNI-3061).
 *
 * <p>Đầu vào là {@link Tally} — kết quả đối chiếu đáp án đã đếm sẵn (số ý đúng, đã chọn đúng/sai...). Việc đối
 * chiếu đáp án của câu thuộc người gọi; lớp này chỉ áp quy tắc điểm. Điểm trả về dạng phân số
 * {@code numerator / divisor} để người gọi cộng chính xác trước khi làm tròn một lần ở cấp đã cấu hình.
 */
public final class ScoringRules {

    private ScoringRules() {
    }

    /** Kết quả trả lời của một câu, đếm theo đơn vị chấm. */
    public record Tally(int units, int correctUnits, boolean blank, int correctSelected, int wrongSelected,
            int totalCorrect) {

        /** Câu một đơn vị (một đáp án, trả lời ngắn): đúng hoặc sai hoặc bỏ trống. */
        public static Tally single(boolean blank, boolean correct) {
            return new Tally(1, !blank && correct ? 1 : 0, blank, 0, 0, 0);
        }

        /** Câu nhiều ý (Đúng/Sai, ghép, điền khuyết): {@code correct} trên {@code units} ý. */
        public static Tally units(int units, int correct, boolean blank) {
            return new Tally(units, correct, blank, 0, 0, 0);
        }

        /** Câu nhiều đáp án: số phương án đúng đã chọn, số phương án sai đã chọn, số phương án đúng của câu. */
        public static Tally choices(int correctSelected, int wrongSelected, int totalCorrect) {
            boolean blank = correctSelected == 0 && wrongSelected == 0;
            boolean full = wrongSelected == 0 && totalCorrect > 0 && correctSelected == totalCorrect;
            return new Tally(1, full ? 1 : 0, blank, correctSelected, wrongSelected, totalCorrect);
        }

        boolean allCorrect() {
            return !blank && units > 0 && correctUnits >= units;
        }
    }

    public enum Outcome { CORRECT, PARTIAL, WRONG, BLANK, PENDING_REVIEW }

    /**
     * Điểm một câu theo quy tắc. {@code reason} là mã lý do hiển thị ở chấm thử và chi tiết chấm: {@code CORRECT},
     * {@code WRONG}, {@code BLANK}, {@code UNITS}, {@code LEVEL}, {@code MULTI_FULL}, {@code MULTI_ONE_CORRECT},
     * {@code MULTI_MISSING}, {@code MULTI_MIXED}, {@code MANUAL}, {@code RULE_MISSING}.
     */
    public record Scored(BigDecimal numerator, int divisor, BigDecimal max, Outcome outcome, String reason) {

        public Scored {
            Objects.requireNonNull(numerator, "numerator");
            if (divisor <= 0) throw new IllegalArgumentException("divisor must be positive");
        }

        /** Điểm dạng thập phân, đủ chính xác cho hiển thị chấm thử (tối đa 10 chữ số lẻ, bỏ số 0 thừa). */
        public BigDecimal earned() {
            if (divisor == 1) return plainDecimal(numerator);
            BigDecimal div = BigDecimal.valueOf(divisor);
            BigDecimal value;
            try {
                value = numerator.divide(div);
            } catch (ArithmeticException nonTerminating) {
                value = numerator.divide(div, 10, RoundingMode.HALF_UP);
            }
            return plainDecimal(value);
        }
    }

    private static BigDecimal plainDecimal(BigDecimal value) {
        if (value.signum() == 0) return BigDecimal.ZERO;
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    /**
     * Áp quy tắc cho một câu (hoặc một câu con). Với {@link ScoringMode#QUESTION_POINTS} người gọi phải dùng cách
     * chấm cũ theo điểm của phiên bản câu; hàm này báo {@code RULE_MISSING}.
     */
    public static Scored apply(ScoringRule rule, Tally tally) {
        Objects.requireNonNull(tally, "tally");
        if (rule == null || rule.mode() == null
                || (rule.mode() == ScoringMode.QUESTION_POINTS && rule.points() == null)) {
            return new Scored(BigDecimal.ZERO, 1, null, tally.blank() ? Outcome.BLANK : Outcome.WRONG, "RULE_MISSING");
        }
        if (rule.mode() == ScoringMode.QUESTION_POINTS) {
            // Ước lượng cho chấm thử: điểm dự phòng của nhóm chia đều cho số ý. Chấm thật dùng điểm của phiên bản câu.
            ScoringRule approx = tally.units() > 1 ? ScoringRule.perUnit(rule.points(), null)
                    : ScoringRule.whole(rule.points());
            Scored scored = apply(approx, tally);
            return new Scored(scored.numerator(), scored.divisor(), scored.max(), scored.outcome(), "QUESTION_POINTS");
        }
        BigDecimal max = rule.maxPerQuestion(tally.units());
        if (rule.mode() == ScoringMode.MANUAL) {
            return new Scored(BigDecimal.ZERO, 1, max, tally.blank() ? Outcome.BLANK : Outcome.PENDING_REVIEW,
                    "MANUAL");
        }
        if (tally.blank()) {
            BigDecimal blank = rule.blankPoints() == null ? BigDecimal.ZERO : rule.blankPoints();
            return new Scored(blank, 1, max, Outcome.BLANK, "BLANK");
        }
        return switch (rule.mode()) {
            case WHOLE_ITEM -> whole(rule, tally, max);
            case PER_UNIT -> perUnit(rule, tally, max);
            case COUNT_TABLE -> countTable(rule, tally, max);
            case MULTI_ANSWER -> tally.totalCorrect() > 0 ? multi(rule, tally, max) : whole(rule, tally, max);
            case MANUAL, QUESTION_POINTS -> throw new IllegalStateException("unreachable");
        };
    }

    private static Scored whole(ScoringRule rule, Tally tally, BigDecimal max) {
        if (tally.allCorrect()) {
            return rule.points() == null ? missing(tally, max)
                    : new Scored(rule.points(), 1, max, Outcome.CORRECT, "CORRECT");
        }
        if (rule.wrongPoints() == null) return missing(tally, max);
        return new Scored(rule.wrongPoints(), 1, max, Outcome.WRONG, "WRONG");
    }

    private static Scored perUnit(ScoringRule rule, Tally tally, BigDecimal max) {
        int units = Math.max(1, tally.units());
        int correct = Math.min(tally.correctUnits(), units);
        BigDecimal numerator;
        int divisor;
        if (rule.unitPoints() != null) {
            numerator = rule.unitPoints().multiply(BigDecimal.valueOf(correct));
            divisor = 1;
        } else if (rule.points() != null) {
            numerator = rule.points().multiply(BigDecimal.valueOf(correct));
            divisor = units;
        } else {
            return missing(tally, max);
        }
        return new Scored(numerator, divisor, max, outcome(correct, units, numerator), "UNITS");
    }

    private static Scored countTable(ScoringRule rule, Tally tally, BigDecimal max) {
        List<BigDecimal> levels = rule.levels();
        if (levels == null || levels.isEmpty()) return missing(tally, max);
        int index = Math.min(Math.max(0, tally.correctUnits()), levels.size() - 1);
        BigDecimal value = levels.get(index);
        if (value == null) return missing(tally, max);
        return new Scored(value, 1, max, outcome(tally.correctUnits(), tally.units(), value), "LEVEL");
    }

    private static Scored multi(ScoringRule rule, Tally tally, BigDecimal max) {
        ScoringRule.MultiAnswerLevels levels = rule.multiAnswer();
        if (tally.wrongSelected() > 0) {
            BigDecimal mixed = levels == null ? null : levels.mixed();
            if (mixed == null) return missing(tally, max);
            return new Scored(mixed, 1, max, mixed.signum() > 0 ? Outcome.PARTIAL : Outcome.WRONG, "MULTI_MIXED");
        }
        if (tally.correctSelected() >= tally.totalCorrect()) {
            if (rule.points() == null) return missing(tally, max);
            return new Scored(rule.points(), 1, max, Outcome.CORRECT, "MULTI_FULL");
        }
        BigDecimal value = tally.correctSelected() == 1
                ? (levels == null ? null : levels.oneCorrect())
                : (levels == null ? null : levels.missing());
        if (value == null) return missing(tally, max);
        return new Scored(value, 1, max, value.signum() > 0 ? Outcome.PARTIAL : Outcome.WRONG,
                tally.correctSelected() == 1 ? "MULTI_ONE_CORRECT" : "MULTI_MISSING");
    }

    private static Outcome outcome(int correct, int units, BigDecimal earned) {
        if (correct >= units && units > 0) return Outcome.CORRECT;
        return earned.signum() > 0 ? Outcome.PARTIAL : Outcome.WRONG;
    }

    private static Scored missing(Tally tally, BigDecimal max) {
        return new Scored(BigDecimal.ZERO, 1, max, tally.blank() ? Outcome.BLANK : Outcome.WRONG, "RULE_MISSING");
    }
}
