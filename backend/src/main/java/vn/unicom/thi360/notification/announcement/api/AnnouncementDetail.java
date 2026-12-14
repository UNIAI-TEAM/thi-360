package vn.unicom.thi360.notification.announcement.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import vn.unicom.thi360.notification.announcement.domain.AnnouncementStatus;
import vn.unicom.thi360.notification.announcement.domain.AudienceType;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Chi tiết một lần gửi thông báo")
public record AnnouncementDetail(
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
        String createdByName,
        @Schema(description = "Nội dung thông báo", requiredMode = Schema.RequiredMode.REQUIRED)
        String body,
        @Schema(description = "Liên kết sản phẩm đã chụp lúc tạo hoặc sửa")
        AnnouncementProductView link,
        @Schema(description = "Sản phẩm lọc người mua hiện tại khi kiểu là BUYERS")
        AnnouncementProductView audienceProduct,
        @Schema(description = "Danh sách học viên đã chọn khi kiểu là SELECTED")
        List<StudentOptionView> selectedUsers,
        @Schema(description = "Cấu hình thời điểm gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementTimingView timing,
        @Schema(description = "Số thông báo chuông đã tạo", requiredMode = Schema.RequiredMode.REQUIRED)
        int notificationsCreated,
        @Schema(description = "Số liệu gửi thông báo đẩy", requiredMode = Schema.RequiredMode.REQUIRED)
        AnnouncementPushStatsView push,
        @Schema(description = "Phiên bản khóa lạc quan của lần gửi", requiredMode = Schema.RequiredMode.REQUIRED)
        int version
) {
}
