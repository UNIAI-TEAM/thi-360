package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Trạng thái và số giảm của mã giảm giá trong báo giá giỏ hàng")
public record CartQuoteVoucher(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        VoucherState state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long discountVnd,
        @Schema(nullable = true)
        Long shortfallVnd
) {
    public enum VoucherState {
        APPLIED,
        NOT_BETTER,
        INVALID,
        EXPIRED,
        EXHAUSTED,
        USER_LIMIT,
        NOT_APPLICABLE,
        NOT_ELIGIBLE,
        MIN_SUBTOTAL
    }
}
