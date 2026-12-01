package vn.unicom.thi360.exam.application;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaPlan;
import vn.unicom.thi360.exam.domain.AnswerQuotaRoute;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.Percentages;

/**
 * Question counts of a quota list for the preview (plan B5 (i), P8-5): the one conversion {@code ExamPreviewService}
 * and {@code PreviewCompliance} both call. Pure.
 */
final class PercentQuotaCounts {
    private PercentQuotaCounts() {
    }

    /** {@code COUNT} values as declared; {@code PERCENT} values shared out of {@code total}. */
    static List<Integer> counts(List<BigDecimal> values, MatrixUnit unit, int total) {
        if (values.isEmpty()) return List.of();
        if (unit != MatrixUnit.PERCENT) return values.stream().map(BigDecimal::intValueExact).toList();
        int[] counts = Percentages.apportion(values, total);
        List<Integer> result = new ArrayList<>(counts.length);
        for (int count : counts) result.add(count);
        return result;
    }

    /** Required count of every item of an answer-type quota list, in list order, on the route the caller asked for. */
    static List<Integer> answerQuotas(AnswerQuotas quotas, AnswerQuotaRoute route, int total) {
        if (quotas == null || quotas.items().isEmpty()) return List.of();
        if (route.needsNewResolution()) {
            AnswerQuotaPlan.Result resolved = AnswerQuotaPlan.resolve(quotas.items(), quotas.unit(), total);
            if (resolved.items().size() != quotas.items().size()) {
                throw new IllegalArgumentException(resolved.error() == null ? "invalid answer quotas" : resolved.error().code());
            }
            return resolved.items().stream().map(AnswerQuotaPlan.ResolvedAnswerQuota::required).toList();
        }
        return counts(quotas.items().stream().map(AnswerQuota::value).toList(), quotas.unit(), total);
    }
}
