package vn.unicom.thi360.commerce.pricing.cart.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Kết quả báo giá giỏ hàng")
public record CartQuote(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<CartQuoteLine> lines,
        @Schema(nullable = true)
        CartQuoteVoucher voucher,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        CartQuoteTotals totals,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        boolean purchasable,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String quoteFingerprint
) {
}
