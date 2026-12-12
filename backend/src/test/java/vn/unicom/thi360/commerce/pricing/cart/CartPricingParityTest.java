package vn.unicom.thi360.commerce.pricing.cart;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.VoucherCandidate;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.LineInput;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.VoucherInput;
import vn.unicom.thi360.commerce.pricing.cart.VoucherOutcome.Plan;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;

/**
 * AC-4 (ĐT 29): Hardcoded single-line single-unit parity with {@code PriceCalculatorTest} (B4 rows 1–2),
 * with the three D-10 voucher floor cases updated to raise to {@code minAmount}.
 */
class CartPricingParityTest {

    private static final Instant T1 = Instant.parse("2026-11-21T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-22T00:00:00Z");

    private static AutoCandidate autoPercent(String name, long pct, Long maxCap, Instant endsAt) {
        return new AutoCandidate(UUID.randomUUID(), name, DiscountType.PERCENT, pct, maxCap, endsAt);
    }

    private static AutoCandidate autoAmount(String name, long amount, Instant endsAt) {
        return new AutoCandidate(UUID.randomUUID(), name, DiscountType.AMOUNT, amount, null, endsAt);
    }

    private static VoucherCandidate voucherPercent(String code, long pct, Long maxCap, boolean combinable) {
        return new VoucherCandidate(UUID.randomUUID(), code, "Voucher " + code, DiscountType.PERCENT, pct, maxCap,
                combinable);
    }

    private static VoucherCandidate voucherAmount(String code, long amount, boolean combinable) {
        return new VoucherCandidate(UUID.randomUUID(), code, "Voucher " + code, DiscountType.AMOUNT, amount, null,
                combinable);
    }

    private static CartPricing singleUnit(
            long listPrice,
            List<AutoCandidate> autos,
            VoucherCandidate voucher,
            long minAmount
    ) {
        LineInput line = new LineInput(1, "EXAM-1", 1, listPrice, 1, autos);
        VoucherInput voucherInput = voucher == null ? null : new VoucherInput(voucher, Set.of(1), null);
        return CartPricingEngine.price(new CartPricingInput(List.of(line), voucherInput, Map.of(), minAmount));
    }

    @Test
    void discountTable() {
        CartPricing pctNoCap = singleUnit(200_000L, List.of(autoPercent("20%", 20, null, T1)), null, 5_000L);
        assertThat(pctNoCap.promotionVnd()).isEqualTo(40_000L);
        assertThat(pctNoCap.amountDueVnd()).isEqualTo(160_000L);

        CartPricing pctCapped = singleUnit(200_000L, List.of(autoPercent("50% cap 30k", 50, 30_000L, T1)), null, 5_000L);
        assertThat(pctCapped.promotionVnd()).isEqualTo(30_000L);
        assertThat(pctCapped.amountDueVnd()).isEqualTo(170_000L);

        CartPricing fixedAmount = singleUnit(200_000L, List.of(autoAmount("-45k", 45_000L, T1)), null, 5_000L);
        assertThat(fixedAmount.promotionVnd()).isEqualTo(45_000L);
        assertThat(fixedAmount.amountDueVnd()).isEqualTo(155_000L);

        CartPricing flooredVnd = singleUnit(100_001L, List.of(autoPercent("33%", 33, null, T1)), null, 5_000L);
        assertThat(flooredVnd.promotionVnd()).isEqualTo(33_000L);
        assertThat(flooredVnd.amountDueVnd()).isEqualTo(67_001L);

        CartPricing onePercent = singleUnit(100_099L, List.of(autoPercent("1%", 1, null, T1)), null, 0L);
        assertThat(onePercent.promotionVnd()).isEqualTo(1_000L);
        assertThat(onePercent.amountDueVnd()).isEqualTo(99_099L);

        CartPricing fullPercent = singleUnit(120_000L, List.of(autoPercent("100%", 100, null, T1)), null, 0L);
        assertThat(fullPercent.promotionVnd()).isEqualTo(120_000L);
        assertThat(fullPercent.amountDueVnd()).isZero();

        CartPricing oversizedAmount = singleUnit(120_000L, List.of(autoAmount("-500k", 500_000L, T1)), null, 0L);
        assertThat(oversizedAmount.promotionVnd()).isEqualTo(120_000L);
        assertThat(oversizedAmount.amountDueVnd()).isZero();
    }

