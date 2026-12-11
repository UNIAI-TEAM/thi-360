package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

@Schema(name = "UpdateExamAiEssayDraftRequest")
public record UpdateExamAiEssayDraftRequest(
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Boolean enabled) {}
