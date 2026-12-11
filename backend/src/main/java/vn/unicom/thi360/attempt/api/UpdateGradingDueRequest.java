package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

@Schema(name = "UpdateGradingDueRequest")
public record UpdateGradingDueRequest(
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant dueAt,
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long version) {}
