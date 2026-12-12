package vn.unicom.thi360.commerce.admin.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.audit.spi.AuditEventView;
import vn.unicom.thi360.audit.spi.AuditQuery;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.AuditEventItem;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.BuyerInfo;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.GrantView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.HistoryView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.OrderItemView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderDetailResponse.PaymentDetailView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderLineView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderLineView.UnitGroupView;
import vn.unicom.thi360.commerce.admin.api.AdminOrderListResponse;
import vn.unicom.thi360.commerce.admin.api.AdminOrderSummary;
import vn.unicom.thi360.commerce.admin.api.AdminOrderSummaryItem;
import vn.unicom.thi360.commerce.admin.api.AdminOrderUnitView;
import vn.unicom.thi360.commerce.admin.api.ExamBuyerOrderRef;
import vn.unicom.thi360.commerce.admin.api.ExamBuyerRow;
import vn.unicom.thi360.commerce.admin.api.ExamBuyersResponse;
import vn.unicom.thi360.commerce.admin.api.OrderAttentionSummary;
import vn.unicom.thi360.commerce.admin.api.OrderReceiptDay;
import vn.unicom.thi360.commerce.admin.domain.AdminPaymentStatus;
import vn.unicom.thi360.commerce.admin.domain.AdminRefundStatus;
import vn.unicom.thi360.commerce.admin.domain.OrderAttentionType;
import vn.unicom.thi360.commerce.admin.domain.OrderStatusDeriver;
import vn.unicom.thi360.commerce.admin.domain.OrderStatusDeriver.PaymentSnapshot;
import vn.unicom.thi360.commerce.admin.domain.OrderStatusDeriver.RefundSnapshot;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.BuyerEntitlementCounters;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.BuyerSummaryRow;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.LineGrantFreeAttempts;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.OrderFilter;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.OrderLineSummaryRow;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.OrderRow;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.PagedBuyerRows;
import vn.unicom.thi360.commerce.admin.infrastructure.AdminOrderQueryRepository.PagedOrderRows;
import vn.unicom.thi360.commerce.entitlement.domain.GrantBenefits;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.ProductType;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderItem;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderItemRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.refund.api.LineReturnView;
import vn.unicom.thi360.commerce.refund.api.RefundResponse;
import vn.unicom.thi360.commerce.refund.domain.Refund;
import vn.unicom.thi360.commerce.refund.domain.RefundState;
import vn.unicom.thi360.commerce.refund.infrastructure.RefundRepository;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.PageQuery;
import vn.unicom.thi360.shared.api.ReportWindow;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;

/**
 * Truy vấn đọc cho danh sách đơn quản trị, dải "Cần xử lý", chi tiết đơn và người mua theo bài thi (TM 9.1–9.3, BS §14).
 */
@Service
public class AdminOrderQueryService {

    private static final Duration UNKNOWN_ATTENTION_AGE = Duration.ofHours(24);
    private static final int DETAIL_AUDIT_LIMIT = 100;
    private static final String MIXED_BENEFITS_NOTE =
            "Quyền lợi khác nhau theo sản phẩm, xem chi tiết trên web";

    private final AdminOrderQueryRepository queryRepository;
    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository purchaseOrderLineRepository;
    private final PurchaseOrderItemRepository purchaseOrderItemRepository;
    private final OrderHistoryRepository orderHistoryRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final CurrentUserProvider currentUser;
    private final AuditQuery auditQuery;
    private final AppMessages messages;
    private final TransactionTemplate readOnlyTx;
    private final Clock clock;

