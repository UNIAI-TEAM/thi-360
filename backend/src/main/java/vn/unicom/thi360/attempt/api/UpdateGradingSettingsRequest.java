package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@Schema(name = "UpdateGradingSettingsRequest")
public record UpdateGradingSettingsRequest(
        @NotNull
        @Min(1)
        @Max(30)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "30")
        Integer defaultWorkingDays,
        @NotNull
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Long version) {}
