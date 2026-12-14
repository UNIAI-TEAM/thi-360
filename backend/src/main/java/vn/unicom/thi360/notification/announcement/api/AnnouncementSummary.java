package vn.unicom.thi360.notification.announcement.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.UUID;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Tóm tắt một lần gửi thông báo trong danh sách")
public record AnnouncementSummary(
        @Schema(description = "Mã lần gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(description = "Tiêu đề thông báo", requiredMode = Schema.RequiredMode.REQUIRED)
        String title,
        @Schema(description = "Kiểu người nhận", requiredMode = Schema.RequiredMode.REQUIRED)
        AudienceType audienceType,
        @Schema(description = "Số người nhận (dự kiến nếu chưa chốt, thực tế nếu đã chốt)", requiredMode = Schema.RequiredMode.REQUIRED)
        int recipientCount,
        @Schema(description = "Cờ cho biết số người nhận đang là dự kiến", requiredMode = Schema.RequiredMode.REQUIRED)
        boolean recipientCountIsEstimate,
        @Schema(description = "Trạng thái lần gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementStatus status,
        @Schema(description = "Thời điểm hẹn gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        Instant scheduledAt,
        @Schema(description = "Thời điểm bắt đầu gửi")
        Instant startedAt,
        @Schema(description = "Tên người tạo lần gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        String createdByName
) {
}
