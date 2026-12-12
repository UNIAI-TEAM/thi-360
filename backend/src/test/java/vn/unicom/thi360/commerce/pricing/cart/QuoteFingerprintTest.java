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
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintLine;
import vn.unicom.thi360.commerce.pricing.cart.QuoteFingerprint.FingerprintUnit;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;

class QuoteFingerprintTest {

    private static final Instant T1 = Instant.parse("2026-12-11T00:00:00Z");

    @Test
    void sameTotalWithDifferentPerLinePromotionsProducesDifferentFingerprint() {
        UUID autoA1 = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001");
        UUID autoA2 = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002");
        UUID autoB = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001");

        // AC-9: A 20% off (2x80k) + B 300k = 460k vs A 10% off (2x90k) + B -20k (280k) = 460k.
        CartPricing first = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-A", 1, 100_000L, 2,
                                List.of(new AutoCandidate(autoA1, "A 20%", DiscountType.PERCENT, 20L, null, T1))),
                        new LineInput(2, "BUNDLE-B", 1, 300_000L, 1, List.of())),
                null,
                Map.of(),
                10_000L));

        CartPricing second = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-A", 1, 100_000L, 2,
                                List.of(new AutoCandidate(autoA2, "A 10%", DiscountType.PERCENT, 10L, null, T1))),
                        new LineInput(2, "BUNDLE-B", 1, 300_000L, 1,
                                List.of(new AutoCandidate(autoB, "B -20k", DiscountType.AMOUNT, 20_000L, null, T1)))),
                null,
                Map.of(),
                10_000L));

        assertThat(first.amountDueVnd()).isEqualTo(460_000L);
        assertThat(second.amountDueVnd()).isEqualTo(460_000L);
        assertThat(first.fingerprint()).hasSize(64).isNotEqualTo(second.fingerprint());
    }

    @Test
    void unappliedVoucherIsExcludedFromFingerprintAndAppliedVoucherChangesIt() {
        UUID autoId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        List<LineInput> lines = List.of(
                new LineInput(1, "EXAM-A", 1, 100_000L, 2,
                        List.of(new AutoCandidate(autoId, "A 20%", DiscountType.PERCENT, 20L, null, T1))));

        CartPricing noVoucher = CartPricingEngine.price(new CartPricingInput(lines, null, Map.of(), 10_000L));

        VoucherCandidate notBetterVoucher = new VoucherCandidate(
                UUID.randomUUID(), "WEAK10", "10%", DiscountType.PERCENT, 10L, null, false);
        CartPricing notBetter = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(notBetterVoucher, Set.of(1), null), Map.of(), 10_000L));

        VoucherCandidate minSubVoucher = new VoucherCandidate(
                UUID.randomUUID(), "HIGHMIN", "10%", DiscountType.PERCENT, 10L, null, true);
        CartPricing minSub = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(minSubVoucher, Set.of(1), 500_000L), Map.of(), 10_000L));

        assertThat(notBetter.fingerprint()).isEqualTo(noVoucher.fingerprint());
        assertThat(minSub.fingerprint()).isEqualTo(noVoucher.fingerprint());

        VoucherCandidate v1 = new VoucherCandidate(
                UUID.fromString("22222222-2222-2222-2222-222222222221"), "V1", "10k", DiscountType.AMOUNT, 10_000L, null, true);
        VoucherCandidate v2 = new VoucherCandidate(
                UUID.fromString("22222222-2222-2222-2222-222222222222"), "V2", "10k", DiscountType.AMOUNT, 10_000L, null, true);
        CartPricing appliedV1 = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(v1, Set.of(1), null), Map.of(), 10_000L));
        CartPricing appliedV2 = CartPricingEngine.price(new CartPricingInput(
                lines, new VoucherInput(v2, Set.of(1), null), Map.of(), 10_000L));

        assertThat(appliedV1.amountDueVnd()).isEqualTo(appliedV2.amountDueVnd());
        assertThat(appliedV1.fingerprint()).isNotEqualTo(noVoucher.fingerprint());
        assertThat(appliedV1.fingerprint()).isNotEqualTo(appliedV2.fingerprint());
    }

    @Test
    void persistedOrderLinesReconstructExactSameFingerprintAsQuote() {
        UUID autoId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        UUID voucherId = UUID.fromString("33333333-3333-3333-3333-333333333333");
        AutoCandidate auto = new AutoCandidate(autoId, "A 20%", DiscountType.PERCENT, 20L, null, T1);
        VoucherCandidate voucher = new VoucherCandidate(
                voucherId, "CAP30K", "10% max 30k", DiscountType.PERCENT, 10L, 30_000L, true);

        CartPricing quoted = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-A", 2, 100_000L, 2, List.of(auto)),
                        new LineInput(2, "BUNDLE-B", 4, 300_000L, 1, List.of())),
                new VoucherInput(voucher, Set.of(1, 2), null),
                Map.of(),
                10_000L));

        List<FingerprintLine> persistedLines = List.of(
                new FingerprintLine(2, "bundle-b", 4, 1, List.of(
                        new FingerprintUnit(1, 300_000L, null, 0L, 19_565L))),
                new FingerprintLine(1, " exam-a ", 2, 2, List.of(
                        new FingerprintUnit(2, 100_000L, autoId, 20_000L, 5_217L),
                        new FingerprintUnit(1, 100_000L, autoId, 20_000L, 5_218L))));

        String fromPersisted = QuoteFingerprint.of(persistedLines, voucherId, "cap30k");
        assertThat(fromPersisted).isEqualTo(quoted.fingerprint());

        CartPricing quotedAgain = CartPricingEngine.price(new CartPricingInput(
                List.of(
                        new LineInput(1, "EXAM-A", 2, 100_000L, 2, List.of(auto)),
                        new LineInput(2, "BUNDLE-B", 4, 300_000L, 1, List.of())),
                new VoucherInput(voucher, Set.of(1, 2), null),
                Map.of(),
                10_000L));
        assertThat(quotedAgain.fingerprint()).isEqualTo(quoted.fingerprint());
    }
}
