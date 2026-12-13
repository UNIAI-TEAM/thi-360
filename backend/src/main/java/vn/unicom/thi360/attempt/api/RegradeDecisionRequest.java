package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;

@Schema(name = "RegradeDecisionRequest")
public record RegradeDecisionRequest(
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Decision decision,
        @Schema(nullable = true) UUID regraderId,
        @Schema(nullable = true) String reason,
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) Long version) {

    @Schema(name = "RegradeDecision")
    public enum Decision {
        APPROVE,
        REJECT
    }
}
