package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Một dòng sản phẩm trong yêu cầu giỏ hàng")
public record CartLineRequest(
        @Schema(description = "Mã sản phẩm", requiredMode = Schema.RequiredMode.REQUIRED, maxLength = 100)
        String code,
        @Schema(description = "Số lượng (1–10)", requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "10")
        int quantity
) {
}
