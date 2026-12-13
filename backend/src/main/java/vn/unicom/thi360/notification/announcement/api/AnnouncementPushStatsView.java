package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Số liệu gửi thông báo đẩy của lần gửi")
public record AnnouncementPushStatsView(
        @Schema(description = "Số việc push đã được nhà cung cấp chấp nhận", requiredMode = Schema.RequiredMode.REQUIRED)
        int accepted,
        @Schema(description = "Số việc push đang chờ gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        int pending,
        @Schema(description = "Số việc push thất bại cuối", requiredMode = Schema.RequiredMode.REQUIRED)
        int failed,
        @Schema(description = "Số người nhận đã tạo chuông nhưng không có thiết bị push", requiredMode = Schema.RequiredMode.REQUIRED)
        int recipientsWithoutDevice
) {
}
