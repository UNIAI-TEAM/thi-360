package vn.unicom.thi360.commerce.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.OrderItemView;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.refund.api.LineReturnView;

@Schema(description = "Chi tiết một dòng sản phẩm trong đơn hàng quản trị")
public record AdminOrderLineView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int position,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) ProductType productType,
        UUID examId,
        UUID bundleId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String productName,
        Integer versionNo,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int quantity,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int attemptsPerUnit,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> benefits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<String> optionCodes,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<UnitGroupView> unitGroups,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int returnedUnits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long lineTotalVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<OrderItemView> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AdminOrderUnitView> units,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int maxReturnableUnits,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<LineReturnView> returns
) {
    public AdminOrderLineView {
        benefits = benefits == null ? Map.of() : Map.copyOf(benefits);
        optionCodes = optionCodes == null ? List.of() : List.copyOf(optionCodes);
        unitGroups = unitGroups == null ? List.of() : List.copyOf(unitGroups);
        items = items == null ? List.of() : List.copyOf(items);
        units = units == null ? List.of() : List.copyOf(units);
        returns = returns == null ? List.of() : List.copyOf(returns);
    }

    public record UnitGroupView(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) int count,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long listPriceVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long promotionDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long voucherDiscountVnd,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long amountDueVnd
    ) {
    }
}
