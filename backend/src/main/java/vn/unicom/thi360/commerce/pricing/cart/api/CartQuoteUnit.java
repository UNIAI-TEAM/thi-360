package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(description = "Giá và phân bổ giảm giá của từng đơn vị trong dòng giỏ hàng")
public record CartQuoteUnit(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int ordinal,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long listPriceVnd,
        @Schema(nullable = true)
        AppliedPromotion promotion,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long voucherShareVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long amountDueVnd
) {
    @Schema(name = "CartQuoteUnitPromotion", description = "Khuyến mãi tự động đã áp cho đơn vị")
    public record AppliedPromotion(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            UUID id,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            String name,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
            long discountVnd
    ) {
    }
}
