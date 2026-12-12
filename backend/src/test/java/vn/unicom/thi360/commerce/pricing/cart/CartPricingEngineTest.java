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

class CartPricingEngineTest {

    private static final Instant T1 = Instant.parse("2026-12-11T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-12-12T00:00:00Z");
    private static final long FLOOR_10K = 10_000L;

    private static final UUID AUTO_A_20_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final AutoCandidate AUTO_A_20 = new AutoCandidate(
            AUTO_A_20_ID, "Auto A 20%", DiscountType.PERCENT, 20L, null, T1);

    private static List<LineInput> ac7Lines() {
        return List.of(
                new LineInput(1, "EXAM-A", 1, 100_000L, 2, List.of(AUTO_A_20)),
                new LineInput(2, "BUNDLE-B", 1, 300_000L, 1, List.of()));
    }

    private static VoucherCandidate voucherAmount(String code, long amount, boolean combinable) {
        return new VoucherCandidate(UUID.randomUUID(), code, "Voucher " + code, DiscountType.AMOUNT, amount, null, combinable);
    }

    private static VoucherCandidate voucherPercent(String code, long pct, Long maxCap, boolean combinable) {
        return new VoucherCandidate(UUID.randomUUID(), code, "Voucher " + code, DiscountType.PERCENT, pct, maxCap, combinable);
    }

