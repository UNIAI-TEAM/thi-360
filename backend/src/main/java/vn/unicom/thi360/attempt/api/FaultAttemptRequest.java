package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.UUID;

@Schema(name = "FaultAttemptRequest", description = "Yêu cầu đánh dấu lượt thi bị lỗi hệ thống (LT §12, F20)")
public record FaultAttemptRequest(
        @NotBlank(message = "{validation.attempt.admin.reason.notBlank}")
        @Size(max = 1000, message = "{validation.attempt.admin.reason.size}")
        String reason,
        @Schema(description = "ID sự kiện máy chủ xác minh sự cố trên chính lượt thi") UUID evidenceId) {}