    public AdminOrderQueryService(
            AdminOrderQueryRepository queryRepository,
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderItemRepository purchaseOrderItemRepository,
            OrderHistoryRepository orderHistoryRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            CurrentUserProvider currentUser,
            AuditQuery auditQuery,
            AppMessages messages,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.queryRepository = Objects.requireNonNull(queryRepository);
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.purchaseOrderLineRepository = Objects.requireNonNull(purchaseOrderLineRepository);
        this.purchaseOrderItemRepository = Objects.requireNonNull(purchaseOrderItemRepository);
        this.orderHistoryRepository = Objects.requireNonNull(orderHistoryRepository);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.refundRepository = Objects.requireNonNull(refundRepository);
        this.currentUser = Objects.requireNonNull(currentUser);
        this.auditQuery = Objects.requireNonNull(auditQuery);
        this.messages = Objects.requireNonNull(messages);
        TransactionTemplate ro = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        ro.setReadOnly(true);
        this.readOnlyTx = ro;
        this.clock = Objects.requireNonNull(clock);
    }

    public List<OrderReceiptDay> receipts(ReportWindow window) {
        return queryRepository.receipts(window);
    }

    public AdminOrderListResponse listOrders(OrderFilter filter, PageQuery pageQuery) {
        if (filter != null && filter.from() != null && filter.to() != null && filter.to().isBefore(filter.from())) {
            throw new ValidationException(List.of(
                    new FieldError("to", "INVALID_TIME_RANGE", messages.get("validation.order.timeRange.invalid"))));
        }
        Instant unknownThreshold24h = clock.instant().minus(UNKNOWN_ATTENTION_AGE);
        return readOnlyTx.execute(status -> {
            OrderAttentionSummary attention = queryRepository.getAttentionSummary(unknownThreshold24h);
            PagedOrderRows paged = queryRepository.findOrders(filter, unknownThreshold24h, pageQuery);
            int totalPages = paged.totalItems() == 0L
                    ? 0
                    : (int) Math.ceil((double) paged.totalItems() / pageQuery.size());
            if (paged.rows().isEmpty()) {
                return new AdminOrderListResponse(
                        List.of(), pageQuery.page(), pageQuery.size(), paged.totalItems(), totalPages, attention);
            }

            List<UUID> orderIds = paged.rows().stream().map(OrderRow::orderId).toList();
            Map<UUID, List<PaymentSnapshot>> paymentsByOrder =
                    queryRepository.findPaymentSnapshotsByOrderIds(orderIds);
            Map<UUID, List<RefundSnapshot>> refundsByOrder =
                    queryRepository.findRefundSnapshotsByOrderIds(orderIds);
            Map<UUID, List<AdminOrderSummaryItem>> itemsByOrder =
                    queryRepository.findOrderSummaryItemsByOrderIds(orderIds);
            Map<UUID, OrderLineSummaryRow> lineSummariesByOrder =
                    queryRepository.findOrderLineSummariesByOrderIds(orderIds);

            List<AdminOrderSummary> summaries = new ArrayList<>(paged.rows().size());
            for (OrderRow row : paged.rows()) {
                List<PaymentSnapshot> payments = paymentsByOrder.getOrDefault(row.orderId(), List.of());
                List<RefundSnapshot> refunds = refundsByOrder.getOrDefault(row.orderId(), List.of());
                AdminPaymentStatus paymentStatus =
                        OrderStatusDeriver.derivePaymentStatus(row.paymentMethod(), payments);
                AdminRefundStatus refundStatus =
                        OrderStatusDeriver.deriveRefundStatus(payments, refunds);
                List<OrderAttentionType> attentionTypes = OrderStatusDeriver.deriveAttentionTypes(
                        row.orderState(), row.needsReview(), payments, refunds, unknownThreshold24h);
                OrderLineSummaryRow lineSummary = lineSummariesByOrder.get(row.orderId());
                int lineCount = lineSummary != null ? lineSummary.lineCount() : 1;
                ProductType productType = lineSummary != null ? lineSummary.firstProductType() : ProductType.EXAM;
                UUID examId = lineSummary != null ? lineSummary.firstExamId() : null;
                UUID bundleId = lineSummary != null ? lineSummary.firstBundleId() : null;
                String productCode = lineSummary != null ? lineSummary.firstProductCode() : "";
                String productName = lineSummary != null
                        ? formatMultiLineProductName(lineSummary.firstProductName(), lineCount)
                        : "";
                long listPriceVnd = lineSummary != null ? lineSummary.totalListPriceVnd() : row.amountDueVnd();
                summaries.add(new AdminOrderSummary(
                        row.orderId(),
                        row.code(),
                        row.buyerUserId(),
                        row.buyerUsername(),
                        row.buyerFullName(),
                        productType,
                        examId,
                        bundleId,
                        productCode,
                        productName,
                        listPriceVnd,
                        row.amountDueVnd(),
                        row.paymentMethod(),
                        row.orderState(),
                        paymentStatus,
                        refundStatus,
                        row.needsReview(),
                        attentionTypes,
                        row.createdAt(),
                        row.paidAt(),
                        row.fulfilledAt(),
                        itemsByOrder.getOrDefault(row.orderId(), List.of()),
                        lineCount));
            }
            return new AdminOrderListResponse(
                    summaries, pageQuery.page(), pageQuery.size(), paged.totalItems(), totalPages, attention);
        });
    }

