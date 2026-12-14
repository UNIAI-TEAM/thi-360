package vn.unicom.thi360.notification.announcement.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Tài khoản học viên trong danh sách chọn hoặc đã chọn")
public record StudentOptionView(
        @Schema(description = "Mã tài khoản học viên", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID userId,
        @Schema(description = "Họ tên học viên", requiredMode = Schema.RequiredMode.REQUIRED)
        String fullName,
        @Schema(description = "Email học viên")
        String email
) {
}
