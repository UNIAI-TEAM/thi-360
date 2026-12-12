package vn.unicom.thi360.commerce.pricing.cart;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.VoucherCandidate;

public record CartPricingInput(
        List<LineInput> lines,
        VoucherInput voucher,
        Map<UUID, Integer> autoUserBudget,
        long minAmount
) {

    public CartPricingInput {
        if (minAmount < 0L) {
            throw new IllegalArgumentException("minAmount must be >= 0");
        }
        lines = lines == null ? List.of() : List.copyOf(lines);
        Set<Integer> positions = new HashSet<>(lines.size());
        for (LineInput line : lines) {
            Objects.requireNonNull(line, "line");
            if (!positions.add(line.position())) {
                throw new IllegalArgumentException("Duplicate line position: " + line.position());
            }
        }
        autoUserBudget = autoUserBudget == null ? Map.of() : Map.copyOf(autoUserBudget);
    }

    public record LineInput(
            int position,
            String productCode,
            int versionNo,
            long listPriceVnd,
            int quantity,
            List<AutoCandidate> autos
    ) {

        public LineInput {
            if (position < 1) {
                throw new IllegalArgumentException("position must be >= 1");
            }
            Objects.requireNonNull(productCode, "productCode");
            if (listPriceVnd < 0L) {
                throw new IllegalArgumentException("listPriceVnd must be >= 0");
            }
            if (quantity < 1) {
                throw new IllegalArgumentException("quantity must be >= 1");
            }
            autos = autos == null ? List.of() : List.copyOf(autos);
        }
    }

    public record VoucherInput(
            VoucherCandidate candidate,
            Set<Integer> eligiblePositions,
            Long minEligibleSubtotalVnd
    ) {

        public VoucherInput {
            Objects.requireNonNull(candidate, "candidate");
            eligiblePositions = eligiblePositions == null ? Set.of() : Set.copyOf(eligiblePositions);
            if (minEligibleSubtotalVnd != null && minEligibleSubtotalVnd < 0L) {
                throw new IllegalArgumentException("minEligibleSubtotalVnd must be >= 0");
            }
        }
    }
}
