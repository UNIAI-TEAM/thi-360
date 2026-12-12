package vn.unicom.thi360.commerce.refund.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(description = "Báo giá trả lại đơn vị cho một dòng đơn")
public record LineReturnQuote(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        int maxUnits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<Integer> ordinals,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long amountVnd,
        @Schema(nullable = true)
        String blockedBy
) {
}
