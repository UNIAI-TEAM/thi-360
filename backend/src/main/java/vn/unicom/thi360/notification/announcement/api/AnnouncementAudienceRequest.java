package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;

@Schema(description = "Cấu hình nhóm người nhận thông báo")
public record AnnouncementAudienceRequest(
        @Schema(description = "Kiểu người nhận", requiredMode = Schema.RequiredMode.REQUIRED)
        AudienceType type,
        @Schema(description = "Sản phẩm lọc khi kiểu là BUYERS")
        AnnouncementProductRef product,
        @Schema(description = "Danh sách mã tài khoản khi kiểu là SELECTED")
        List<UUID> userIds
) {
}
