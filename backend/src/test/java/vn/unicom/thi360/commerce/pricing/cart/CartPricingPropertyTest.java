package vn.unicom.thi360.commerce.pricing.cart;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.pricing.PricingEngine.AutoCandidate;
import vn.unicom.thi360.commerce.pricing.PricingEngine.VoucherCandidate;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.LineInput;
import vn.unicom.thi360.commerce.pricing.cart.CartPricingInput.VoucherInput;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;

class CartPricingPropertyTest {

    private static final long SEED = 2026121102L;
    private static final int TRIALS = 1_000;
    private static final Instant BASE_TIME = Instant.parse("2026-12-11T00:00:00Z");

    @Test
    void invariantsHoldAcrossOneThousandRandomCarts() {
        Random rng = new Random(SEED);
        int zeroBaseCases = 0;
        int floorCases = 0;
        int combinableCases = 0;
        int nonCombinableCases = 0;

        for (int trial = 0; trial < TRIALS; trial++) {
            int lineCount = 1 + rng.nextInt(20);
            int autoPoolSize = 1 + rng.nextInt(4);
            List<AutoCandidate> autoPool = new ArrayList<>(autoPoolSize);
            Map<UUID, Integer> autoBudget = new HashMap<>();
            for (int a = 0; a < autoPoolSize; a++) {
                UUID id = new UUID(rng.nextLong(), rng.nextLong());
                DiscountType type = rng.nextBoolean() ? DiscountType.PERCENT : DiscountType.AMOUNT;
                long value = type == DiscountType.PERCENT
                        ? (rng.nextInt(6) == 0 ? 100L : 1L + rng.nextInt(99))
                        : rng.nextInt(300_001);
                Long cap = (type == DiscountType.PERCENT && rng.nextBoolean()) ? 1_000L + rng.nextInt(150_000) : null;
                autoPool.add(new AutoCandidate(id, "Auto-" + a, type, value, cap, BASE_TIME.plusSeconds(a * 3600L)));
                if (rng.nextBoolean()) {
                    autoBudget.put(id, rng.nextInt(6));
                }
            }

            List<LineInput> lines = new ArrayList<>(lineCount);
            for (int pos = 1; pos <= lineCount; pos++) {
                long listPrice = switch (rng.nextInt(10)) {
                    case 0 -> 0L;
                    case 1 -> 1L + rng.nextInt(15_000);
                    default -> rng.nextInt(2_000_001);
                };
                int qty = 1 + rng.nextInt(10);
                List<AutoCandidate> lineAutos = new ArrayList<>();
                for (AutoCandidate c : autoPool) {
                    if (rng.nextBoolean()) {
                        lineAutos.add(c);
                    }
                }
                lines.add(new LineInput(pos, "P-" + pos, 1 + rng.nextInt(5), listPrice, qty, lineAutos));
            }

            long minAmount = switch (rng.nextInt(4)) {
                case 0 -> 0L;
                case 1 -> 5_000L;
                default -> 10_000L;
            };
            if (minAmount > 0L) {
                floorCases++;
            }

            VoucherInput voucherInput = null;
            if (rng.nextInt(10) > 0) {
                boolean combinable = rng.nextBoolean();
                if (combinable) {
                    combinableCases++;
                } else {
                    nonCombinableCases++;
                }
                DiscountType vType = rng.nextBoolean() ? DiscountType.PERCENT : DiscountType.AMOUNT;
                long vVal = vType == DiscountType.PERCENT
                        ? (rng.nextInt(6) == 0 ? 100L : 1L + rng.nextInt(99))
                        : rng.nextInt(500_001);
                Long vCap = (vType == DiscountType.PERCENT && rng.nextBoolean()) ? 1_000L + rng.nextInt(200_000) : null;
                VoucherCandidate vc = new VoucherCandidate(
                        new UUID(rng.nextLong(), rng.nextLong()),
                        "V" + trial,
                        "Voucher " + trial,
                        vType,
                        vVal,
                        vCap,
                        combinable);
                Set<Integer> eligible = new HashSet<>();
                for (int pos = 1; pos <= lineCount; pos++) {
                    if (rng.nextInt(4) > 0) {
                        eligible.add(pos);
                    }
                }
                if (eligible.isEmpty()) {
                    zeroBaseCases++;
                }
                Long minSubtotal = rng.nextInt(3) == 0 ? (long) rng.nextInt(500_000) : null;
                voucherInput = new VoucherInput(vc, eligible, minSubtotal);
            }

            CartPricingInput input = new CartPricingInput(lines, voucherInput, autoBudget, minAmount);
            CartPricing pricing = CartPricingEngine.price(input);
            CartPricing repeat = CartPricingEngine.price(input);

            assertThat(pricing.fingerprint()).isEqualTo(repeat.fingerprint());
            assertThat(pricing.units()).isEqualTo(repeat.units());

            int expectedUnits = lines.stream().mapToInt(LineInput::quantity).sum();
            assertThat(pricing.units()).hasSize(expectedUnits);

            long sumList = 0L;
            long sumPromo = 0L;
            long sumVoucher = 0L;
            long sumDue = 0L;
            Map<UUID, Integer> observedAutoUnits = new HashMap<>();
            for (UnitPrice u : pricing.units()) {
                assertThat(u.amountDueVnd()).isGreaterThanOrEqualTo(0L);
                assertThat(u.promotionDiscountVnd()).isGreaterThanOrEqualTo(0L);
                assertThat(u.voucherDiscountVnd()).isGreaterThanOrEqualTo(0L);
                assertThat(u.amountDueVnd())
                        .isEqualTo(u.listPriceVnd() - u.promotionDiscountVnd() - u.voucherDiscountVnd());
                sumList += u.listPriceVnd();
                sumPromo += u.promotionDiscountVnd();
                sumVoucher += u.voucherDiscountVnd();
                sumDue += u.amountDueVnd();
                if (u.promotionId() != null) {
                    observedAutoUnits.merge(u.promotionId(), 1, Integer::sum);
                }
            }

            assertThat(sumList).isEqualTo(pricing.listVnd());
            assertThat(sumPromo).isEqualTo(pricing.promotionVnd());
            assertThat(sumVoucher).isEqualTo(pricing.voucherVnd());
            assertThat(sumDue).isEqualTo(pricing.amountDueVnd());
            assertThat(pricing.autoUnitsUsed()).isEqualTo(observedAutoUnits);

            for (Map.Entry<UUID, Integer> entry : observedAutoUnits.entrySet()) {
                if (autoBudget.containsKey(entry.getKey())) {
                    assertThat(entry.getValue()).isLessThanOrEqualTo(Math.max(0, autoBudget.get(entry.getKey())));
                }
            }

            if (pricing.voucher() instanceof VoucherOutcome.Applied applied) {
                assertThat(applied.discountVnd()).isEqualTo(pricing.voucherVnd()).isPositive();
                if (minAmount > 0L) {
                    assertThat(pricing.amountDueVnd() == 0L || pricing.amountDueVnd() >= minAmount)
                            .as("trial %d: amountDue=%d minAmount=%d", trial, pricing.amountDueVnd(), minAmount)
                            .isTrue();
                }
            } else {
                assertThat(pricing.voucherVnd()).isZero();
            }

            if (sumList == 0L) {
                zeroBaseCases++;
            }
        }

        assertThat(zeroBaseCases).isPositive();
        assertThat(floorCases).isPositive();
        assertThat(combinableCases).isPositive();
        assertThat(nonCombinableCases).isPositive();
    }

