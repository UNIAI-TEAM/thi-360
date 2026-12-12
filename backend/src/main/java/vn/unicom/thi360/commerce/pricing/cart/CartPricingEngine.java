package vn.unicom.thi360.commerce.pricing.cart;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import vn.unicom.thi360.commerce.pricing.Apportion;
import vn.unicom.thi360.commerce.pricing.PricingEngine;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoEvaluation;
import vn.unicom.thi360.commerce.pricing.PricingEngine.VoucherCandidate;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.LineInput;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.VoucherInput;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintLine;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintUnit;
import vn.unicom.thi360.commerce.pricing.cart.VoucherOutcome.Plan;

public final class CartPricingEngine {

    private CartPricingEngine() {
    }

    private record PreVoucherUnit(
            int position,
            int ordinal,
            long listPriceVnd,
            UUID promotionId,
            long promotionDiscountVnd,
            long preVoucherPrice
    ) {
    }

    private record EvaluatedPlan(
            List<UnitPrice> units,
            long effectiveVoucherDiscount,
            long amountDueVnd
    ) {
    }

    public static CartPricing price(CartPricingInput in) {
        Objects.requireNonNull(in, "in");
        List<LineInput> orderedLines = in.lines().stream()
                .sorted(Comparator.comparingInt(LineInput::position))
                .toList();

        List<PreVoucherUnit> step1Units = evaluateAutoStep(orderedLines, in.autoUserBudget(), in.minAmount());
        VoucherInput voucherInput = in.voucher();
        if (voucherInput == null) {
            return buildResult(orderedLines, toUnitPricesWithoutVoucher(step1Units), new VoucherOutcome.None());
        }

        Set<Integer> eligiblePositions = voucherInput.eligiblePositions();
        boolean anyEligible = false;
        long eligibleSubtotal = 0L;
        for (PreVoucherUnit unit : step1Units) {
            if (eligiblePositions.contains(unit.position())) {
                anyEligible = true;
                eligibleSubtotal += unit.preVoucherPrice();
            }
        }

        if (!anyEligible) {
            return buildResult(orderedLines, toUnitPricesWithoutVoucher(step1Units), new VoucherOutcome.NotBetter());
        }

        Long minSubtotal = voucherInput.minEligibleSubtotalVnd();
        if (minSubtotal != null && eligibleSubtotal < minSubtotal) {
            return buildResult(
                    orderedLines,
                    toUnitPricesWithoutVoucher(step1Units),
                    new VoucherOutcome.MinSubtotal(minSubtotal - eligibleSubtotal));
        }

        VoucherCandidate candidate = voucherInput.candidate();
        if (candidate.combinable()) {
            boolean[] inBase = new boolean[step1Units.size()];
            for (int i = 0; i < step1Units.size(); i++) {
                inBase[i] = eligiblePositions.contains(step1Units.get(i).position());
            }
            EvaluatedPlan planK = applyVoucherPlan(step1Units, inBase, candidate, in.minAmount());
            VoucherOutcome outcome = planK.effectiveVoucherDiscount() > 0L
                    ? new VoucherOutcome.Applied(candidate.id(), candidate.code(), planK.effectiveVoucherDiscount(), Plan.K)
                    : new VoucherOutcome.NotBetter();
            return buildResult(orderedLines, planK.units(), outcome);
        }

        boolean[] inBaseK = new boolean[step1Units.size()];
        for (int i = 0; i < step1Units.size(); i++) {
            PreVoucherUnit unit = step1Units.get(i);
            inBaseK[i] = eligiblePositions.contains(unit.position()) && unit.promotionId() == null;
        }
        EvaluatedPlan planK = applyVoucherPlan(step1Units, inBaseK, candidate, in.minAmount());

        // Plan M drops auto on eligible units without returning their budget to ineligible units (R-5.1, R-5.4).
        List<PreVoucherUnit> planMPreUnits = new ArrayList<>(step1Units.size());
        boolean[] inBaseM = new boolean[step1Units.size()];
        for (int i = 0; i < step1Units.size(); i++) {
            PreVoucherUnit unit = step1Units.get(i);
            if (eligiblePositions.contains(unit.position())) {
                planMPreUnits.add(new PreVoucherUnit(
                        unit.position(), unit.ordinal(), unit.listPriceVnd(), null, 0L, unit.listPriceVnd()));
                inBaseM[i] = true;
            } else {
                planMPreUnits.add(unit);
                inBaseM[i] = false;
            }
        }
        EvaluatedPlan planM = applyVoucherPlan(planMPreUnits, inBaseM, candidate, in.minAmount());

        if (planM.amountDueVnd() < planK.amountDueVnd()) {
            VoucherOutcome outcome = new VoucherOutcome.Applied(
                    candidate.id(), candidate.code(), planM.effectiveVoucherDiscount(), Plan.M);
            return buildResult(orderedLines, planM.units(), outcome);
        }

        VoucherOutcome outcome = planK.effectiveVoucherDiscount() > 0L
                ? new VoucherOutcome.Applied(candidate.id(), candidate.code(), planK.effectiveVoucherDiscount(), Plan.K)
                : new VoucherOutcome.NotBetter();
        return buildResult(orderedLines, planK.units(), outcome);
    }

