package vn.unicom.thi360.commerce.admin.application;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse;
import vn.unicom.thi360.commerce.admin.api.ResolveOrderReviewRequest;
import vn.unicom.thi360.commerce.order.domain.OrderHistory;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;

/**
 * Tắt cờ cần rà soát ({@code needs_review}) trên đơn hàng sau khi vận hành đã kiểm tra xong (UNI-3216).
 */
@Service
public class OrderReviewResolveService {

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final OrderHistoryRepository orderHistoryRepository;
    private final AdminOrderQueryService queryService;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final TransactionTemplate txTemplate;
    private final Clock clock;
    private final RealtimePublisher realtimePublisher;

    public OrderReviewResolveService(
            PurchaseOrderRepository purchaseOrderRepository,
            OrderHistoryRepository orderHistoryRepository,
            AdminOrderQueryService queryService,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            PlatformTransactionManager transactionManager,
            Clock clock,
            RealtimePublisher realtimePublisher) {
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.orderHistoryRepository = Objects.requireNonNull(orderHistoryRepository);
        this.queryService = Objects.requireNonNull(queryService);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        this.txTemplate = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher);
    }

    public AdminOrderDetailResponse resolveReview(String orderCode, ResolveOrderReviewRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        String normalizedCode = normalizeCode(orderCode);
        String trimmedReason = request.reason().trim();
        String trimmedEvidence = request.evidenceRef().trim();

        String resolvedCode = txTemplate.execute(status -> {
            PurchaseOrder order = purchaseOrderRepository.lockByCode(normalizedCode)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
            if (!order.isNeedsReview()) {
                throw new ConflictException("ORDER_REVIEW_NOT_FLAGGED");
            }

            String previousReviewReason = order.getReviewReason();
            Instant now = clock.instant();
            order.clearNeedsReview(now);
            purchaseOrderRepository.save(order);
            realtimePublisher.afterCommit(new Signal(
                    Topic.ORDER_STATUS,
                    order.getCode(),
                    new Audience.Owner(order.getUserId(), Realm.APP, null)));
            realtimePublisher.afterCommit(new Signal(
                    Topic.OPS_QUEUES,
                    null,
                    new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));

            String historyReason = previousReviewReason != null && !previousReviewReason.isBlank()
                    ? "ORDER_REVIEW_RESOLVED:" + previousReviewReason + ":" + trimmedEvidence
                    : "ORDER_REVIEW_RESOLVED:" + trimmedEvidence;
            orderHistoryRepository.save(new OrderHistory(
                    Ids.newId(),
                    order.getId(),
                    order.getState(),
                    order.getState(),
                    actor.username(),
                    historyReason,
                    now));

            Map<String, Object> before = new LinkedHashMap<>();
            before.put("needsReview", true);
            if (previousReviewReason != null) {
                before.put("reviewReason", previousReviewReason);
            }

            Map<String, Object> after = new LinkedHashMap<>();
            after.put("orderCode", order.getCode());
            after.put("needsReview", false);
            if (previousReviewReason != null) {
                after.put("previousReviewReason", previousReviewReason);
            }
            after.put("evidenceRef", trimmedEvidence);

            auditRecorder.record(AuditEvent.builder("commerce", "ORDER_REVIEW_RESOLVED")
                    .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                    .before(before)
                    .after(after)
                    .reason(trimmedReason)
                    .build());

            return order.getCode();
        });

        return queryService.getOrderDetail(resolvedCode);
    }

    private static String normalizeCode(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }
}
