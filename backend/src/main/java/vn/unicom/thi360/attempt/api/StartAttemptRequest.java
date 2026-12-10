package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

@Schema(description = "Yêu cầu bắt đầu một lượt thi mới hoặc nối lại lượt đang mở (LT §5.2)")
public record StartAttemptRequest(
        @NotNull(message = "entitlementId là bắt buộc")
        @Schema(description = "Id quyền dùng bài thi", requiredMode = Schema.RequiredMode.REQUIRED)
        UUID entitlementId,
        @jakarta.validation.constraints.Size(max = 64) String preparationToken) {

    public StartAttemptRequest(UUID entitlementId) {
        this(entitlementId, null);
    }
}