    public OrderAttentionSummary getAttentionSummary() {
        Instant unknownThreshold24h = clock.instant().minus(UNKNOWN_ATTENTION_AGE);
        return readOnlyTx.execute(status -> queryRepository.getAttentionSummary(unknownThreshold24h));
    }

    public AdminOrderDetailResponse getOrderDetail(String code) {
        String normalizedCode = normalizeCode(code);
        Instant unknownThreshold24h = clock.instant().minus(UNKNOWN_ATTENTION_AGE);
        return readOnlyTx.execute(status -> {
            PurchaseOrder order = purchaseOrderRepository.findByCode(normalizedCode)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));

            String replacedByCode = order.getReplacedByOrderId() == null
                    ? null
                    : purchaseOrderRepository.findById(order.getReplacedByOrderId())
                            .map(PurchaseOrder::getCode)
                            .orElse(null);

            List<PurchaseOrderLine> orderLines =
                    purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(order.getId());
            List<PurchaseOrderItem> items =
                    purchaseOrderItemRepository.findByOrderIdOrderByPositionAsc(order.getId());
            Map<UUID, List<AdminOrderUnitView>> unitsByLine =
                    queryRepository.findUnitDetailsByOrderId(order.getId());
            Map<UUID, List<LineReturnView>> returnsByLine =
                    queryRepository.findLineReturnsByOrderId(order.getId());
            List<LineGrantFreeAttempts> grantFreeAttempts =
                    queryRepository.findLineGrantFreeAttemptsByOrderId(order.getId());
            List<Payment> payments =
                    paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()).stream()
                            .sorted(java.util.Comparator.comparingInt(Payment::getAttemptSeq))
                            .toList();
            List<Refund> refunds = refundRepository.findByOrderIdOrderByRequestedAtDesc(order.getId());

            Map<UUID, List<Refund>> refundsByPaymentId = new LinkedHashMap<>();
            for (Refund r : refunds) {
                refundsByPaymentId.computeIfAbsent(r.getPaymentId(), ignored -> new ArrayList<>()).add(r);
            }

