package vn.unicom.thi360.commerce.refund.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@Schema(description = "Yêu cầu kèm lý do cho thao tác hủy hoặc khôi phục lượt trên yêu cầu trả lại")
public record LineReturnActionRequest(
        @NotBlank
        @Size(max = 1000)
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String reason
) {
}
