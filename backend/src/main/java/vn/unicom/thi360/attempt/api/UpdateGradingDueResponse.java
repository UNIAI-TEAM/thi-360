package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

@Schema(name = "UpdateGradingDueResponse")
public record UpdateGradingDueResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant dueAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean overdue,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version) {}
