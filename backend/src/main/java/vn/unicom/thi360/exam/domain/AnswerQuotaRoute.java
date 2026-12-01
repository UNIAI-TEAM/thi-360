package vn.unicom.thi360.exam.domain;

/**
 * Route of an answer-type quota list (plan B1 "Bảng chọn đường"); every layer asks this, none infers the route from
 * the data. {@code hasTerms}: the list has an {@code AT_LEAST} item or a non-empty format set, so matching goes by
 * type and format set. {@code needsNewResolution}: required counts come from {@link AnswerQuotaPlan#resolve} instead of
 * the whole-number conversion of today, which is the case for {@code hasTerms} and for a {@code PERCENT} list of a
 * kind with structure rules that holds a fractional value.
 */
public record AnswerQuotaRoute(boolean hasTerms, boolean needsNewResolution) {
    private static final AnswerQuotaRoute LEGACY = new AnswerQuotaRoute(false, false);

    public static AnswerQuotaRoute of(AnswerQuotas answerQuotas, ExamKindStructureRules rules) {
        if (answerQuotas == null) {
            return LEGACY;
        }
        boolean hasTerms = false;
        boolean fractional = false;
        for (AnswerQuota item : answerQuotas.items()) {
            if (item == null) continue;
            hasTerms |= item.atLeast() || !item.answerFormats().isEmpty();
            fractional |= item.value() != null && item.value().stripTrailingZeros().scale() > 0;
        }
        boolean decimalPercent = rules != null && answerQuotas.unit() == MatrixUnit.PERCENT && fractional;
        return hasTerms || decimalPercent ? new AnswerQuotaRoute(hasTerms, true) : LEGACY;
    }
}
