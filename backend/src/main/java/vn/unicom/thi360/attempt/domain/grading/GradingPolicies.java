package vn.unicom.thi360.attempt.domain.grading;

import java.util.Locale;

/**
 * Resolves the {@link GradingPolicy} for an exam kind code (BS §17.5).
 *
 * <p>{@code HSCA} uses {@link GradingPolicy#halfCredit()}, {@code TSA} uses
 * {@link GradingPolicy#wholeItem()}; all other exam kinds retain the standard BE §8 proportional
 * partial rule.
 */
public final class GradingPolicies {

    private static final String HSCA_KIND = "HSCA";
    private static final String TSA_KIND = "TSA";

    private GradingPolicies() {}

    public static GradingPolicy forKind(String examKindCode) {
        String kind = examKindCode == null ? "" : examKindCode.trim().toUpperCase(Locale.ROOT);
        return switch (kind) {
            case HSCA_KIND -> GradingPolicy.halfCredit();
            case TSA_KIND -> GradingPolicy.wholeItem();
            default -> GradingPolicy.standard();
        };
    }
}