    @Test
    void maxSizeCartTwentyLinesByTenUnitsWithAndWithoutFloor() {
        List<LineInput> lines = new ArrayList<>(20);
        Set<Integer> allPositions = new HashSet<>();
        for (int pos = 1; pos <= 20; pos++) {
            lines.add(new LineInput(pos, "MAX-" + pos, 1, 100_003L, 10, List.of()));
            allPositions.add(pos);
        }
        VoucherCandidate v = new VoucherCandidate(
                UUID.randomUUID(), "BIG17", "17%", DiscountType.PERCENT, 17L, 1_000_000L, true);

        CartPricing withFloor = CartPricingEngine.price(
                new CartPricingInput(lines, new VoucherInput(v, allPositions, null), Map.of(), 10_000L));
        CartPricing withoutFloor = CartPricingEngine.price(
                new CartPricingInput(lines, new VoucherInput(v, allPositions, null), Map.of(), 0L));

        assertThat(withFloor.units()).hasSize(200);
        assertThat(withFloor.voucherVnd()).isEqualTo(1_000_000L);
        assertThat(withFloor.units().stream().mapToLong(UnitPrice::voucherDiscountVnd).sum()).isEqualTo(1_000_000L);
        assertThat(withFloor.amountDueVnd()).isEqualTo(withoutFloor.amountDueVnd());
        assertThat(withFloor.fingerprint()).isEqualTo(withoutFloor.fingerprint());
    }
}