    @Test
    void mixedCartWithAuto() {
        CartPricing result = CartPricingEngine.price(new CartPricingInput(ac7Lines(), null, Map.of(), FLOOR_10K));

        assertThat(result.voucher()).isInstanceOf(VoucherOutcome.None.class);
        assertThat(result.listVnd()).isEqualTo(500_000L);
        assertThat(result.promotionVnd()).isEqualTo(40_000L);
        assertThat(result.voucherVnd()).isZero();
        assertThat(result.amountDueVnd()).isEqualTo(460_000L);
        assertThat(result.autoUnitsUsed()).containsExactlyEntriesOf(Map.of(AUTO_A_20_ID, 2));
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, AUTO_A_20_ID, 20_000L, 0L, 80_000L),
                new UnitPrice(1, 2, 100_000L, AUTO_A_20_ID, 20_000L, 0L, 80_000L),
                new UnitPrice(2, 1, 300_000L, null, 0L, 0L, 300_000L));
    }

    @Test
    void voucherAc19FixedAmountCombinableOnScopedExam() {
        VoucherCandidate v = voucherAmount("V50K-A", 50_000L, true);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1), null),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "V50K-A", 50_000L, Plan.K));
        assertThat(result.promotionVnd()).isEqualTo(40_000L);
        assertThat(result.voucherVnd()).isEqualTo(50_000L);
        assertThat(result.amountDueVnd()).isEqualTo(410_000L);
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, AUTO_A_20_ID, 20_000L, 25_000L, 55_000L),
                new UnitPrice(1, 2, 100_000L, AUTO_A_20_ID, 20_000L, 25_000L, 55_000L),
                new UnitPrice(2, 1, 300_000L, null, 0L, 0L, 300_000L));
    }

    @Test
    void voucherAc20PercentWithCapAndMinSubtotalThreeCarts() {
        VoucherCandidate v = voucherPercent("SAVE20", 20L, 100_000L, true);

        CartPricing cart1 = CartPricingEngine.price(new CartPricingInput(
                List.of(new LineInput(1, "EXAM-A", 1, 100_000L, 1, List.of(AUTO_A_20))),
                new VoucherInput(v, Set.of(1), 200_000L),
                Map.of(),
                FLOOR_10K));
        assertThat(cart1.voucher()).isEqualTo(new VoucherOutcome.MinSubtotal(120_000L));
        assertThat(cart1.voucherVnd()).isZero();
        assertThat(cart1.amountDueVnd()).isEqualTo(80_000L);

        CartPricing cart2 = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1, 2), 200_000L),
                Map.of(),
                FLOOR_10K));
        assertThat(cart2.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "SAVE20", 92_000L, Plan.K));
        assertThat(cart2.voucherVnd()).isEqualTo(92_000L);
        assertThat(cart2.amountDueVnd()).isEqualTo(368_000L);

        CartPricing cart3 = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-A", 1, 100_000L, 2, List.of(AUTO_A_20)),
                        new LineInput(2, "BUNDLE-B", 1, 300_000L, 2, List.of())),
                new VoucherInput(v, Set.of(1, 2), 200_000L),
                Map.of(),
                FLOOR_10K));
        assertThat(cart3.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "SAVE20", 100_000L, Plan.K));
        assertThat(cart3.voucherVnd()).isEqualTo(100_000L);
        assertThat(cart3.amountDueVnd()).isEqualTo(660_000L);
    }

    @Test
    void voucherAc21NonCombinablePlanMWinsDropsAutoAndBudget() {
        VoucherCandidate v = voucherPercent("HALF50", 50L, null, false);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1, 2), null),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "HALF50", 250_000L, Plan.M));
        assertThat(result.promotionVnd()).isZero();
        assertThat(result.voucherVnd()).isEqualTo(250_000L);
        assertThat(result.amountDueVnd()).isEqualTo(250_000L);
        assertThat(result.autoUnitsUsed()).isEmpty();
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, null, 0L, 50_000L, 50_000L),
                new UnitPrice(1, 2, 100_000L, null, 0L, 50_000L, 50_000L),
                new UnitPrice(2, 1, 300_000L, null, 0L, 150_000L, 150_000L));
    }

    @Test
    void voucherAc22NonCombinablePlanKWinsWithZeroVoucherNotBetter() {
        VoucherCandidate v = voucherPercent("SMALL10A", 10L, null, false);
        CartPricing withoutVoucher = CartPricingEngine.price(new CartPricingInput(ac7Lines(), null, Map.of(), FLOOR_10K));
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1), null),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(result.promotionVnd()).isEqualTo(40_000L);
        assertThat(result.voucherVnd()).isZero();
        assertThat(result.amountDueVnd()).isEqualTo(460_000L);
        assertThat(result.autoUnitsUsed()).containsExactlyEntriesOf(Map.of(AUTO_A_20_ID, 2));
        assertThat(result.fingerprint()).isEqualTo(withoutVoucher.fingerprint());
    }

    @Test
    void voucherAc23NonCombinableMinSubtotalCheckedOnEligibleAndPlanKWinsWithDiscount() {
        VoucherCandidate v = voucherPercent("ALL10", 10L, null, false);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1, 2), 400_000L),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "ALL10", 30_000L, Plan.K));
        assertThat(result.promotionVnd()).isEqualTo(40_000L);
        assertThat(result.voucherVnd()).isEqualTo(30_000L);
        assertThat(result.amountDueVnd()).isEqualTo(430_000L);
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, AUTO_A_20_ID, 20_000L, 0L, 80_000L),
                new UnitPrice(1, 2, 100_000L, AUTO_A_20_ID, 20_000L, 0L, 80_000L),
                new UnitPrice(2, 1, 300_000L, null, 0L, 30_000L, 270_000L));
    }

    @Test
    void voucherAc24NonCombinableTieBetweenKAndMChoosesK() {
        VoucherCandidate v = voucherPercent("E20", 20L, null, false);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                List.of(new LineInput(1, "EXAM-E", 1, 50_000L, 1, List.of())),
                new VoucherInput(v, Set.of(1), null),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "E20", 10_000L, Plan.K));
        assertThat(result.voucherVnd()).isEqualTo(10_000L);
        assertThat(result.amountDueVnd()).isEqualTo(40_000L);
    }

    @Test
    void voucherAc25IneligibleScopeMatchesNoVoucherQuote() {
        VoucherCandidate v = voucherAmount("BUNDLE-D", 50_000L, true);
        CartPricing withoutVoucher = CartPricingEngine.price(new CartPricingInput(ac7Lines(), null, Map.of(), FLOOR_10K));
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(), 100_000L),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(result.voucherVnd()).isZero();
        assertThat(result.promotionVnd()).isEqualTo(withoutVoucher.promotionVnd());
        assertThat(result.amountDueVnd()).isEqualTo(withoutVoucher.amountDueVnd());
        assertThat(result.units()).isEqualTo(withoutVoucher.units());
        assertThat(result.fingerprint()).isEqualTo(withoutVoucher.fingerprint());
    }

    @Test
    void voucherAllocationLargestRemainder() {
        VoucherCandidate v = voucherPercent("CAP30K", 10L, 30_000L, true);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                ac7Lines(),
                new VoucherInput(v, Set.of(1, 2), null),
                Map.of(),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v.id(), "CAP30K", 30_000L, Plan.K));
        assertThat(result.voucherVnd()).isEqualTo(30_000L);
        assertThat(result.amountDueVnd()).isEqualTo(430_000L);
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, AUTO_A_20_ID, 20_000L, 5_218L, 74_782L),
                new UnitPrice(1, 2, 100_000L, AUTO_A_20_ID, 20_000L, 5_217L, 74_783L),
                new UnitPrice(2, 1, 300_000L, null, 0L, 19_565L, 280_435L));
    }

    @Test
    void floorAc27SingleUnitBelowMinRaisesToMinAndFullDiscountIsFree() {
        List<LineInput> lineF = List.of(new LineInput(1, "EXAM-F", 1, 15_000L, 1, List.of()));

        VoucherCandidate v6k = voucherAmount("V6K", 6_000L, true);
        CartPricing case1 = CartPricingEngine.price(new CartPricingInput(lineF, new VoucherInput(v6k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(case1.amountDueVnd()).isEqualTo(10_000L);
        assertThat(case1.voucherVnd()).isEqualTo(5_000L);
        assertThat(case1.voucher()).isEqualTo(new VoucherOutcome.Applied(v6k.id(), "V6K", 5_000L, Plan.K));

        VoucherCandidate v100 = voucherPercent("V100", 100L, null, true);
        CartPricing case2 = CartPricingEngine.price(new CartPricingInput(lineF, new VoucherInput(v100, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(case2.amountDueVnd()).isZero();
        assertThat(case2.voucherVnd()).isEqualTo(15_000L);
        assertThat(case2.voucher()).isEqualTo(new VoucherOutcome.Applied(v100.id(), "V100", 15_000L, Plan.K));

        VoucherCandidate v15k = voucherAmount("V15K", 15_000L, true);
        CartPricing case3 = CartPricingEngine.price(new CartPricingInput(lineF, new VoucherInput(v15k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(case3.amountDueVnd()).isZero();
        assertThat(case3.voucherVnd()).isEqualTo(15_000L);
        assertThat(case3.voucher()).isEqualTo(new VoucherOutcome.Applied(v15k.id(), "V15K", 15_000L, Plan.K));

        VoucherCandidate v14k = voucherAmount("V14K", 14_000L, true);
        CartPricing case4 = CartPricingEngine.price(new CartPricingInput(lineF, new VoucherInput(v14k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(case4.amountDueVnd()).isEqualTo(10_000L);
        assertThat(case4.voucherVnd()).isEqualTo(5_000L);
        assertThat(case4.voucher()).isEqualTo(new VoucherOutcome.Applied(v14k.id(), "V14K", 5_000L, Plan.K));
    }

    @Test
    void floorAc28MultiLineTotalAtFloorKeepsNoUnitNegative() {
        UUID autoBId = UUID.randomUUID();
        AutoCandidate auto80 = new AutoCandidate(autoBId, "Auto 80%", DiscountType.PERCENT, 80L, null, T1);
        List<LineInput> lines = List.of(
                new LineInput(1, "EXAM-AP", 1, 10_000L, 1, List.of()),
                new LineInput(2, "EXAM-BP", 1, 20_000L, 1, List.of(auto80)));
        VoucherCandidate v10k = voucherAmount("V10K-AP", 10_000L, true);

        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(v10k, Set.of(1), null), Map.of(), FLOOR_10K));

        assertThat(result.amountDueVnd()).isEqualTo(10_000L);
        assertThat(result.voucherVnd()).isEqualTo(10_000L);
        assertThat(result.promotionVnd()).isEqualTo(10_000L);
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 10_000L, null, 0L, 10_000L, 0L),
                new UnitPrice(2, 1, 20_000L, autoBId, 10_000L, 0L, 10_000L));
    }

    @Test
    void floorAc28aProductPublishedBelowFloor() {
        List<LineInput> lineH = List.of(new LineInput(1, "EXAM-H", 1, 5_000L, 1, List.of()));

        CartPricing noVoucher = CartPricingEngine.price(new CartPricingInput(lineH, null, Map.of(), FLOOR_10K));
        assertThat(noVoucher.amountDueVnd()).isEqualTo(5_000L);
        assertThat(noVoucher.voucher()).isInstanceOf(VoucherOutcome.None.class);

        VoucherCandidate v1k = voucherAmount("V1K", 1_000L, true);
        CartPricing smallVoucher = CartPricingEngine.price(new CartPricingInput(
                lineH, new VoucherInput(v1k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(smallVoucher.amountDueVnd()).isEqualTo(5_000L);
        assertThat(smallVoucher.voucherVnd()).isZero();
        assertThat(smallVoucher.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);
        assertThat(smallVoucher.fingerprint()).isEqualTo(noVoucher.fingerprint());

        VoucherCandidate v100 = voucherPercent("FREE100", 100L, null, true);
        CartPricing freeVoucher = CartPricingEngine.price(new CartPricingInput(
                lineH, new VoucherInput(v100, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(freeVoucher.amountDueVnd()).isZero();
        assertThat(freeVoucher.voucherVnd()).isEqualTo(5_000L);
        assertThat(freeVoucher.voucher()).isEqualTo(new VoucherOutcome.Applied(v100.id(), "FREE100", 5_000L, Plan.K));
    }

    @Test
    void floorNonCombinablePlansComparedAfterFloor() {
        UUID autoId = UUID.randomUUID();
        AutoCandidate auto5k = new AutoCandidate(autoId, "Auto 5k", DiscountType.AMOUNT, 5_000L, null, T1);
        List<LineInput> lines = List.of(new LineInput(1, "EXAM-F", 1, 15_000L, 1, List.of(auto5k)));

        // Auto leaves 10k (Plan K); non-combinable 14k voucher clamps to 10k (Plan M) -> tie chooses K (NotBetter).
        VoucherCandidate v14k = voucherAmount("V14K-NC", 14_000L, false);
        CartPricing tieAfterFloor = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(v14k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(tieAfterFloor.amountDueVnd()).isEqualTo(10_000L);
        assertThat(tieAfterFloor.promotionVnd()).isEqualTo(5_000L);
        assertThat(tieAfterFloor.voucherVnd()).isZero();
        assertThat(tieAfterFloor.voucher()).isInstanceOf(VoucherOutcome.NotBetter.class);

        VoucherCandidate v15k = voucherAmount("V15K-NC", 15_000L, false);
        CartPricing freeWins = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(v15k, Set.of(1), null), Map.of(), FLOOR_10K));
        assertThat(freeWins.amountDueVnd()).isZero();
        assertThat(freeWins.promotionVnd()).isZero();
        assertThat(freeWins.voucherVnd()).isEqualTo(15_000L);
        assertThat(freeWins.voucher()).isEqualTo(new VoucherOutcome.Applied(v15k.id(), "V15K-NC", 15_000L, Plan.M));
    }

    @Test
    void budgetFollowsLineOrder() {
        UUID dealId = UUID.randomUUID();
        AutoCandidate deal100 = new AutoCandidate(dealId, "Deal 100%", DiscountType.PERCENT, 100L, null, T1);

        CartPricing aFirst = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-AP", 1, 50_000L, 1, List.of(deal100)),
                        new LineInput(2, "EXAM-BP", 1, 100_000L, 1, List.of(deal100))),
                null,
                Map.of(dealId, 1),
                FLOOR_10K));
        assertThat(aFirst.amountDueVnd()).isEqualTo(100_000L);
        assertThat(aFirst.units()).containsExactly(
                new UnitPrice(1, 1, 50_000L, dealId, 50_000L, 0L, 0L),
                new UnitPrice(2, 1, 100_000L, null, 0L, 0L, 100_000L));

        CartPricing bFirst = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-BP", 1, 100_000L, 1, List.of(deal100)),
                        new LineInput(2, "EXAM-AP", 1, 50_000L, 1, List.of(deal100))),
                null,
                Map.of(dealId, 1),
                FLOOR_10K));
        assertThat(bFirst.amountDueVnd()).isEqualTo(50_000L);
        assertThat(bFirst.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, dealId, 100_000L, 0L, 0L),
                new UnitPrice(2, 1, 50_000L, null, 0L, 0L, 50_000L));
    }

    @Test
    void autoBudgetAc64SingleUnitFreeDealThenListPrice() {
        UUID dealId = UUID.randomUUID();
        AutoCandidate deal100 = new AutoCandidate(dealId, "Deal G 100%", DiscountType.PERCENT, 100L, null, T1);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                List.of(new LineInput(1, "EXAM-G", 1, 50_000L, 3, List.of(deal100))),
                null,
                Map.of(dealId, 1),
                FLOOR_10K));

        assertThat(result.listVnd()).isEqualTo(150_000L);
        assertThat(result.promotionVnd()).isEqualTo(50_000L);
        assertThat(result.amountDueVnd()).isEqualTo(100_000L);
        assertThat(result.autoUnitsUsed()).containsExactlyEntriesOf(Map.of(dealId, 1));
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 50_000L, dealId, 50_000L, 0L, 0L),
                new UnitPrice(1, 2, 50_000L, null, 0L, 0L, 50_000L),
                new UnitPrice(1, 3, 50_000L, null, 0L, 0L, 50_000L));
    }

    @Test
    void autoBudgetAc67UnlimitedAutoAppliesToEveryUnit() {
        UUID dealId = UUID.randomUUID();
        AutoCandidate deal100 = new AutoCandidate(dealId, "Deal G 100%", DiscountType.PERCENT, 100L, null, T1);
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                List.of(new LineInput(1, "EXAM-G", 1, 50_000L, 3, List.of(deal100))),
                null,
                Map.of(),
                FLOOR_10K));

        assertThat(result.promotionVnd()).isEqualTo(150_000L);
        assertThat(result.amountDueVnd()).isZero();
        assertThat(result.autoUnitsUsed()).containsExactlyEntriesOf(Map.of(dealId, 3));
        assertThat(result.units()).allSatisfy(u -> {
            assertThat(u.promotionId()).isEqualTo(dealId);
            assertThat(u.amountDueVnd()).isZero();
        });
    }

    @Test
    void autoBudgetPlanMDoesNotReturnDroppedBudgetToOtherUnits() {
        UUID dealId = UUID.randomUUID();
        AutoCandidate deal20 = new AutoCandidate(dealId, "Limited 20%", DiscountType.PERCENT, 20L, null, T1);
        VoucherCandidate v50 = voucherPercent("V50-L1", 50L, null, false);

        // Step 1 gives the single budget unit of deal20 to line 1 (eligible); line 2 (ineligible) gets list price.
        // Plan M drops deal20 from line 1; line 2 must NOT receive the dropped budget unit.
        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-1", 1, 100_000L, 1, List.of(deal20)),
                        new LineInput(2, "EXAM-2", 1, 100_000L, 1, List.of(deal20))),
                new VoucherInput(v50, Set.of(1), null),
                Map.of(dealId, 1),
                FLOOR_10K));

        assertThat(result.voucher()).isEqualTo(new VoucherOutcome.Applied(v50.id(), "V50-L1", 50_000L, Plan.M));
        assertThat(result.promotionVnd()).isZero();
        assertThat(result.voucherVnd()).isEqualTo(50_000L);
        assertThat(result.amountDueVnd()).isEqualTo(150_000L);
        assertThat(result.autoUnitsUsed()).isEmpty();
        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 100_000L, null, 0L, 50_000L, 50_000L),
                new UnitPrice(2, 1, 100_000L, null, 0L, 0L, 100_000L));
    }

    @Test
    void autoBudgetExhaustedFallsBackToNextBestAuto() {
        UUID deal100Id = UUID.randomUUID();
        UUID fallbackId = UUID.randomUUID();
        AutoCandidate deal100 = new AutoCandidate(deal100Id, "Deal 100%", DiscountType.PERCENT, 100L, null, T1);
        AutoCandidate fallback20 = new AutoCandidate(fallbackId, "Fallback 20%", DiscountType.PERCENT, 20L, null, T2);

        CartPricing result = CartPricingEngine.price(new CartPricingInput(
                List.of(new LineInput(1, "EXAM-G", 1, 50_000L, 2, List.of(deal100, fallback20))),
                null,
                Map.of(deal100Id, 1),
                FLOOR_10K));

        assertThat(result.units()).containsExactly(
                new UnitPrice(1, 1, 50_000L, deal100Id, 50_000L, 0L, 0L),
                new UnitPrice(1, 2, 50_000L, fallbackId, 10_000L, 0L, 40_000L));
        assertThat(result.autoUnitsUsed()).containsExactlyEntriesOf(Map.of(deal100Id, 1, fallbackId, 1));
    }
}
