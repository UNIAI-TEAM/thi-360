package vn.unicom.thi360.commerce.pricing;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.pricing.cart.CartPricing;
import vn.unicom.thi360.commerce.pricing.cart.UnitPrice;
import vn.unicom.thi360.commerce.pricing.cart.VoucherOutcome;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteLine;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteVoucher.VoucherState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.storefront.infrastructure.StorefrontProductRepository.StoredProduct;
import vn.unicom.thi360.shared.api.BusinessRuleException;

/**
 * The one place that turns list prices into the prices a student pays: display pricing ({@link #priceOf},
 * {@link #priceOfAll}) and multi-line cart pricing with voucher validation, per-user auto budgets, and preview
 * context ({@link #quoteCart}).
 */
public interface PriceCalculator {

    PriceResult priceOf(PricedProduct product);

    Map<UUID, PriceResult> priceOfAll(List<PricedProduct> products);

    CartPricingResult quoteCart(CartQuoteCommand command);

    record PricedProduct(UUID examId, UUID bundleId, UUID examKindItemId, long listPriceVnd) {

        public PricedProduct(UUID examId, UUID examKindItemId, long listPriceVnd) {
            this(examId, null, examKindItemId, listPriceVnd);
        }

        public static PricedProduct forBundle(UUID bundleId, UUID examKindItemId, long listPriceVnd) {
            return new PricedProduct(null, bundleId, examKindItemId, listPriceVnd);
        }

        public UUID productKey() {
            return examId != null ? examId : bundleId;
        }
    }

    record PriceResult(long listPrice, long price, AppliedPromotion promotion) {
    }

    record AppliedPromotion(String name, Instant endsAt) {
    }

    enum DiscountApplied {
        NONE,
        PROMOTION_ONLY,
        VOUCHER_ONLY,
        COMBINED
    }

    record PreviewTarget(UUID promotionId) {
        public PreviewTarget {
            Objects.requireNonNull(promotionId, "promotionId must not be null");
        }
    }

    record CartQuoteCommand(
            UUID userId,
            List<CartLineRequest> lines,
            String voucherCode,
            UUID excludedPendingOrderId,
            PreviewTarget preview,
            Instant now
    ) {
        public CartQuoteCommand {
            lines = lines == null ? List.of() : List.copyOf(lines);
        }
    }

    record LineMeta(
            int position,
            String code,
            CartQuoteLine.Status status,
            ProductType productType,
            UUID examId,
            UUID bundleId,
            UUID examKindItemId,
            String productName,
            Integer versionNo,
            int quantity,
            Integer attemptsPerUnit,
            long listPriceVnd,
            StoredProduct product
    ) {
        public static LineMeta available(int position, StoredProduct stored, int quantity) {
            return new LineMeta(
                    position,
                    stored.code(),
                    CartQuoteLine.Status.AVAILABLE,
                    stored.productType(),
                    stored.examId(),
                    stored.bundleId(),
                    stored.examKindItemId(),
                    stored.name(),
                    stored.versionNo(),
                    quantity,
                    stored.attemptsGranted(),
                    stored.listPriceVnd(),
                    stored);
        }

        public static LineMeta unavailable(int position, String requestedCode, StoredProduct stored, int quantity) {
            if (stored != null) {
                return new LineMeta(
                        position,
                        stored.code(),
                        CartQuoteLine.Status.UNAVAILABLE,
                        stored.productType(),
                        stored.examId(),
                        stored.bundleId(),
                        stored.examKindItemId(),
                        stored.name(),
                        stored.versionNo(),
                        quantity,
                        stored.attemptsGranted(),
                        0L,
                        stored);
            }
            return new LineMeta(
                    position,
                    requestedCode,
                    CartQuoteLine.Status.UNAVAILABLE,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    quantity,
                    null,
                    0L,
                    null);
        }

        public boolean isAvailable() {
            return status == CartQuoteLine.Status.AVAILABLE;
        }

        public PricedProduct toPricedProduct() {
            return new PricedProduct(examId, bundleId, examKindItemId, listPriceVnd);
        }
    }

    record AutoPromotionMeta(
            UUID id,
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Instant endsAt
    ) {
    }

    record AppliedAutoPromotion(
            UUID id,
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            Instant endsAt,
            long discountVnd
    ) {
    }

    record AppliedVoucher(
            UUID id,
            String code,
            String name,
            DiscountType discountType,
            long discountValue,
            Long maxDiscountVnd,
            boolean combinable,
            long discountVnd
    ) {
    }

    record CartPricingResult(
            CartPricing pricing,
            List<LineMeta> lines,
            List<String> unavailableCodes,
            VoucherState voucherState,
            String voucherCode,
            Map<UUID, AutoPromotionMeta> autoPromotions,
            AppliedVoucher appliedVoucher
    ) {
        public CartPricingResult {
            Objects.requireNonNull(pricing, "pricing must not be null");
            lines = lines == null ? List.of() : List.copyOf(lines);
            unavailableCodes = unavailableCodes == null ? List.of() : List.copyOf(unavailableCodes);
            autoPromotions = autoPromotions == null ? Map.of() : Map.copyOf(autoPromotions);
        }

        public Long shortfallVnd() {
            return pricing.voucher() instanceof VoucherOutcome.MinSubtotal minSubtotal
                    ? minSubtotal.shortfallVnd()
                    : null;
        }

        public boolean hasVoucherError() {
            return voucherState != null
                    && voucherState != VoucherState.APPLIED
                    && voucherState != VoucherState.NOT_BETTER;
        }

        public void throwIfVoucherError() {
            if (hasVoucherError()) {
                throw new BusinessRuleException("VOUCHER_" + voucherState.name());
            }
        }

        public DiscountApplied discountApplied() {
            boolean hasPromo = pricing.promotionVnd() > 0L;
            boolean hasVoucher = pricing.voucherVnd() > 0L;
            if (hasPromo && hasVoucher) {
                return DiscountApplied.COMBINED;
            }
            if (hasPromo) {
                return DiscountApplied.PROMOTION_ONLY;
            }
            if (hasVoucher) {
                return DiscountApplied.VOUCHER_ONLY;
            }
            return DiscountApplied.NONE;
        }

        public AppliedAutoPromotion singleAppliedAuto() {
            for (UnitPrice unit : pricing.units()) {
                if (unit.promotionId() != null) {
                    AutoPromotionMeta meta = autoPromotions.get(unit.promotionId());
                    if (meta == null) {
                        return null;
                    }
                    return new AppliedAutoPromotion(
                            meta.id(),
                            meta.name(),
                            meta.discountType(),
                            meta.discountValue(),
                            meta.maxDiscountVnd(),
                            meta.endsAt(),
                            pricing.promotionVnd());
                }
            }
            return null;
        }

        public boolean voucherNotBetter() {
            return voucherState == VoucherState.NOT_BETTER;
        }
    }
}
