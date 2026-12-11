package vn.unicom.thi360.exam.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "ExamAiEssayDraftResponse")
public record ExamAiEssayDraftResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) boolean enabled) {}
