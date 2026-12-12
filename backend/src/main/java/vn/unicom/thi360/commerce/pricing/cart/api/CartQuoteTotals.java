package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Tổng giá niêm yết, giảm giá và số tiền phải trả của giỏ hàng")
public record CartQuoteTotals(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long listVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long promotionVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long voucherVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long amountDueVnd
) {
}
