package vn.unicom.thi360.commerce.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record OrderReceiptDay(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String day,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID productId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productType,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long orders,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountVnd,
        Long dayOrders) {

    public OrderReceiptDay(
            String day,
            UUID productId,
            String productName,
            String productType,
            long orders,
            long amountVnd) {
        this(day, productId, productName, productType, orders, amountVnd, null);
    }
}
