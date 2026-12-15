package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;
import vn.unicom.thi360.commerce.spi.SaleProduct;

@Schema(description = "Tham chiếu sản phẩm theo loại và mã máy")
public record AnnouncementProductRef(
        @Schema(description = "Loại sản phẩm", requiredMode = Schema.RequiredMode.REQUIRED)
        SaleProduct.Type type,
        @Schema(description = "Mã máy của đề thi hoặc bộ đề", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID productId
) {
}
