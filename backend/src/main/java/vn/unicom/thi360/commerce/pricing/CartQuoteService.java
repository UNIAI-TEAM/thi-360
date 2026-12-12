package vn.unicom.thi360.commerce.pricing;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.AutoPromotionMeta;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartPricingResult;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.CartQuoteCommand;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.LineMeta;
import vn.unicom.thi360.commerce.pricing.cart.CartPricing;
import vn.unicom.thi360.commerce.pricing.cart.UnitPrice;
import vn.unicom.thi360.commerce.pricing.cart.api.CartLineRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuote;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteGroup;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteLine;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteRequest;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteTotals;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteUnit;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteVoucher;
import vn.unicom.thi360.commerce.pricing.cart.api.CartQuoteVoucher.VoucherState;
import vn.unicom.thi360.commerce.storefront.domain.StorefrontSearchText;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;

@Service
@Transactional(readOnly = true)
public class CartQuoteService {

    public static final String CART_INVALID = "CART_INVALID";
    public static final int MIN_LINES = 1;
    public static final int MAX_LINES = 20;
    public static final int MIN_QUANTITY = 1;
    public static final int MAX_QUANTITY = 10;
    private static final int MAX_CODE_LENGTH = 100;

    private final PriceCalculator priceCalculator;
    private final PendingPaymentOrderLookup pendingPaymentOrderLookup;
    private final VoucherQuoteRateLimiter voucherQuoteRateLimiter;

    @Autowired
    public CartQuoteService(
            PriceCalculator priceCalculator,
            PendingPaymentOrderLookup pendingPaymentOrderLookup,
            VoucherQuoteRateLimiter voucherQuoteRateLimiter) {
        this.priceCalculator = Objects.requireNonNull(priceCalculator);
        this.pendingPaymentOrderLookup = Objects.requireNonNull(pendingPaymentOrderLookup);
        this.voucherQuoteRateLimiter = voucherQuoteRateLimiter;
    }

    public CartQuote quote(UUID userId, CartQuoteRequest request) {
        Objects.requireNonNull(userId, "userId must not be null");
        validateRequest(request);

        String voucherCode = StringUtils.hasText(request.voucherCode()) ? request.voucherCode().trim() : null;
        if (voucherCode != null && voucherQuoteRateLimiter != null) {
            voucherQuoteRateLimiter.checkAndConsume(userId);
        }

        UUID pendingOrderId = pendingPaymentOrderLookup.findPendingPaymentOrderId(userId).orElse(null);
        CartPricingResult result = priceCalculator.quoteCart(new CartQuoteCommand(
                userId,
                request.lines(),
                voucherCode,
                pendingOrderId,
                null,
                null));
        return toCartQuote(result);
    }

