package vn.unicom.thi360.notification.announcement.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import vn.unicom.thi360.notification.announcement.domain.TimingMode;

@Schema(description = "Thông tin thời điểm gửi của lần thông báo")
public record AnnouncementTimingView(
        @Schema(description = "Chế độ gửi ngay hoặc hẹn giờ", requiredMode = Schema.RequiredMode.REQUIRED)
        TimingMode mode,
        @Schema(description = "Thời điểm dự kiến gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant scheduledAt
) {
}