    @Test
    void bestAutoPromotionWins() {
        AutoCandidate small = autoAmount("Small 30k", 30_000L, T1);
        AutoCandidate bigger = autoAmount("Bigger 50k", 50_000L, T2);
        CartPricing highestDiscountWins = singleUnit(200_000L, List.of(small, bigger), null, 5_000L);
        assertThat(highestDiscountWins.units().getFirst().promotionId()).isEqualTo(bigger.id());
        assertThat(highestDiscountWins.promotionVnd()).isEqualTo(50_000L);
        assertThat(highestDiscountWins.amountDueVnd()).isEqualTo(150_000L);

        AutoCandidate endsLater = autoPercent("20% later", 20, null, T2);
        AutoCandidate endsEarlier = autoAmount("40k earlier", 40_000L, T1);
        CartPricing tieBrokenByEndsAt = singleUnit(200_000L, List.of(endsLater, endsEarlier), null, 5_000L);
        assertThat(tieBrokenByEndsAt.units().getFirst().promotionId()).isEqualTo(endsEarlier.id());
        assertThat(tieBrokenByEndsAt.promotionVnd()).isEqualTo(40_000L);
        assertThat(tieBrokenByEndsAt.amountDueVnd()).isEqualTo(160_000L);
    }

    @Test
    void voucherCombinationModes() {
        AutoCandidate auto20Pct = autoPercent("Auto 20%", 20, null, T1);

        VoucherCandidate stack10 = voucherPercent("STACK10", 10, null, true);
        CartPricing combined = singleUnit(200_000L, List.of(auto20Pct), stack10, 5_000L);
        assertThat(combined.promotionVnd()).isEqualTo(40_000L);
        assertThat(combined.voucherVnd()).isEqualTo(16_000L);
        assertThat(combined.amountDueVnd()).isEqualTo(144_000L);
        assertThat(combined.units().getFirst().promotionId()).isEqualTo(auto20Pct.id());
        assertThat(combined.voucher()).isEqualTo(new VoucherOutcome.Applied(stack10.id(), "STACK10", 16_000L, Plan.K));

        VoucherCandidate v50k = voucherAmount("V50K", 50_000L, false);
        CartPricing voucherWins = singleUnit(200_000L, List.of(auto20Pct), v50k, 5_000L);
        assertThat(voucherWins.promotionVnd()).isZero();
        assertThat(voucherWins.voucherVnd()).isEqualTo(50_000L);
        assertThat(voucherWins.amountDueVnd()).isEqualTo(150_000L);
        assertThat(voucherWins.units().getFirst().promotionId()).isNull();
        assertThat(voucherWins.voucher()).isEqualTo(new VoucherOutcome.Applied(v50k.id(), "V50K", 50_000L, Plan.M));

        VoucherCandidate v30k = voucherAmount("V30K", 30_000L, false);
        CartPricing autoWins = singleUnit(200_000L, List.of(auto20Pct), v30k, 5_000L);
        assertThat(autoWins.promotionVnd()).isEqualTo(40_000L);
        assertThat(autoWins.voucherVnd()).isZero();
        assertThat(autoWins.amountDueVnd()).isEqualTo(160_000L);
        assertThat(autoWins.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
    }

    @Test
    void unusedVoucherIsNotRecorded() {
        AutoCandidate auto20Pct = autoPercent("Auto 20%", 20, null, T1);

        CartPricing worseVoucher = singleUnit(200_000L, List.of(auto20Pct), voucherAmount("SMALL10K", 10_000L, false), 5_000L);
        assertThat(worseVoucher.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(worseVoucher.voucherVnd()).isZero();
        assertThat(worseVoucher.promotionVnd()).isEqualTo(40_000L);
        assertThat(worseVoucher.amountDueVnd()).isEqualTo(160_000L);
        assertThat(worseVoucher.units().getFirst().promotionId()).isEqualTo(auto20Pct.id());

        CartPricing tieVoucher = singleUnit(200_000L, List.of(auto20Pct), voucherAmount("SAME40K", 40_000L, false), 5_000L);
        assertThat(tieVoucher.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(tieVoucher.voucherVnd()).isZero();
        assertThat(tieVoucher.promotionVnd()).isEqualTo(40_000L);
        assertThat(tieVoucher.amountDueVnd()).isEqualTo(160_000L);
    }

    @Test
    void autoPromotionStopsAtMinimum() {
        AutoCandidate auto18k = autoAmount("Auto 18k", 18_000L, T1);
        CartPricing clamped = singleUnit(20_000L, List.of(auto18k), null, 5_000L);
        assertThat(clamped.amountDueVnd()).isEqualTo(5_000L);
        assertThat(clamped.promotionVnd()).isEqualTo(15_000L);
        assertThat(clamped.units().getFirst().promotionId()).isEqualTo(auto18k.id());

        CartPricing clamped10k = singleUnit(20_000L, List.of(auto18k), null, 10_000L);
        assertThat(clamped10k.amountDueVnd()).isEqualTo(10_000L);
        assertThat(clamped10k.promotionVnd()).isEqualTo(10_000L);

        CartPricing atFloor = singleUnit(5_000L, List.of(autoAmount("Auto 2k", 2_000L, T1)), null, 5_000L);
        assertThat(atFloor.amountDueVnd()).isEqualTo(5_000L);
        assertThat(atFloor.promotionVnd()).isZero();
        assertThat(atFloor.units().getFirst().promotionId()).isNull();

        CartPricing noFloor = singleUnit(20_000L, List.of(auto18k), null, 0L);
        assertThat(noFloor.amountDueVnd()).isEqualTo(2_000L);
        assertThat(noFloor.promotionVnd()).isEqualTo(18_000L);
    }

    @Test
    void autoPromotionDiscountingWholePriceMakesItFree() {
        long minAmount = 10_000L;

        AutoCandidate auto100 = autoPercent("100%", 100, null, T1);
        CartPricing full = singleUnit(49_000L, List.of(auto100), null, minAmount);
        assertThat(full.amountDueVnd()).isZero();
        assertThat(full.promotionVnd()).isEqualTo(49_000L);
        assertThat(full.units().getFirst().promotionId()).isEqualTo(auto100.id());

        CartPricing exactAmount = singleUnit(19_000L, List.of(autoAmount("-19k", 19_000L, T1)), null, minAmount);
        assertThat(exactAmount.amountDueVnd()).isZero();
        assertThat(exactAmount.promotionVnd()).isEqualTo(19_000L);

        CartPricing aboveList = singleUnit(19_000L, List.of(autoAmount("-50k", 50_000L, T1)), null, minAmount);
        assertThat(aboveList.amountDueVnd()).isZero();
        assertThat(aboveList.promotionVnd()).isEqualTo(19_000L);

        CartPricing cheapList = singleUnit(5_000L, List.of(auto100), null, minAmount);
        assertThat(cheapList.amountDueVnd()).isZero();
        assertThat(cheapList.promotionVnd()).isEqualTo(5_000L);

        CartPricing oneLeft = singleUnit(49_000L, List.of(autoAmount("-48,999", 48_999L, T1)), null, minAmount);
        assertThat(oneLeft.amountDueVnd()).isEqualTo(10_000L);
        assertThat(oneLeft.promotionVnd()).isEqualTo(39_000L);

        CartPricing withVoucher = singleUnit(
                49_000L,
                List.of(auto100, autoAmount("-5k", 5_000L, T2)),
                voucherAmount("V10K", 10_000L, true),
                minAmount);
        assertThat(withVoucher.amountDueVnd()).isZero();
        assertThat(withVoucher.units().getFirst().promotionId()).isEqualTo(auto100.id());
        assertThat(withVoucher.voucherVnd()).isZero();
        assertThat(withVoucher.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
    }

    @Test
    void voucherBelowMinimumRaisesToMinimum() {
        long minAmount = 5_000L;

        // D-10 (B4): raw final 4_999 raises to 5_000; tie between K and M (no auto) picks K (R-5.4, AC-24).
        VoucherCandidate v15001 = voucherAmount("V15001", 15_001L, false);
        CartPricing oneBelowMin = singleUnit(20_000L, List.of(), v15001, minAmount);
        assertThat(oneBelowMin.amountDueVnd()).isEqualTo(5_000L);
        assertThat(oneBelowMin.voucherVnd()).isEqualTo(15_000L);
        assertThat(oneBelowMin.voucher()).isEqualTo(new VoucherOutcome.Applied(v15001.id(), "V15001", 15_000L, Plan.K));

        VoucherCandidate v19999 = voucherAmount("V19999", 19_999L, false);
        CartPricing oneVndLeft = singleUnit(20_000L, List.of(), v19999, minAmount);
        assertThat(oneVndLeft.amountDueVnd()).isEqualTo(5_000L);
        assertThat(oneVndLeft.voucherVnd()).isEqualTo(15_000L);
        assertThat(oneVndLeft.voucher()).isEqualTo(new VoucherOutcome.Applied(v19999.id(), "V19999", 15_000L, Plan.K));

        VoucherCandidate v15000 = voucherAmount("V15000", 15_000L, false);
        CartPricing exactMin = singleUnit(20_000L, List.of(), v15000, minAmount);
        assertThat(exactMin.amountDueVnd()).isEqualTo(5_000L);
        assertThat(exactMin.voucherVnd()).isEqualTo(15_000L);
        assertThat(exactMin.voucher()).isEqualTo(new VoucherOutcome.Applied(v15000.id(), "V15000", 15_000L, Plan.K));

        VoucherCandidate v6k = voucherAmount("V6K", 6_000L, true);
        AutoCandidate auto10k = autoAmount("Auto 10k", 10_000L, T1);
        CartPricing combinedBelowMin = singleUnit(20_000L, List.of(auto10k), v6k, minAmount);
        assertThat(combinedBelowMin.promotionVnd()).isEqualTo(10_000L);
        assertThat(combinedBelowMin.voucherVnd()).isEqualTo(5_000L);
        assertThat(combinedBelowMin.amountDueVnd()).isEqualTo(5_000L);
        assertThat(combinedBelowMin.voucher()).isEqualTo(new VoucherOutcome.Applied(v6k.id(), "V6K", 5_000L, Plan.K));

        CartPricing floorDisabled = singleUnit(20_000L, List.of(), v19999, 0L);
        assertThat(floorDisabled.amountDueVnd()).isEqualTo(1L);
        assertThat(floorDisabled.voucherVnd()).isEqualTo(19_999L);
        assertThat(floorDisabled.voucher()).isEqualTo(new VoucherOutcome.Applied(v19999.id(), "V19999", 19_999L, Plan.K));
    }

    @Test
    void zeroDiscountVoucherIsNotRecorded() {
        AutoCandidate auto50 = autoAmount("Auto 50", 50L, T1);
        CartPricing combinedZero = singleUnit(100L, List.of(auto50), voucherPercent("TINY1", 1, null, true), 0L);
        assertThat(combinedZero.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(combinedZero.voucherVnd()).isZero();
        assertThat(combinedZero.promotionVnd()).isEqualTo(50L);
        assertThat(combinedZero.amountDueVnd()).isEqualTo(50L);

        CartPricing combinableAloneZero = singleUnit(50L, List.of(), voucherPercent("TINY1B", 1, null, true), 5_000L);
        assertThat(combinableAloneZero.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(combinableAloneZero.voucherVnd()).isZero();
        assertThat(combinableAloneZero.promotionVnd()).isZero();
        assertThat(combinableAloneZero.amountDueVnd()).isEqualTo(50L);

        CartPricing nonCombinableZero = singleUnit(50L, List.of(), voucherPercent("TINY1C", 1, null, false), 5_000L);
        assertThat(nonCombinableZero.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(nonCombinableZero.voucherVnd()).isZero();
        assertThat(nonCombinableZero.promotionVnd()).isZero();
        assertThat(nonCombinableZero.amountDueVnd()).isEqualTo(50L);
    }
}
