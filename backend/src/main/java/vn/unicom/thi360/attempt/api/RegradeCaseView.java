package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(name = "RegradeCaseView")
public record RegradeCaseView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String attemptCode,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String examName,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<RegradeCaseItemView> items,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) GradingAssigneeRef requester,
        String reason,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Instant submittedAt,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) String state,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long version) {

    @Schema(name = "RegradeCaseItemView")
    public record RegradeCaseItemView(
            UUID itemId,
            Integer number,
            BigDecimal points) {}
}
