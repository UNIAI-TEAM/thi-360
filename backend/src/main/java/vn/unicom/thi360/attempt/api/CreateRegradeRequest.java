package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

@Schema(name = "CreateRegradeRequest")
public record CreateRegradeRequest(
        @NotNull @Schema(requiredMode = Schema.RequiredMode.REQUIRED) UUID attemptId,
        @NotEmpty @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull UUID> itemIds,
        @NotBlank
        @Size(min = 10, max = 1000)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 10, maxLength = 1000)
        String reason) {}
