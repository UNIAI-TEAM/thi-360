package vn.unicom.thi360.commerce.fulfillment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.fulfillment.application.FulfillmentService;
import vn.unicom.thi360.commerce.order.domain.OrderHistory;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderItemRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;

/** Đơn đã thu nhưng khoản thu chưa đối soát xong: không cấp quyền và phải vào hàng chờ admin. */
class FulfillmentUnreconciledPaymentTest {
    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00Z");

    private final PurchaseOrderRepository orders = mock(PurchaseOrderRepository.class);
    private final OrderHistoryRepository history = mock(OrderHistoryRepository.class);
    private final EntitlementGrantService grants = mock(EntitlementGrantService.class);
    private final RefundProgressStub refunds = new RefundProgressStub();
    private final AuditRecorder audit = mock(AuditRecorder.class);
    private final FulfillmentService service = new FulfillmentService(orders,
            mock(PurchaseOrderLineRepository.class), mock(PurchaseOrderItemRepository.class), history, grants,
            mock(vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.class), refunds,
            userId -> false, mock(vn.unicom.thi360.identity.spi.UserDirectory.class),
            mock(vn.unicom.thi360.shared.mail.MailQueue.class), audit,
            mock(PlatformTransactionManager.class), Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void unreconciledPaymentFlagsTheOrderOnceAndGrantsNothing() {
        PurchaseOrder order = paidOrder();
        when(history.findByOrderIdOrderByAtAsc(order.getId())).thenReturn(List.of());

        assertThat(service.fulfillLockedPaidOrder(order, "SYSTEM", "FULFILLED")).isFalse();

        verify(order).flagNeedsReview(eq("PAYMENT_NOT_RECONCILED"), eq(NOW));
        var saved = ArgumentCaptor.forClass(OrderHistory.class);
        verify(history).save(saved.capture());
        assertThat(saved.getValue().getReason()).isEqualTo("FULFILLMENT_SKIPPED_PAYMENT_NOT_RECONCILED");
        var event = ArgumentCaptor.forClass(AuditEvent.class);
        verify(audit).record(event.capture());
        assertThat(event.getValue().action()).isEqualTo("ORDER_FULFILLMENT_SKIPPED_PAYMENT_NOT_RECONCILED");
        verify(grants, never()).grantForOrder(any());
    }

    @Test
    void retriesDoNotRepeatTheReviewRecord() {
        PurchaseOrder order = paidOrder();
        OrderHistory logged = mock(OrderHistory.class);
        when(logged.getReason()).thenReturn("FULFILLMENT_SKIPPED_PAYMENT_NOT_RECONCILED");
        when(history.findByOrderIdOrderByAtAsc(order.getId())).thenReturn(List.of(logged));

        assertThat(service.fulfillLockedPaidOrder(order, "SYSTEM", "FULFILLED")).isFalse();

        verify(order, never()).flagNeedsReview(any(), any());
        verify(history, never()).save(any());
        verify(audit, never()).record(any());
    }

    private static PurchaseOrder paidOrder() {
        PurchaseOrder order = mock(PurchaseOrder.class);
        when(order.getId()).thenReturn(UUID.randomUUID());
        when(order.getCode()).thenReturn("ORD-UNRECONCILED");
        when(order.getUserId()).thenReturn(UUID.randomUUID());
        when(order.getState()).thenReturn(OrderState.PAID);
        when(order.getPaymentMethod()).thenReturn(PaymentMethod.VNPAY);
        return order;
    }

    /** Khoản thu thành công duy nhất đang chờ đối soát, chưa có lệnh hoàn. */
    private static final class RefundProgressStub implements vn.unicom.thi360.commerce.fulfillment.application.RefundProgress {
        @Override public Optional<UUID> reconciledPrincipal(UUID orderId) { return Optional.empty(); }
        @Override public boolean isFullyRefunded(UUID orderId) { return false; }
        @Override public boolean hasNonRejectedRefund(UUID orderId) { return false; }
    }
}
