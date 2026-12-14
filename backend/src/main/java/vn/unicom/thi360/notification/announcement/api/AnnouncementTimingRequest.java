package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;

@Schema(description = "Cấu hình thời điểm gửi thông báo")
public record AnnouncementTimingRequest(
        @Schema(description = "Chế độ gửi ngay hoặc hẹn giờ", requiredMode = Schema.RequiredMode.REQUIRED)
        TimingMode mode,
        @Schema(description = "Thời điểm hẹn gửi theo ISO-8601 UTC khi mode là SCHEDULED")
        Instant scheduledAt
) {
}
