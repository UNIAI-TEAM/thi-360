package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Yêu cầu báo giá giỏ hàng kèm mã giảm giá tùy chọn")
public record CartQuoteRequest(
        @Schema(description = "Danh sách dòng sản phẩm (1–20 dòng)", requiredMode = Schema.RequiredMode.REQUIRED)
        @ArraySchema(minItems = 1, maxItems = 20)
        List<CartLineRequest> lines,
        @Schema(description = "Mã giảm giá tùy chọn", nullable = true, maxLength = 100)
        String voucherCode
) {
}