            List<PaymentSnapshot> paymentSnapshots = new ArrayList<>(payments.size());
            List<PaymentDetailView> paymentViews = new ArrayList<>(payments.size());
            Map<UUID, String> lookupCodes = queryRepository.paymentLookupCodes(order.getId());
            boolean countedPaymentRequiresReconciliation = false;
            for (Payment p : payments) {
                List<Refund> pRefunds = refundsByPaymentId.getOrDefault(p.getId(), List.of());
                long refundedVnd = 0L;
                long inProgressVnd = 0L;
                for (Refund r : pRefunds) {
                    if (r.getState() == RefundState.SUCCEEDED) {
                        refundedVnd += r.getAmountVnd();
                    } else if (r.getState() == RefundState.PROCESSING || r.getState() == RefundState.UNKNOWN) {
                        inProgressVnd += r.getAmountVnd();
                    }
                }
                boolean reconciliation = refundRepository.requiresReconciliation(p.getId());
                if (p.getState() == PaymentState.SUCCEEDED && !p.isDuplicate() && reconciliation) {
                    countedPaymentRequiresReconciliation = true;
                }
                long refundableVnd = p.getState() == PaymentState.SUCCEEDED && !reconciliation
                        ? Math.max(0L, p.getAmountVnd() - refundedVnd - inProgressVnd)
                        : 0L;

                paymentSnapshots.add(new PaymentSnapshot(
                        p.getState(),
                        p.isDuplicate(),
                        p.getLateSuccessReview(),
                        p.getAmountVnd(),
                        refundedVnd,
                        p.getCreatedAt()));

                // Dòng REVERSAL của money_transition mang payment_id của khoản thu và không bị xóa,
                // nên có phần đảo thì requiresReconciliation luôn đúng: bỏ qua truy vấn khi không cần đối soát.
                List<RefundResponse> refundDtos = pRefunds.stream()
                        .map(r -> RefundResponse.from(r, order, p, reconciliation, !reconciliation ? null :
                                refundRepository.reversal(r.getId()).map(c -> new RefundResponse.Correction(
                                        c.getId(), c.getOriginalRefundId(), c.getCorrectsId(), c.getAmountVnd())).orElse(null)))
                        .toList();

                paymentViews.add(new PaymentDetailView(
                        p.getId(),
                        lookupCodes.get(p.getId()),
                        p.getAttemptSeq(),
                        p.getTxnRef(),
                        p.getVnpTransactionNo(),
                        p.getBankCode(),
                        p.getCardType(),
                        p.getPayDate(),
                        p.getAmountVnd(),
                        p.getState(),
                        p.isDuplicate(),
                        p.getExcessReason(),
                        p.getLateSuccessReview(),
                        p.getLateSuccessAt(),
                        p.getResponseCode(),
                        p.getTransactionStatus(),
                        p.getCreatedAt(),
                        refundedVnd,
                        inProgressVnd,
                        refundableVnd,
                        refundDtos));
            }

            List<RefundSnapshot> refundSnapshots = refunds.stream()
                    .map(r -> new RefundSnapshot(r.getState(), r.getAmountVnd()))
                    .toList();

            AdminPaymentStatus paymentStatus =
                    OrderStatusDeriver.derivePaymentStatus(order.getPaymentMethod(), paymentSnapshots);
            AdminRefundStatus refundStatus =
                    OrderStatusDeriver.deriveRefundStatus(paymentSnapshots, refundSnapshots);
            List<OrderAttentionType> attentionTypes = OrderStatusDeriver.deriveAttentionTypes(
                    order.getState(), order.isNeedsReview(), paymentSnapshots, refundSnapshots, unknownThreshold24h);

            Map<UUID, PurchaseOrderLine> lineById = new HashMap<>(orderLines.size() * 2);
            for (PurchaseOrderLine line : orderLines) {
                lineById.put(line.getId(), line);
            }
            Map<UUID, List<OrderItemView>> itemsByLineId = new LinkedHashMap<>();
            List<OrderItemView> itemViews = new ArrayList<>(items.size());
            for (PurchaseOrderItem it : items) {
                UUID effectiveLineId = it.getOrderLineId();
                if (effectiveLineId == null && orderLines.size() == 1) {
                    effectiveLineId = orderLines.getFirst().getId();
                }
                PurchaseOrderLine ownerLine = effectiveLineId == null ? null : lineById.get(effectiveLineId);
                int itemAttempts = ownerLine != null
                        ? Math.multiplyExact(ownerLine.getQuantity(), ownerLine.getAttemptsPerUnit())
                        : it.getAttemptsGranted();
                OrderItemView view = new OrderItemView(
                        it.getId(),
                        it.getExamId(),
                        it.getExamVersionNo(),
                        it.getExamCode(),
                        it.getExamName(),
                        it.getOptionCodes(),
                        itemAttempts,
                        GrantBenefits.fromSource(it.getBenefits()).toMap(),
                        it.getPosition());
                itemViews.add(view);
                if (effectiveLineId != null) {
                    itemsByLineId.computeIfAbsent(effectiveLineId, ignored -> new ArrayList<>()).add(view);
                }
            }

