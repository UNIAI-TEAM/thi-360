package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Yêu cầu ước tính số người nhận dự kiến")
public record EstimateAudienceRequest(
        @Schema(description = "Cấu hình người nhận", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementAudienceRequest audience
) {
}
