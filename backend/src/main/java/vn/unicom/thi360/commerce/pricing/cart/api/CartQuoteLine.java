package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import vn.unicom.thi360.commerce.order.domain.ProductType;

@Schema(description = "Chi tiết báo giá của một dòng sản phẩm trong giỏ hàng")
public record CartQuoteLine(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int position,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(nullable = true)
        ProductType productType,
        @Schema(nullable = true)
        String productName,
        @Schema(nullable = true)
        Integer versionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int quantity,
        @Schema(nullable = true)
        Integer attemptsPerUnit,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Status status,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<CartQuoteUnit> units,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<CartQuoteGroup> groups,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long lineTotalVnd
) {
    public enum Status {
        AVAILABLE,
        UNAVAILABLE
    }
}
