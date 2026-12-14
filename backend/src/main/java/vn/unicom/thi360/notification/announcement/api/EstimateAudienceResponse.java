package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Kết quả ước tính số người nhận dự kiến")
public record EstimateAudienceResponse(
        @Schema(description = "Số người nhận dự kiến", requiredMode = Schema.RequiredMode.REQUIRED)
        int count
) {
}
