package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Yêu cầu hủy lần gửi thông báo đang hẹn")
public record CancelAnnouncementRequest(
        @Schema(description = "Phiên bản hiện tại của lần gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        Integer version
) {
}
