package vn.unicom.thi360.commerce.admin.api;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;

/** Số lượng đơn theo từng loại cảnh báo của dải "Cần xử lý" (TM 9.1, BS §14). */
public record OrderAttentionSummary(
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long lateSuccessPending,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long paidUnfulfilled,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long paymentUnknownOver24h,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long duplicateUnrefunded,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long needsReview,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long refundUnknown,
        @Schema(requiredMode = Schema.RequiredMode.REQUIRED) long totalAttentionOrders,
        @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED) OldestWaitingSince oldestWaitingSince
) {
    /** Earliest persisted event that starts each operational wait; omitted for an empty bucket. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record OldestWaitingSince(Instant paidUnfulfilled, Instant paymentUnknownOver24h,
            Instant duplicateUnrefunded, Instant refundUnknown, Instant lateSuccessPending) {}
}
