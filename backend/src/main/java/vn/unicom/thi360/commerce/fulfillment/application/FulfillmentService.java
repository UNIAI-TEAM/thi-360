package vn.unicom.thi360.commerce.fulfillment.application;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.order.domain.OrderHistory;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderItem;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderItemRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService;
import vn.unicom.thi360.identity.spi.AccountDeletionState;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.MailContact;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.mail.MailKind;
import vn.unicom.thi360.shared.mail.MailQueue;
import vn.unicom.thi360.shared.security.Realm;

/**
 * Cấp quyền làm bài cho đơn đã thanh toán trong transaction {@code REQUIRES_NEW} riêng (TM 8.5).
 * Không ném ngoại lệ ra IPN hoặc API đơn miễn phí: lỗi cấp quyền được ghi lại bằng transaction
 * độc lập khác để worker thử lại tự động.
 */
@Service
public class FulfillmentService {

    private static final Logger log = LoggerFactory.getLogger(FulfillmentService.class);
    private static final String REVIEW_REASON_ACCOUNT_DELETED = "ACCOUNT_DELETED";
    private static final String HISTORY_REASON_ACCOUNT_DELETED = "FULFILLMENT_SKIPPED_ACCOUNT_DELETED";
    private static final String AUDIT_ACTION_ACCOUNT_DELETED = "ORDER_FULFILLMENT_SKIPPED_ACCOUNT_DELETED";
    private static final String REVIEW_REASON_PAYMENT_NOT_RECONCILED = "PAYMENT_NOT_RECONCILED";
    private static final String HISTORY_REASON_PAYMENT_NOT_RECONCILED = "FULFILLMENT_SKIPPED_PAYMENT_NOT_RECONCILED";
    private static final String AUDIT_ACTION_PAYMENT_NOT_RECONCILED = "ORDER_FULFILLMENT_SKIPPED_PAYMENT_NOT_RECONCILED";

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository purchaseOrderLineRepository;
    private final PurchaseOrderItemRepository purchaseOrderItemRepository;
    private final OrderHistoryRepository orderHistoryRepository;
    private final EntitlementGrantService entitlementGrantService;
    private final PromotionRedemptionService promotionRedemptionService;
    private final RefundProgress refundProgress;
    private final AccountDeletionState accountDeletionState;
    private final UserDirectory userDirectory;
    private final MailQueue mailQueue;
    private final AuditRecorder auditRecorder;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;
    private final RealtimePublisher realtimePublisher;

    public FulfillmentService(
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderItemRepository purchaseOrderItemRepository,
            OrderHistoryRepository orderHistoryRepository,
            EntitlementGrantService entitlementGrantService,
            PromotionRedemptionService promotionRedemptionService,
            RefundProgress refundProgress,
            AccountDeletionState accountDeletionState,
            UserDirectory userDirectory,
            MailQueue mailQueue,
            AuditRecorder auditRecorder,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this(
                purchaseOrderRepository,
                purchaseOrderLineRepository,
                purchaseOrderItemRepository,
                orderHistoryRepository,
                entitlementGrantService,
                promotionRedemptionService,
                refundProgress,
                accountDeletionState,
                userDirectory,
                mailQueue,
                auditRecorder,
                transactionManager,
                clock,
                signal -> {});
    }

