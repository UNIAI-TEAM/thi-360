package vn.unicom.thi360.ai.api;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "EssayAiDraftRunResponse")
public record EssayAiDraftRunResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String state) {}
