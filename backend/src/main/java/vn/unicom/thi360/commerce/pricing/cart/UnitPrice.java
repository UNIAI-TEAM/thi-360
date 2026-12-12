package vn.unicom.thi360.commerce.pricing.cart;

import java.util.UUID;

public record UnitPrice(
        int position,
        int ordinal,
        long listPriceVnd,
        UUID promotionId,
        long promotionDiscountVnd,
        long voucherDiscountVnd,
        long amountDueVnd
) {

    public UnitPrice {
        if (position < 1) {
            throw new IllegalArgumentException("position must be >= 1");
        }
        if (ordinal < 1) {
            throw new IllegalArgumentException("ordinal must be >= 1");
        }
        if (listPriceVnd < 0L || promotionDiscountVnd < 0L || voucherDiscountVnd < 0L || amountDueVnd < 0L) {
            throw new IllegalArgumentException("unit amounts must be >= 0");
        }
        if (amountDueVnd != listPriceVnd - promotionDiscountVnd - voucherDiscountVnd) {
            throw new IllegalArgumentException("amountDueVnd must equal listPriceVnd - promotionDiscountVnd - voucherDiscountVnd");
        }
    }
}
