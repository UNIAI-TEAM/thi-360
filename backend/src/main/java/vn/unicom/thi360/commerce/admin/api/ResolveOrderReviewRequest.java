package vn.unicom.thi360.commerce.admin.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Yêu cầu xác nhận đã xử lý xong và bỏ cờ cần rà soát trên đơn hàng (UNI-3216). */
public record ResolveOrderReviewRequest(
        @NotBlank(message = "{validation.order.reviewResolve.reason.notBlank}")
        @Size(max = 1000, message = "{validation.order.reviewResolve.reason.size}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String reason,

        @NotBlank(message = "{validation.order.reviewResolve.evidenceRef.notBlank}")
        @Size(max = 200, message = "{validation.order.reviewResolve.evidenceRef.size}")
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        String evidenceRef
) {
}