    @Autowired
    public FulfillmentService(
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderItemRepository purchaseOrderItemRepository,
            OrderHistoryRepository orderHistoryRepository,
            EntitlementGrantService entitlementGrantService,
            PromotionRedemptionService promotionRedemptionService,
            RefundProgress refundProgress,
            AccountDeletionState accountDeletionState,
            UserDirectory userDirectory,
            MailQueue mailQueue,
            AuditRecorder auditRecorder,
            PlatformTransactionManager transactionManager,
            Clock clock,
            RealtimePublisher realtimePublisher) {
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.purchaseOrderLineRepository = Objects.requireNonNull(purchaseOrderLineRepository);
        this.purchaseOrderItemRepository = Objects.requireNonNull(purchaseOrderItemRepository);
        this.orderHistoryRepository = Objects.requireNonNull(orderHistoryRepository);
        this.entitlementGrantService = Objects.requireNonNull(entitlementGrantService);
        this.promotionRedemptionService = Objects.requireNonNull(promotionRedemptionService);
        this.refundProgress = Objects.requireNonNull(refundProgress);
        this.accountDeletionState = Objects.requireNonNull(accountDeletionState);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.mailQueue = Objects.requireNonNull(mailQueue);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        TransactionTemplate tx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = tx;
        this.clock = Objects.requireNonNull(clock);
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher);
    }

    /**
     * Cấp quyền cho đơn {@code orderId}. Trả {@code true} nếu đơn đã ở trạng thái {@code FULFILLED}
     * (bao gồm cấp mới thành công hoặc idempotent); {@code false} nếu bỏ qua hoặc gặp lỗi đã ghi nhận.
     */
    public boolean fulfill(UUID orderId) {
        if (orderId == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(requiresNewTx.execute(status -> fulfillInNewTx(orderId)));
        } catch (RuntimeException ex) {
            String message = extractErrorMessage(ex);
            log.warn("Fulfillment failed for order {}: {}", orderId, message, ex);
            try {
                requiresNewTx.executeWithoutResult(status -> recordFailureInNewTx(orderId, message));
            } catch (RuntimeException recordEx) {
                log.error("Failed to record fulfillment failure for order {}", orderId, recordEx);
            }
            return false;
        }
    }

    private boolean fulfillInNewTx(UUID orderId) {
        PurchaseOrder order = purchaseOrderRepository.lockById(orderId).orElse(null);
        return fulfillLockedPaidOrder(order, "SYSTEM", "FULFILLED");
    }

    /**
     * Cấp quyền trên đơn {@code PAID} đã được khóa dòng trong transaction hiện tại của bên gọi
     * (dùng chung cho {@link #fulfill(UUID)} và {@code OrderRecoverService} để tránh tự deadlock
     * {@code REQUIRES_NEW}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean fulfillLockedPaidOrder(PurchaseOrder order, String actorName, String historyReason) {
        if (order == null) {
            return false;
        }
        if (order.getState() == OrderState.FULFILLED) {
            return true;
        }
        if (order.getState() != OrderState.PAID) {
            return false;
        }
        boolean free = order.getPaymentMethod() == PaymentMethod.FREE;
        var principal = free ? Optional.<UUID>empty() : refundProgress.reconciledPrincipal(order.getId());
        boolean paymentEligible = free ? order.getAmountDueVnd() == 0 : principal.isPresent();
        if (refundProgress.isFullyRefunded(order.getId())) {
            Instant now = clock.instant();
            order.markRefunded(now);
            purchaseOrderRepository.save(order);
            emitOrderAndOps(order);
            orderHistoryRepository.save(new OrderHistory(
                    Ids.newId(),
                    order.getId(),
                    OrderState.PAID,
                    OrderState.REFUNDED,
                    "SYSTEM",
                    "REFUNDED_BEFORE_FULFILLMENT",
                    now));
            auditRecorder.record(AuditEvent.builder("commerce", "ORDER_REFUNDED_BEFORE_FULFILLMENT")
                    .actor(null, "SYSTEM", List.of(), AuditActorType.SYSTEM)
                    .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                    .reason("REFUNDED_BEFORE_FULFILLMENT")
                    .after(Map.of(
                            "orderCode", order.getCode(),
                            "fromState", OrderState.PAID.name(),
                            "toState", OrderState.REFUNDED.name()))
                    .build());
            return false;
        }
        if (refundProgress.hasNonRejectedRefund(order.getId())) {
            return false;
        }
        if (accountDeletionState.lockAndIsDeleted(order.getUserId())) {
            recordSkipped(order, actorName, REVIEW_REASON_ACCOUNT_DELETED,
                    HISTORY_REASON_ACCOUNT_DELETED, AUDIT_ACTION_ACCOUNT_DELETED);
            return false;
        }
        if (!paymentEligible) {
            // Đơn đã thu nhưng chưa có khoản thu chính đối soát xong: không cấp quyền,
            // nhưng phải hiện trong hàng chờ admin thay vì nằm im ở PAID.
            recordSkipped(order, actorName, REVIEW_REASON_PAYMENT_NOT_RECONCILED,
                    HISTORY_REASON_PAYMENT_NOT_RECONCILED, AUDIT_ACTION_PAYMENT_NOT_RECONCILED);
            return false;
        }

        List<PurchaseOrderLine> orderLines =
                purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(order.getId());
        List<PurchaseOrderItem> items = purchaseOrderItemRepository.findByOrderIdOrderByPositionAsc(order.getId());
        if (items.isEmpty()) {
            throw new IllegalStateException("Order " + order.getCode() + " has no purchase_order_item rows");
        }

        // Lock order: purchase_order (locked) -> promotion -> entitlement -> entitlement_grant.
        promotionRedemptionService.confirmByOrder(order.getId());

        List<GrantLine> lines = buildGrantLines(order.getCode(), orderLines, items);
        var granted = entitlementGrantService.grantForOrder(
                new GrantOrderCommand(order.getId(), order.getCode(), order.getUserId(), lines));

        granted.lines().stream().filter(line -> line.created()).forEach(line -> {
            Map<String,Object> evidence = new LinkedHashMap<>();
            evidence.put("orderId", order.getId());
            evidence.put("examId", line.examId());
            principal.ifPresent(id -> evidence.put("sourcePaymentId", id));
            auditRecorder.record(AuditEvent.Operation.GRANT_CREATED.on(line.grantId(), line.grantId())
                    .after(evidence).build());
        });

        Instant now = clock.instant();
        order.markFulfilled(now);
        purchaseOrderRepository.save(order);
        emitOrderAndOps(order);
        orderHistoryRepository.save(new OrderHistory(
                Ids.newId(),
                order.getId(),
                OrderState.PAID,
                OrderState.FULFILLED,
                StringUtils.hasText(actorName) ? actorName : "SYSTEM",
                StringUtils.hasText(historyReason) ? historyReason : "FULFILLED",
                now));

        auditRecorder.record(AuditEvent.builder("commerce", "ENTITLEMENT_GRANTED")
                .actor(null, "SYSTEM", List.of(), AuditActorType.SYSTEM)
                .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                .after(Map.of(
                        "orderCode", order.getCode(),
                        "state", OrderState.FULFILLED.name(),
                        "itemCount", items.size()))
                .build());

        enqueueVerifiedOrderFulfilledMail(order, items);
        return true;
    }

    private void recordSkipped(PurchaseOrder order, String actorName, String reviewReason,
            String historyReason, String auditAction) {
        boolean alreadyLogged = orderHistoryRepository.findByOrderIdOrderByAtAsc(order.getId())
                .stream()
                .anyMatch(h -> historyReason.equals(h.getReason()));
        if (alreadyLogged) {
            return;
        }
        Instant now = clock.instant();
        if (!order.isNeedsReview()) {
            order.flagNeedsReview(reviewReason, now);
            purchaseOrderRepository.save(order);
            emitOrderAndOps(order);
        }
        orderHistoryRepository.save(new OrderHistory(
                Ids.newId(),
                order.getId(),
                OrderState.PAID,
                OrderState.PAID,
                StringUtils.hasText(actorName) ? actorName : "SYSTEM",
                historyReason,
                now));
        auditRecorder.record(AuditEvent.builder("commerce", auditAction)
                .actor(null, "SYSTEM", List.of(), AuditActorType.SYSTEM)
                .target("PURCHASE_ORDER", order.getId().toString(), order.getCode())
                .reason(historyReason)
                .after(Map.of(
                        "orderCode", order.getCode(),
                        "state", OrderState.PAID.name(),
                        "reviewReason", order.getReviewReason() == null ? "" : order.getReviewReason()))
                .build());
    }

    private void enqueueVerifiedOrderFulfilledMail(PurchaseOrder order, List<PurchaseOrderItem> items) {
        Optional<MailContact> contactOpt = userDirectory.findMailContact(order.getUserId());
        if (contactOpt.isEmpty()) {
            return;
        }
        MailContact contact = contactOpt.get();
        if (!contact.emailVerified() || !StringUtils.hasText(contact.email())) {
            return;
        }
        String fullName = StringUtils.hasText(contact.fullName()) ? contact.fullName() : order.getBuyerFullName();
        String locale = StringUtils.hasText(contact.preferredLocale()) ? contact.preferredLocale() : "vi";
        List<Map<String, Object>> mailItems = items.stream()
                .map(item -> Map.<String, Object>of("name", item.getExamName()))
                .toList();
        mailQueue.enqueue(
                MailKind.ORDER_FULFILLED,
                contact.email(),
                locale,
                Map.of(
                        "fullName", fullName,
                        "orderCode", order.getCode(),
                        "items", mailItems),
                order.getUserId());
    }

    private void recordFailureInNewTx(UUID orderId, String message) {
        PurchaseOrder order = purchaseOrderRepository.lockById(orderId).orElse(null);
        if (order != null && order.getState() == OrderState.PAID) {
            order.recordFulfillmentFailure(message, clock.instant());
            purchaseOrderRepository.save(order);
            emitOrderAndOps(order);
        }
    }

    private void emitOrderAndOps(PurchaseOrder order) {
        realtimePublisher.afterCommit(new Signal(
                Topic.ORDER_STATUS,
                order.getCode(),
                new Audience.Owner(order.getUserId(), Realm.APP, null)));
        realtimePublisher.afterCommit(new Signal(
                Topic.OPS_QUEUES,
                null,
                new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null)));
    }

    private static List<GrantLine> buildGrantLines(
            String orderCode, List<PurchaseOrderLine> orderLines, List<PurchaseOrderItem> items) {
        if (orderLines.isEmpty()) {
            return items.stream()
                    .sorted((a, b) -> EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(a.getExamId(), b.getExamId()))
                    .map(item -> new GrantLine(
                            item.getOrderLineId(),
                            item.getExamId(),
                            item.getExamVersionNo(),
                            item.getAttemptsGranted(),
                            item.getOptionCodes(),
                            item.getBenefits()))
                    .toList();
        }

        Map<UUID, List<PurchaseOrderItem>> itemsByLine = new HashMap<>(orderLines.size() * 2);
        List<PurchaseOrderItem> unlinkedItems = new ArrayList<>();
        for (PurchaseOrderItem item : items) {
            if (item.getOrderLineId() == null) {
                unlinkedItems.add(item);
            } else {
                itemsByLine.computeIfAbsent(item.getOrderLineId(), ignored -> new ArrayList<>()).add(item);
            }
        }

        List<GrantLine> grantLines = new ArrayList<>(items.size());
        for (int i = 0; i < orderLines.size(); i++) {
            PurchaseOrderLine line = orderLines.get(i);
            List<PurchaseOrderItem> lineItems = new ArrayList<>(itemsByLine.getOrDefault(line.getId(), List.of()));
            if (i == 0 && !unlinkedItems.isEmpty()) {
                lineItems.addAll(unlinkedItems);
                unlinkedItems.clear();
            }
            lineItems.sort((a, b) -> EntitlementGrantService.UNSIGNED_UUID_ORDER.compare(a.getExamId(), b.getExamId()));
            int attempts = Math.multiplyExact(line.getQuantity(), line.getAttemptsPerUnit());
            for (PurchaseOrderItem item : lineItems) {
                grantLines.add(new GrantLine(
                        line.getId(),
                        item.getExamId(),
                        item.getExamVersionNo(),
                        attempts,
                        item.getOptionCodes(),
                        item.getBenefits()));
            }
        }
        if (grantLines.size() != items.size()) {
            throw new IllegalStateException("Order " + orderCode + " has purchase_order_item rows without matching line");
        }
        return grantLines;
    }

    private static String extractErrorMessage(Throwable ex) {
        String msg = ex.getMessage();
        return StringUtils.hasText(msg) ? msg : ex.getClass().getSimpleName();
    }
}
