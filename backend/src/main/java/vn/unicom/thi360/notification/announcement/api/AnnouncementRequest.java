package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Yêu cầu tạo lần gửi thông báo")
public record AnnouncementRequest(
        @Schema(description = "Tiêu đề thông báo (1-80 ký tự Unicode)", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "Nội dung thông báo (1-500 ký tự Unicode)", requiredMode = Schema.RequiredMode.REQUIRED)
        String body,
        @Schema(description = "Liên kết sản phẩm tùy chọn")
        AnnouncementProductRef link,
        @Schema(description = "Cấu hình người nhận", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementAudienceRequest audience,
        @Schema(description = "Cấu hình thời điểm gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementTimingRequest timing
) {
}
