package vn.unicom.thi360.commerce.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import vn.unicom.thi360.commerce.refund.api.LineReturnView;

@Schema(description = "Chi tiết một đơn vị mua thuộc dòng đơn hàng quản trị")
public record AdminOrderUnitView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int ordinal,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long listPriceVnd,
        UUID promotionId,
        String promotionName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long promotionDiscountVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long voucherDiscountVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountDueVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long balanceVnd,
        LineReturnView.State returnState
) {
}
