package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import java.util.UUID;

@Schema(name = "AssignGradingItemsResponse")
public record AssignGradingItemsResponse(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<AssignmentItemResult> results) {

    @Schema(name = "GradingAssignmentOutcome")
    public enum Outcome {
        ASSIGNED,
        UNASSIGNED,
        ESSAY_ALREADY_FINALIZED,
        GRADING_ITEM_NOT_FOUND
    }

    @Schema(name = "GradingAssignmentItemResult")
    public record AssignmentItemResult(
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID itemId,
            @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Outcome outcome) {}
}
