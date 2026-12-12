package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(description = "Nhóm đơn vị có cùng mức giá sau khuyến mãi tự động")
public record CartQuoteGroup(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int count,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long listPriceVnd,
        @Schema(nullable = true)
        UUID promotionId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long priceAfterPromotionVnd
) {
}
