package vn.unicom.thi360.commerce.fulfillment.application;

import java.util.UUID;

/**
 * Cổng kiểm tra đơn hàng có yêu cầu hoàn tiền chưa bị từ chối trước khi cấp quyền (BS / TM 8.5).
 */
public interface RefundProgress {

    boolean hasNonRejectedRefund(UUID orderId);

    boolean isFullyRefunded(UUID orderId);

    /** Actual principal payment witnessed under the same locks used to decide fulfillment. */
    java.util.Optional<UUID> reconciledPrincipal(UUID orderId);
}