    public static void validateCartLines(List<CartLineRequest> lines) {
        if (lines == null || lines.size() < MIN_LINES || lines.size() > MAX_LINES) {
            throw new ValidationException(
                    CART_INVALID,
                    null,
                    List.of(new FieldError("lines", CART_INVALID, "Cart must contain between 1 and 20 lines")));
        }
        List<FieldError> errors = new ArrayList<>();
        Set<String> seenNormalizedCodes = new HashSet<>(lines.size());
        for (int i = 0; i < lines.size(); i++) {
            CartLineRequest line = lines.get(i);
            String prefix = "lines[" + i + "]";
            if (line == null) {
                errors.add(new FieldError(prefix, CART_INVALID, "Cart line must not be null"));
                continue;
            }
            if (line.code() == null || line.code().isBlank() || line.code().trim().length() > MAX_CODE_LENGTH) {
                errors.add(new FieldError(prefix + ".code", CART_INVALID, "Invalid product code"));
            } else {
                String normalized = StorefrontSearchText.normalize(line.code());
                if (normalized.isEmpty() || !seenNormalizedCodes.add(normalized)) {
                    errors.add(new FieldError(prefix + ".code", CART_INVALID, "Duplicate product code"));
                }
            }
            if (line.quantity() < MIN_QUANTITY || line.quantity() > MAX_QUANTITY) {
                errors.add(new FieldError(prefix + ".quantity", CART_INVALID, "Quantity must be between 1 and 10"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ValidationException(CART_INVALID, null, errors);
        }
    }

    public static CartQuote toCartQuote(CartPricingResult result) {
        CartPricing pricing = result.pricing();
        Map<Integer, List<UnitPrice>> unitsByPosition = new LinkedHashMap<>();
        for (UnitPrice unit : pricing.units()) {
            unitsByPosition.computeIfAbsent(unit.position(), ignored -> new ArrayList<>()).add(unit);
        }

        List<CartQuoteLine> quoteLines = new ArrayList<>(result.lines().size());
        for (LineMeta line : result.lines()) {
            if (!line.isAvailable()) {
                quoteLines.add(new CartQuoteLine(
                        line.position(),
                        line.code(),
                        line.productType(),
                        line.productName(),
                        line.versionNo(),
                        line.quantity(),
                        line.attemptsPerUnit(),
                        CartQuoteLine.Status.UNAVAILABLE,
                        List.of(),
                        List.of(),
                        0L));
                continue;
            }

            List<UnitPrice> rawUnits = unitsByPosition.getOrDefault(line.position(), List.of());
            List<CartQuoteUnit> quoteUnits = new ArrayList<>(rawUnits.size());
            Map<GroupKey, Integer> groupCounts = new LinkedHashMap<>();
            long lineTotalVnd = 0L;

            for (UnitPrice unit : rawUnits) {
                CartQuoteUnit.AppliedPromotion appliedPromo = null;
                if (unit.promotionId() != null) {
                    AutoPromotionMeta meta = result.autoPromotions().get(unit.promotionId());
                    String promoName = meta != null ? meta.name() : "";
                    appliedPromo = new CartQuoteUnit.AppliedPromotion(
                            unit.promotionId(), promoName, unit.promotionDiscountVnd());
                }
                quoteUnits.add(new CartQuoteUnit(
                        unit.ordinal(),
                        unit.listPriceVnd(),
                        appliedPromo,
                        unit.voucherDiscountVnd(),
                        unit.amountDueVnd()));
                long priceAfterPromotion = unit.listPriceVnd() - unit.promotionDiscountVnd();
                groupCounts.merge(
                        new GroupKey(unit.listPriceVnd(), unit.promotionId(), priceAfterPromotion),
                        1,
                        Integer::sum);
                lineTotalVnd += unit.amountDueVnd();
            }

            List<CartQuoteGroup> groups = new ArrayList<>(groupCounts.size());
            for (Map.Entry<GroupKey, Integer> entry : groupCounts.entrySet()) {
                GroupKey key = entry.getKey();
                groups.add(new CartQuoteGroup(
                        entry.getValue(), key.listPriceVnd(), key.promotionId(), key.priceAfterPromotionVnd()));
            }

            quoteLines.add(new CartQuoteLine(
                    line.position(),
                    line.code(),
                    line.productType(),
                    line.productName(),
                    line.versionNo(),
                    line.quantity(),
                    line.attemptsPerUnit(),
                    CartQuoteLine.Status.AVAILABLE,
                    quoteUnits,
                    groups,
                    lineTotalVnd));
        }

        CartQuoteVoucher voucher = null;
        if (result.voucherState() != null) {
            long discountVnd = result.voucherState() == VoucherState.APPLIED ? pricing.voucherVnd() : 0L;
            voucher = new CartQuoteVoucher(
                    result.voucherCode(),
                    result.voucherState(),
                    discountVnd,
                    result.shortfallVnd());
        }

        CartQuoteTotals totals = new CartQuoteTotals(
                pricing.listVnd(),
                pricing.promotionVnd(),
                pricing.voucherVnd(),
                pricing.amountDueVnd());

        return new CartQuote(
                quoteLines,
                voucher,
                totals,
                result.unavailableCodes().isEmpty(),
                pricing.fingerprint());
    }

    private static void validateRequest(CartQuoteRequest request) {
        if (request == null) {
            throw new ValidationException(
                    CART_INVALID,
                    null,
                    List.of(new FieldError("lines", CART_INVALID, "Cart request must not be null")));
        }
        validateCartLines(request.lines());
        if (request.voucherCode() != null && request.voucherCode().trim().length() > MAX_CODE_LENGTH) {
            throw new ValidationException(
                    CART_INVALID,
                    null,
                    List.of(new FieldError("voucherCode", CART_INVALID, "Voucher code is too long")));
        }
    }

    private record GroupKey(long listPriceVnd, UUID promotionId, long priceAfterPromotionVnd) {
    }
}
