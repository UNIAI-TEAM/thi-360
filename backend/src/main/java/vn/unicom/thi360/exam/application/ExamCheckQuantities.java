package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.List;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.Percentages;

/** Exact and one-decimal-percent quota conversion for the selected subject count. */
final class ExamCheckQuantities {
    private ExamCheckQuantities() { }

    static int[] resolve(List<BigDecimal> values, MatrixUnit unit, int total) {
        if (total < 0 || unit == null) return null;
        int[] rows = rows(values, unit, total);
        if (rows == null) return null;
        if (unit == MatrixUnit.COUNT && java.util.Arrays.stream(rows).asLongStream().sum() != total) return null;
        return rows;
    }

    /**
     * Per-row question counts derived from a quota list: COUNT values as declared integers, PERCENT values through
     * {@link Percentages#apportion}. A null unit means COUNT, as {@code SolverInputBuilder} reads it. Null when a value
     * is missing or negative, a COUNT value is fractional, a PERCENT value has more than one decimal, or a PERCENT list
     * does not add up to 100.
     */
    static int[] rows(List<BigDecimal> values, MatrixUnit unit, int total) {
        if (total < 0) return null;
        if (unit == MatrixUnit.PERCENT) {
            BigDecimal sum = BigDecimal.ZERO;
            for (BigDecimal value : values) {
                if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 1) return null;
                sum = sum.add(value);
            }
            if (sum.compareTo(BigDecimal.valueOf(100)) != 0) return null;
            return Percentages.apportion(values, total);
        }
        int[] result = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            BigDecimal value = values.get(i);
            if (value == null) return null;
            try {
                result[i] = value.intValueExact();
            } catch (ArithmeticException ex) {
                return null;
            }
            if (result[i] < 0) return null;
        }
        return result;
    }

    /** Resolves an answer-type quota list only when {@code route.needsNewResolution()} is set. */
    static AnswerQuotaPlan.Result resolveAnswerQuotas(AnswerQuotas quotas, AnswerQuotaRoute route, int total) {
        if (quotas == null || total < 0 || route == null || !route.needsNewResolution()) {
            return null;
        }
        for (AnswerQuota item : quotas.items()) {
            if (item == null || item.answerType() == null || item.value() == null || item.value().signum() < 0) {
                return null;
            }
            if (quotas.unit() == MatrixUnit.PERCENT) {
                if (item.value().stripTrailingZeros().scale() > 1) return null;
            } else {
                try {
                    item.value().intValueExact();
                } catch (ArithmeticException ex) {
                    return null;
                }
            }
        }
        return AnswerQuotaPlan.resolve(quotas.items(), quotas.unit(), total);
    }

    /** Required counts of an answer-type quota list along {@code route}; legacy lists never invoke {@link AnswerQuotaPlan}. */
    static int[] answerQuotas(AnswerQuotas quotas, AnswerQuotaRoute route, int total) {
        if (quotas == null || total < 0) return null;
        if (route != null && route.needsNewResolution()) {
            AnswerQuotaPlan.Result resolved = resolveAnswerQuotas(quotas, route, total);
            if (resolved == null || resolved.error() != null) return null;
            return resolved.items().stream().mapToInt(AnswerQuotaPlan.ResolvedAnswerQuota::required).toArray();
        }
        return resolve(quotas.items().stream().map(AnswerQuota::value).toList(), quotas.unit(), total);
    }
}