    private static List<PreVoucherUnit> evaluateAutoStep(
            List<LineInput> orderedLines,
            Map<UUID, Integer> autoUserBudget,
            long minAmount
    ) {
        Map<UUID, Integer> remainingBudget = new HashMap<>(autoUserBudget);
        List<PreVoucherUnit> result = new ArrayList<>();
        for (LineInput line : orderedLines) {
            for (int ordinal = 1; ordinal <= line.quantity(); ordinal++) {
                List<AutoCandidate> available = filterByBudget(line.autos(), remainingBudget);
                AutoEvaluation best = PricingEngine.selectBestAuto(line.listPriceVnd(), available, minAmount);
                if (best != null) {
                    UUID promoId = best.candidate().id();
                    if (remainingBudget.containsKey(promoId)) {
                        remainingBudget.put(promoId, remainingBudget.get(promoId) - 1);
                    }
                    result.add(new PreVoucherUnit(
                            line.position(),
                            ordinal,
                            line.listPriceVnd(),
                            promoId,
                            best.effectiveDiscount(),
                            best.promoPrice()));
                } else {
                    result.add(new PreVoucherUnit(
                            line.position(),
                            ordinal,
                            line.listPriceVnd(),
                            null,
                            0L,
                            line.listPriceVnd()));
                }
            }
        }
        return result;
    }

    private static List<AutoCandidate> filterByBudget(
            List<AutoCandidate> candidates,
            Map<UUID, Integer> remainingBudget
    ) {
        if (candidates.isEmpty() || remainingBudget.isEmpty()) {
            return candidates;
        }
        List<AutoCandidate> available = new ArrayList<>(candidates.size());
        for (AutoCandidate c : candidates) {
            Integer left = remainingBudget.get(c.id());
            if (left == null || left > 0) {
                available.add(c);
            }
        }
        return available;
    }

