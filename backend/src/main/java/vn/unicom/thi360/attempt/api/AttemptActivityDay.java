package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

public record AttemptActivityDay(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String day,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID examId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String kind,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long starts,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long submitted) {}
