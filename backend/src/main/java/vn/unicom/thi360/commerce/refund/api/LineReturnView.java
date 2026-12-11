package vn.unicom.thi360.commerce.refund.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Schema(description = "Thông tin yêu cầu trả lại đơn vị theo dòng đơn")
public record LineReturnView(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID id,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        UUID lineId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        List<Integer> ordinals,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        long amountVnd,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        State state,
        @Schema(nullable = true)
        UUID decisionId,
        @Schema(nullable = true)
        UUID refundId,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED)
        Instant createdAt,
        @Schema(nullable = true)
        Instant attemptsRestoredAt
) {
    public enum State {
        PROCESSING,
        WAITING_MANUAL,
        COMPLETED,
        CANCELLED,
        REVERSED
    }
}
