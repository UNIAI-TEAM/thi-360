package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import vn.unicom.thi360.commerce.spi.SaleProduct;

@Schema(description = "Thông tin sản phẩm gắn với thông báo hoặc ô chọn")
public record AnnouncementProductView(
        @Schema(description = "Loại sản phẩm", requiredMode = Schema.RequiredMode.REQUIRED)
        SaleProduct.Type type,
        @Schema(description = "Mã máy của đề thi hoặc bộ đề", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID productId,
        @Schema(description = "Mã sản phẩm", requiredMode = Schema.RequiredMode.REQUIRED)
        String code,
        @Schema(description = "Tên sản phẩm", requiredMode = Schema.RequiredMode.REQUIRED)
        String name
) {
}