            List<AdminOrderLineView> lineViews = buildLineViews(
                    order,
                    orderLines,
                    unitsByLine,
                    returnsByLine,
                    itemsByLineId,
                    grantFreeAttempts,
                    countedPaymentRequiresReconciliation);

            List<LineReturnView> allLineReturns = lineViews.stream()
                    .flatMap(l -> l.returns().stream())
                    .toList();

            List<GrantView> grants = queryRepository.findGrantsByOrderId(order.getId());

            List<HistoryView> orderHistory = orderHistoryRepository.findByOrderIdOrderByAtAsc(order.getId()).stream()
                    .map(h -> new HistoryView(
                            h.getId(), h.getFromState(), h.getToState(), h.getActor(), h.getReason(), h.getAt()))
                    .toList();

            List<AuditEventItem> auditEvents = auditForViewer(order, refunds, allLineReturns);

            OrderDetailHeader header = deriveOrderDetailHeader(order, orderLines, lineViews);

            return new AdminOrderDetailResponse(
                    order.getId(),
                    order.getCode(),
                    new BuyerInfo(order.getUserId(), order.getBuyerUsername(), order.getBuyerFullName()),
                    header.productType(),
                    header.examId(),
                    header.examVersionNo(),
                    header.bundleId(),
                    header.bundleVersionNo(),
                    header.productCode(),
                    header.productName(),
                    header.optionCodes(),
                    header.listPriceVnd(),
                    header.promotionId(),
                    header.promotionDiscountVnd(),
                    order.getVoucherId(),
                    order.getVoucherCode(),
                    order.getVoucherDiscountVnd(),
                    order.getDiscountApplied(),
                    order.getAmountDueVnd(),
                    header.attemptsGranted(),
                    header.benefits(),
                    order.getPaymentMethod(),
                    order.getState(),
                    paymentStatus,
                    refundStatus,
                    order.getReplacedByOrderId(),
                    replacedByCode,
                    order.isNeedsReview(),
                    order.getReviewReason(),
                    attentionTypes,
                    order.getExpiresAt(),
                    order.getPaidAt(),
                    order.getFulfilledAt(),
                    order.getFulfillmentError(),
                    order.getFulfillmentTries(),
                    order.getCreatedAt(),
                    order.getUpdatedAt(),
                    itemViews,
                    paymentViews,
                    grants,
                    orderHistory,
                    auditEvents,
                    lineViews);
        });
    }

    public ExamBuyersResponse listExamBuyers(UUID examId, PageQuery pageQuery) {
        return readOnlyTx.execute(status -> {
            PagedBuyerRows paged = queryRepository.findExamBuyers(examId, pageQuery);
            int totalPages = paged.totalItems() == 0L
                    ? 0
                    : (int) Math.ceil((double) paged.totalItems() / pageQuery.size());
            if (paged.rows().isEmpty()) {
                return new ExamBuyersResponse(
                        List.of(), pageQuery.page(), pageQuery.size(), paged.totalItems(), totalPages, paged.totalItems());
            }
            List<UUID> userIds = paged.rows().stream().map(BuyerSummaryRow::userId).toList();
            Map<UUID, List<ExamBuyerOrderRef>> ordersByUser =
                    queryRepository.findQualifyingOrdersByExamAndUsers(examId, userIds);
            Map<UUID, BuyerEntitlementCounters> countersByUser =
                    queryRepository.findPurchaseEntitlementsByExamAndUsers(examId, userIds);

            List<ExamBuyerRow> items = new ArrayList<>(paged.rows().size());
            for (BuyerSummaryRow row : paged.rows()) {
                BuyerEntitlementCounters counters =
                        countersByUser.getOrDefault(row.userId(), BuyerEntitlementCounters.zero());
                items.add(new ExamBuyerRow(
                        row.userId(),
                        row.username(),
                        row.fullName(),
                        row.purchaseCount(),
                        ordersByUser.getOrDefault(row.userId(), List.of()),
                        row.lastPaidAt(),
                        counters.attemptsTotal(),
                        counters.attemptsUsed(),
                        counters.attemptsReserved(),
                        counters.attemptsRevoked(),
                        counters.attemptsRemaining()));
            }
            return new ExamBuyersResponse(
                    items, pageQuery.page(), pageQuery.size(), paged.totalItems(), totalPages, paged.totalItems());
        });
    }

    private static String normalizeCode(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private List<AuditEventItem> auditForViewer(
            PurchaseOrder order, List<Refund> refunds, List<LineReturnView> lineReturns) {
        boolean permitted = currentUser.getCurrentUser().map(user ->
                user.permissions().hasBit(Permission.ORDER_VIEW.bitIndex())
                        && user.permissions().hasBit(Permission.AUDIT_VIEW.bitIndex())).orElse(false);
        if (!permitted) return List.of();
        PageQuery newestAuditPage = PageQuery.of(
                0, DETAIL_AUDIT_LIMIT, null, Set.of(), Sort.by(Sort.Order.desc("occurredAt")));
        Map<UUID, AuditEventView> mergedAudit = new LinkedHashMap<>();
        for (AuditEventView ev : auditQuery.findByTarget(
                "PURCHASE_ORDER", order.getId().toString(), newestAuditPage).items()) {
            mergedAudit.put(ev.id(), ev);
        }
        for (Refund r : refunds) {
            for (AuditEventView ev : auditQuery.findByTarget(
                    "REFUND", r.getId().toString(), newestAuditPage).items()) {
                mergedAudit.put(ev.id(), ev);
            }
        }
        for (LineReturnView lr : lineReturns) {
            for (AuditEventView ev : auditQuery.findByTarget(
                    "ORDER_LINE_RETURN", lr.id().toString(), newestAuditPage).items()) {
                mergedAudit.put(ev.id(), ev);
            }
        }
        Comparator<AuditEventView> chronologicalOrder = Comparator.comparing(
                        AuditEventView::occurredAt, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(AuditEventView::id);
        return mergedAudit.values().stream()
                .sorted(chronologicalOrder.reversed())
                .limit(DETAIL_AUDIT_LIMIT)
                .sorted(chronologicalOrder)
                .map(AuditEventItem::from)
                .toList();
    }

    private static List<AdminOrderLineView> buildLineViews(
            PurchaseOrder order,
            List<PurchaseOrderLine> orderLines,
            Map<UUID, List<AdminOrderUnitView>> unitsByLine,
            Map<UUID, List<LineReturnView>> returnsByLine,
            Map<UUID, List<OrderItemView>> itemsByLineId,
            List<LineGrantFreeAttempts> grantFreeAttempts,
            boolean countedPaymentRequiresReconciliation) {
        Map<LineExamKey, Integer> freeAttemptsByLineExam = new HashMap<>(grantFreeAttempts.size() * 2);
        Map<UUID, Integer> unlinkedFreeAttemptsByExam = new HashMap<>();
        for (LineGrantFreeAttempts g : grantFreeAttempts) {
            if (g.orderLineId() != null) {
                freeAttemptsByLineExam.merge(new LineExamKey(g.orderLineId(), g.examId()), g.freeAttempts(), Integer::sum);
            } else {
                unlinkedFreeAttemptsByExam.merge(g.examId(), g.freeAttempts(), Integer::sum);
            }
        }

        boolean singleLine = orderLines.size() == 1;
        boolean orderReturnable = order.getState() == OrderState.FULFILLED
                && (order.getPaymentMethod() == PaymentMethod.FREE || !countedPaymentRequiresReconciliation);

        List<AdminOrderLineView> result = new ArrayList<>(orderLines.size());
        for (PurchaseOrderLine line : orderLines) {
            List<AdminOrderUnitView> units = unitsByLine.getOrDefault(line.getId(), List.of());
            List<LineReturnView> lineReturns = returnsByLine.getOrDefault(line.getId(), List.of());
            List<OrderItemView> lineItems = itemsByLineId.getOrDefault(line.getId(), List.of());

            List<UnitGroupView> unitGroups = buildUnitGroups(units);
            int returnedUnits = (int) units.stream().filter(u -> u.returnState() != null).count();
            long lineTotalVnd = units.stream().mapToLong(AdminOrderUnitView::amountDueVnd).sum();

            int maxReturnableUnits = 0;
            int unheldUnits = Math.max(0, line.getQuantity() - returnedUnits);
            if (orderReturnable && unheldUnits > 0 && !lineItems.isEmpty()) {
                int minByAttempts = unheldUnits;
                for (OrderItemView item : lineItems) {
                    Integer free = freeAttemptsByLineExam.get(new LineExamKey(line.getId(), item.examId()));
                    if (free == null && singleLine) {
                        free = unlinkedFreeAttemptsByExam.get(item.examId());
                    }
                    int revocable = free == null ? 0 : Math.max(0, free) / line.getAttemptsPerUnit();
                    minByAttempts = Math.min(minByAttempts, revocable);
                }
                maxReturnableUnits = Math.max(0, minByAttempts);
            }

            Integer versionNo = line.getProductType() == ProductType.BUNDLE
                    ? line.getBundleVersionNo()
                    : line.getExamVersionNo();

            result.add(new AdminOrderLineView(
                    line.getId(),
                    line.getPosition(),
                    line.getProductType(),
                    line.getExamId(),
                    line.getBundleId(),
                    line.getProductCode(),
                    line.getProductName(),
                    versionNo,
                    line.getQuantity(),
                    line.getAttemptsPerUnit(),
                    GrantBenefits.fromSource(line.getBenefits()).toMap(),
                    line.getOptionCodes(),
                    unitGroups,
                    returnedUnits,
                    lineTotalVnd,
                    lineItems,
                    units,
                    maxReturnableUnits,
                    lineReturns));
        }
        return result;
    }

    private static List<UnitGroupView> buildUnitGroups(List<AdminOrderUnitView> units) {
        Map<UnitPriceKey, Integer> counts = new LinkedHashMap<>();
        for (AdminOrderUnitView u : units) {
            UnitPriceKey key = new UnitPriceKey(
                    u.listPriceVnd(), u.promotionDiscountVnd(), u.voucherDiscountVnd(), u.amountDueVnd());
            counts.merge(key, 1, Integer::sum);
        }
        List<UnitGroupView> groups = new ArrayList<>(counts.size());
        for (Map.Entry<UnitPriceKey, Integer> entry : counts.entrySet()) {
            UnitPriceKey k = entry.getKey();
            groups.add(new UnitGroupView(
                    entry.getValue(),
                    k.listPriceVnd(),
                    k.promotionDiscountVnd(),
                    k.voucherDiscountVnd(),
                    k.amountDueVnd()));
        }
        return groups;
    }

    private static OrderDetailHeader deriveOrderDetailHeader(
            PurchaseOrder order,
            List<PurchaseOrderLine> orderLines,
            List<AdminOrderLineView> lineViews) {
        if (orderLines.isEmpty()) {
            return new OrderDetailHeader(
                    order.getProductType(),
                    order.getExamId(),
                    order.getExamVersionNo(),
                    order.getBundleId(),
                    order.getBundleVersionNo(),
                    order.getProductCode(),
                    order.getProductName(),
                    order.getOptionCodes(),
                    order.getListPriceVnd(),
                    order.getPromotionId(),
                    order.getPromotionDiscountVnd(),
                    order.getAttemptsGranted(),
                    GrantBenefits.fromSource(order.getBenefits()).toMap());
        }

        PurchaseOrderLine first = orderLines.getFirst();
        long listPriceVnd = 0L;
        long promotionDiscountVnd = 0L;
        UUID firstPromotionId = null;
        for (AdminOrderLineView lv : lineViews) {
            for (AdminOrderUnitView u : lv.units()) {
                listPriceVnd += u.listPriceVnd();
                promotionDiscountVnd += u.promotionDiscountVnd();
                if (firstPromotionId == null && u.promotionId() != null) {
                    firstPromotionId = u.promotionId();
                }
            }
        }

        int attemptsGranted;
        if (orderLines.size() == 1 && first.getQuantity() == 1) {
            attemptsGranted = first.getAttemptsPerUnit();
        } else {
            int totalAttempts = 0;
            for (AdminOrderLineView lv : lineViews) {
                int examCount = Math.max(1, lv.items().size());
                totalAttempts += Math.multiplyExact(Math.multiplyExact(lv.quantity(), lv.attemptsPerUnit()), examCount);
            }
            attemptsGranted = totalAttempts;
        }

        List<String> optionCodes = intersectOptionCodes(orderLines);
        Map<String, Object> benefits = combineBenefits(orderLines);

        return new OrderDetailHeader(
                first.getProductType(),
                first.getExamId(),
                first.getExamVersionNo(),
                first.getBundleId(),
                first.getBundleVersionNo(),
                first.getProductCode(),
                formatMultiLineProductName(first.getProductName(), orderLines.size()),
                optionCodes,
                listPriceVnd,
                firstPromotionId,
                promotionDiscountVnd,
                attemptsGranted,
                benefits);
    }

    private static List<String> intersectOptionCodes(List<PurchaseOrderLine> lines) {
        List<String> first = lines.getFirst().getOptionCodes();
        if (lines.size() == 1 || first.isEmpty()) {
            return first;
        }
        List<String> common = new ArrayList<>();
        for (String code : first) {
            boolean inAll = true;
            for (int i = 1; i < lines.size(); i++) {
                if (!lines.get(i).getOptionCodes().contains(code)) {
                    inAll = false;
                    break;
                }
            }
            if (inAll) {
                common.add(code);
            }
        }
        return List.copyOf(common);
    }

    private static Map<String, Object> combineBenefits(List<PurchaseOrderLine> lines) {
        GrantBenefits first = GrantBenefits.fromSource(lines.getFirst().getBenefits());
        if (lines.size() == 1) {
            return first.toMap();
        }
        boolean allAi = first.aiExplanation();
        boolean allStrength = first.strengthWeakness();
        boolean differs = false;
        for (int i = 1; i < lines.size(); i++) {
            GrantBenefits next = GrantBenefits.fromSource(lines.get(i).getBenefits());
            if (next.aiExplanation() != first.aiExplanation()
                    || next.strengthWeakness() != first.strengthWeakness()
                    || !Objects.equals(next.note(), first.note())) {
                differs = true;
            }
            allAi = allAi && next.aiExplanation();
            allStrength = allStrength && next.strengthWeakness();
        }
        return GrantBenefits.of(allAi, allStrength, differs ? MIXED_BENEFITS_NOTE : first.note()).toMap();
    }

    private static String formatMultiLineProductName(String firstProductName, int lineCount) {
        if (lineCount <= 1) {
            return firstProductName;
        }
        return firstProductName + " +" + (lineCount - 1);
    }

    private record LineExamKey(UUID lineId, UUID examId) {
    }

    private record UnitPriceKey(
            long listPriceVnd,
            long promotionDiscountVnd,
            long voucherDiscountVnd,
            long amountDueVnd
    ) {
    }

    private record OrderDetailHeader(
            ProductType productType,
            UUID examId,
            Integer examVersionNo,
            UUID bundleId,
            Integer bundleVersionNo,
            String productCode,
            String productName,
            List<String> optionCodes,
            long listPriceVnd,
            UUID promotionId,
            long promotionDiscountVnd,
            int attemptsGranted,
            Map<String, Object> benefits
    ) {
    }
}
