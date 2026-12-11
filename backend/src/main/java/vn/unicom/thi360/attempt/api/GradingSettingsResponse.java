package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "GradingSettingsResponse")
public record GradingSettingsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "30")
        int defaultWorkingDays,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long version) {}
