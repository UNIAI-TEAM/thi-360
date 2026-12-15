package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Schema(name = "SystemNotificationView")
public record SystemNotificationView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(
                requiredMode = Schema.RequiredMode.REQUIRED,
                allowableValues = {"ESSAY_GRADED", "ESSAY_REGRADED", "APPEAL_APPROVED", "APPEAL_REJECTED"})
        String kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
        Map<String, Object> payload,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant createdAt,
        @Schema(nullable = true) Instant readAt)
        implements StudentNotificationView {}
