package vn.unicom.thi360.attempt.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;

@Schema(name = "SubmitAppealRequest")
public record SubmitAppealRequest(
        @NotEmpty @Schema(requiredMode = Schema.RequiredMode.REQUIRED) List<@NotNull UUID> itemIds,
        @NotBlank
        @Size(min = 20, max = 1000)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minLength = 20, maxLength = 1000)
        String reason) {}
