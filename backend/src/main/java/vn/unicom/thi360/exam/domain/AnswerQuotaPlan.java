package vn.unicom.thi360.exam.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/**
 * Required question counts of an answer-type quota list (plan B1 "Hàm giải"; spec R-3, R-5, D-27). Call it only for a
 * list whose {@link AnswerQuotaRoute} has {@code needsNewResolution}; a list without it keeps the whole-number path of
 * today.
 */
public final class AnswerQuotaPlan {
    public static final String DUPLICATE = "ANSWER_QUOTA_DUPLICATE";
    public static final String PERCENT_TOTAL_INVALID = "PERCENT_TOTAL_INVALID";
    public static final String TOTAL_MISMATCH = "ANSWER_QUOTA_TOTAL_MISMATCH";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private AnswerQuotaPlan() {
    }

    /**
     * Rules in order: two items of one type whose format sets meet (the empty set meets every set) are a duplicate;
     * an exact-only list must add up to 100 % or to {@code count}; a list with "at least" items needs its exact
     * percents within 100 % and its resolved total within {@code count}. A null unit is {@code COUNT}, as the solver
     * reads it. Items come back in list order; they are empty when the list fails before conversion.
     */
    public static Result resolve(List<AnswerQuota> items, MatrixUnit unit, int count) {
        Objects.requireNonNull(items, "items must not be null");
        for (AnswerQuota item : items) {
            Objects.requireNonNull(item, "item must not be null");
            Objects.requireNonNull(item.answerType(), "answerType must not be null");
            Objects.requireNonNull(item.value(), "value must not be null");
        }
        for (int i = 0; i < items.size(); i++) {
            for (int j = i + 1; j < items.size(); j++) {
                if (overlap(items.get(i), items.get(j))) {
                    return new Result(List.of(), new Error(DUPLICATE, null, null));
                }
            }
        }
        boolean percent = unit == MatrixUnit.PERCENT;
        boolean atLeast = items.stream().anyMatch(AnswerQuota::atLeast);
        BigDecimal exactSum = items.stream().filter(item -> !item.atLeast()).map(AnswerQuota::value)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        int[] required;
        if (percent) {
            if (atLeast ? exactSum.compareTo(HUNDRED) > 0 : exactSum.compareTo(HUNDRED) != 0) {
                return new Result(List.of(), new Error(PERCENT_TOTAL_INVALID, 100, exactSum));
            }
            required = atLeast
                    ? Percentages.mixed(items.stream()
                            .map(item -> new Percentages.Share(item.value(), item.atLeast())).toList(), count)
                    : Percentages.apportion(items.stream().map(AnswerQuota::value).toList(), count);
        } else {
            required = items.stream().mapToInt(item -> item.value().intValueExact()).toArray();
            long sum = java.util.Arrays.stream(required).asLongStream().sum();
            if (!atLeast && sum != count) {
                return new Result(List.of(), new Error(TOTAL_MISMATCH, count, BigDecimal.valueOf(sum)));
            }
        }
        List<ResolvedAnswerQuota> resolved = new ArrayList<>(items.size());
        long total = 0;
        for (int i = 0; i < items.size(); i++) {
            AnswerQuota item = items.get(i);
            resolved.add(new ResolvedAnswerQuota(i, key(item.answerType(), item.answerFormats()), item.answerType(),
                    item.answerFormats(), item.operator(), required[i]));
            total += required[i];
        }
        Error error = atLeast && total > count ? new Error(TOTAL_MISMATCH, count, BigDecimal.valueOf(total)) : null;
        return new Result(List.copyOf(resolved), error);
    }

    /**
     * Identity of an item across layers: the type name for an empty format set (today's key), otherwise the type name
     * and the formats sorted by name, e.g. {@code SHORT_ANSWER{DECIMAL,FRACTION,INTEGER}}.
     */
    public static String key(QuestionType answerType, Set<AnswerFormat> formats) {
        if (formats.isEmpty()) {
            return answerType.name();
        }
        return answerType.name() + formats.stream().map(Enum::name).sorted()
                .collect(Collectors.joining(",", "{", "}"));
    }

    /** Same type and meeting format sets; the empty set means every format. */
    public static boolean overlap(AnswerQuota left, AnswerQuota right) {
        if (left.answerType() != right.answerType()) {
            return false;
        }
        return left.answerFormats().isEmpty() || right.answerFormats().isEmpty()
                || left.answerFormats().stream().anyMatch(right.answerFormats()::contains);
    }

    public record Result(List<ResolvedAnswerQuota> items, Error error) {
    }

    public record ResolvedAnswerQuota(int index, String key, QuestionType answerType, Set<AnswerFormat> formats,
            AnswerQuotaOperator operator, int required) {
    }

    /** {@code required} and {@code available} as the check issues carry them: the target and the sum found. */
    public record Error(String code, Integer required, BigDecimal available) {
    }
}
