package vn.unicom.thi360.commerce.refund.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@Schema(description = "Yêu cầu trả lại đơn vị theo dòng đơn")
public record CreateLineReturnRequest(
        @NotNull
        @Min(1)
        @Max(10)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED, minimum = "1", maximum = "10")
        Integer units,
        @NotBlank
        @Size(max = 1000)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String reason
) {
}