    private static EvaluatedPlan applyVoucherPlan(
            List<PreVoucherUnit> preUnits,
            boolean[] inBase,
            VoucherCandidate candidate,
            long minAmount
    ) {
        int n = preUnits.size();
        long preVoucherTotal = 0L;
        long baseTotal = 0L;
        long[] weights = new long[n];
        for (int i = 0; i < n; i++) {
            long prePrice = preUnits.get(i).preVoucherPrice();
            preVoucherTotal += prePrice;
            if (inBase[i]) {
                baseTotal += prePrice;
                weights[i] = prePrice;
            }
        }

        long rawDiscount = PricingEngine.computeRawDiscount(
                baseTotal, candidate.discountType(), candidate.discountValue(), candidate.maxDiscountVnd());
        long effectiveDiscount;
        if (rawDiscount == 0L) {
            effectiveDiscount = 0L;
        } else {
            long rawTotal = preVoucherTotal - rawDiscount;
            // D-10: strictly positive order totals below minAmount raise back to minAmount; exact 0 remains free.
            if (minAmount > 0L && rawTotal > 0L && rawTotal < minAmount) {
                effectiveDiscount = Math.max(0L, preVoucherTotal - minAmount);
            } else {
                effectiveDiscount = rawDiscount;
            }
        }

        long[] shares = effectiveDiscount > 0L
                ? Apportion.largestRemainder(effectiveDiscount, weights)
                : new long[n];

        List<UnitPrice> unitPrices = new ArrayList<>(n);
        long amountDueTotal = 0L;
        for (int i = 0; i < n; i++) {
            PreVoucherUnit pre = preUnits.get(i);
            long share = shares[i];
            long due = pre.preVoucherPrice() - share;
            unitPrices.add(new UnitPrice(
                    pre.position(),
                    pre.ordinal(),
                    pre.listPriceVnd(),
                    pre.promotionId(),
                    pre.promotionDiscountVnd(),
                    share,
                    due));
            amountDueTotal += due;
        }
        return new EvaluatedPlan(unitPrices, effectiveDiscount, amountDueTotal);
    }

    private static List<UnitPrice> toUnitPricesWithoutVoucher(List<PreVoucherUnit> preUnits) {
        List<UnitPrice> units = new ArrayList<>(preUnits.size());
        for (PreVoucherUnit pre : preUnits) {
            units.add(new UnitPrice(
                    pre.position(),
                    pre.ordinal(),
                    pre.listPriceVnd(),
                    pre.promotionId(),
                    pre.promotionDiscountVnd(),
                    0L,
                    pre.preVoucherPrice()));
        }
        return units;
    }

    private static CartPricing buildResult(
            List<LineInput> orderedLines,
            List<UnitPrice> units,
            VoucherOutcome outcome
    ) {
        long listVnd = 0L;
        long promotionVnd = 0L;
        long voucherVnd = 0L;
        long amountDueVnd = 0L;
        Map<UUID, Integer> autoUnitsUsed = new LinkedHashMap<>();
        Map<Integer, List<FingerprintUnit>> unitsByPosition = new LinkedHashMap<>();

        for (UnitPrice unit : units) {
            listVnd += unit.listPriceVnd();
            promotionVnd += unit.promotionDiscountVnd();
            voucherVnd += unit.voucherDiscountVnd();
            amountDueVnd += unit.amountDueVnd();
            if (unit.promotionId() != null) {
                autoUnitsUsed.merge(unit.promotionId(), 1, Integer::sum);
            }
            unitsByPosition.computeIfAbsent(unit.position(), ignored -> new ArrayList<>())
                    .add(new FingerprintUnit(
                            unit.ordinal(),
                            unit.listPriceVnd(),
                            unit.promotionId(),
                            unit.promotionDiscountVnd(),
                            unit.voucherDiscountVnd()));
        }

        List<FingerprintLine> fpLines = new ArrayList<>(orderedLines.size());
        for (LineInput line : orderedLines) {
            fpLines.add(new FingerprintLine(
                    line.position(),
                    line.productCode(),
                    line.versionNo(),
                    line.quantity(),
                    unitsByPosition.getOrDefault(line.position(), List.of())));
        }

        UUID appliedVoucherId = null;
        String appliedVoucherCode = null;
        if (outcome instanceof VoucherOutcome.Applied applied) {
            appliedVoucherId = applied.id();
            appliedVoucherCode = applied.code();
        }
        String fingerprint = QuoteFingerprint.of(fpLines, appliedVoucherId, appliedVoucherCode);

        return new CartPricing(units, outcome, listVnd, promotionVnd, voucherVnd, amountDueVnd, autoUnitsUsed, fingerprint);
    }
}
