package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(name = "AssignGradingItemsRequest")
public record AssignGradingItemsRequest(
        @NotEmpty
        @Size(min = 1, max = 100)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<@NotNull UUID> itemIds,
        @Schema(nullable = true) UUID assigneeId,
        @Schema(nullable = true) Instant dueAt) {}
