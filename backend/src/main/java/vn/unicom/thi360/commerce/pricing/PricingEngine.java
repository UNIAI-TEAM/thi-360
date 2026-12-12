package vn.unicom.thi360.commerce.pricing;

import java.math.BigInteger;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;

/**
 * Pure, stateless single-unit auto-promotion and discount math helpers shared with {@code CartPricingEngine},
 * {@link RealPriceCalculator}, and cap-warning calculations.
 */
public final class PricingEngine {

    private static final BigInteger HUNDRED = BigInteger.valueOf(100L);

    private PricingEngine() {
    }

    public record AutoCandidate(
            UUID id,
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Instant endsAt
    ) {
    }

    public record VoucherCandidate(
            UUID id,
            String code,
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            boolean combinable
    ) {
    }

    public record AutoEvaluation(
            AutoCandidate candidate,
            long promoPrice,
            long effectiveDiscount,
            boolean floored
    ) {
    }

    /** Computes raw discount floored to integer VND (TM E7), capped at {@code maxDiscountVnd} and {@code basePrice}. */
    public static long computeRawDiscount(long basePrice, DiscountType type, long value, Long maxDiscountVnd) {
        if (basePrice <= 0 || value <= 0 || type == null) {
            return 0L;
        }
        long discount;
        if (type == DiscountType.PERCENT) {
            long pct = Math.min(100L, value);
            discount = BigInteger.valueOf(basePrice)
                    .multiply(BigInteger.valueOf(pct))
                    .divide(HUNDRED)
                    .longValueExact();
            if (maxDiscountVnd != null && maxDiscountVnd > 0) {
                discount = Math.min(discount, maxDiscountVnd);
            }
        } else {
            discount = value;
        }
        return Math.max(0L, Math.min(basePrice, discount));
    }

    /**
     * Evaluates one automatic promotion with the E26 minimum-amount floor clamp. A promotion that removes the whole
     * price makes the product free (0 VND, no payment) and is not clamped (UNI-2817, M.Trường 2026-11-26); a price
     * left strictly between 0 and the minimum is still raised to the minimum.
     */
    public static AutoEvaluation evaluateAuto(long listPrice, AutoCandidate candidate, long minAmount) {
        long safeList = Math.max(0L, listPrice);
        long rawDiscount = computeRawDiscount(safeList, candidate.discountType(), candidate.discountValue(),
                candidate.maxDiscountVnd());
        long floor = minAmount > 0 ? Math.min(safeList, minAmount) : 0L;
        long rawAfter = Math.max(0L, safeList - rawDiscount);
        boolean free = rawDiscount > 0 && rawAfter == 0L;
        boolean floored = minAmount > 0 && rawDiscount > 0 && !free && rawAfter < floor;
        long promoPrice = free ? 0L : Math.max(rawAfter, floor);
        long effectiveDiscount = Math.max(0L, safeList - promoPrice);
        return new AutoEvaluation(candidate, promoPrice, effectiveDiscount, floored);
    }

    /** Picks the winning automatic promotion (E5): highest effective discount, then earliest {@code endsAt}. */
    public static AutoEvaluation selectBestAuto(long listPrice, List<AutoCandidate> candidates, long minAmount) {
        if (candidates == null || candidates.isEmpty() || listPrice <= 0) {
            return null;
        }
        return candidates.stream()
                .map(c -> evaluateAuto(listPrice, c, minAmount))
                .filter(eval -> eval.effectiveDiscount() > 0)
                .min(Comparator
                        .comparingLong(AutoEvaluation::effectiveDiscount).reversed()
                        .thenComparing(eval -> eval.candidate().endsAt())
                        .thenComparing(eval -> eval.candidate().id()))
                .orElse(null);
    }
}
