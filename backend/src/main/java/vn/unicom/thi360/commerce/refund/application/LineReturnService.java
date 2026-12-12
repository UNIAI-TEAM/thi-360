package vn.unicom.thi360.commerce.refund.application;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService.LineGrantChange;
import vn.unicom.thi360.commerce.entitlement.domain.EntitlementGrant;
import vn.unicom.thi360.commerce.entitlement.infrastructure.EntitlementGrantRepository;
import vn.unicom.thi360.commerce.order.domain.OrderHistory;
import vn.unicom.thi360.commerce.order.domain.OrderState;
import vn.unicom.thi360.commerce.order.domain.PaymentMethod;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrder;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderLine;
import vn.unicom.thi360.commerce.order.domain.PurchaseOrderUnit;
import vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderLineRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderUnitRepository;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.refund.api.CreateLineReturnRequest;
import vn.unicom.thi360.commerce.refund.api.LineReturnActionRequest;
import vn.unicom.thi360.commerce.refund.api.LineReturnQuote;
import vn.unicom.thi360.commerce.refund.api.LineReturnView;
import vn.unicom.thi360.commerce.refund.application.RefundService.ApiGatewaySubmission;
import vn.unicom.thi360.commerce.refund.domain.OrderLineReturn;
import vn.unicom.thi360.commerce.refund.domain.OrderLineReturnState;
import vn.unicom.thi360.commerce.refund.domain.OrderLineReturnUnit;
import vn.unicom.thi360.commerce.refund.domain.Refund;
import vn.unicom.thi360.commerce.refund.infrastructure.OrderLineReturnRepository;
import vn.unicom.thi360.commerce.refund.infrastructure.OrderLineReturnUnitRepository;
import vn.unicom.thi360.commerce.refund.infrastructure.RefundRepository;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.idempotency.IdempotentCommand;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;

@Service
public class LineReturnService {

    public static final String AUDIT_TARGET_TYPE = "LINE_RETURN";

    private static final int MIN_UNITS = 1;
    private static final int MAX_UNITS = 10;

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final PurchaseOrderLineRepository purchaseOrderLineRepository;
    private final PurchaseOrderUnitRepository purchaseOrderUnitRepository;
    private final OrderHistoryRepository orderHistoryRepository;
    private final PaymentRepository paymentRepository;
    private final RefundRepository refundRepository;
    private final OrderLineReturnRepository lineReturnRepository;
    private final OrderLineReturnUnitRepository lineReturnUnitRepository;
    private final EntitlementGrantRepository entitlementGrantRepository;
    private final EntitlementGrantService entitlementGrantService;
    private final RefundDecisions decisions;
    private final RefundService refundService;
    private final UnitBalances unitBalances;
    private final IdempotentCommand idempotentCommand;
    private final CurrentUserProvider currentUserProvider;
    private final AuditRecorder auditRecorder;
    private final TransactionTemplate txTemplate;
    private final TransactionTemplate readOnlyTx;
    private final Clock clock;

    public LineReturnService(
            PurchaseOrderRepository purchaseOrderRepository,
            PurchaseOrderLineRepository purchaseOrderLineRepository,
            PurchaseOrderUnitRepository purchaseOrderUnitRepository,
            OrderHistoryRepository orderHistoryRepository,
            PaymentRepository paymentRepository,
            RefundRepository refundRepository,
            OrderLineReturnRepository lineReturnRepository,
            OrderLineReturnUnitRepository lineReturnUnitRepository,
            EntitlementGrantRepository entitlementGrantRepository,
            EntitlementGrantService entitlementGrantService,
            RefundDecisions decisions,
            RefundService refundService,
            UnitBalances unitBalances,
            IdempotentCommand idempotentCommand,
            CurrentUserProvider currentUserProvider,
            AuditRecorder auditRecorder,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.purchaseOrderLineRepository = Objects.requireNonNull(purchaseOrderLineRepository);
        this.purchaseOrderUnitRepository = Objects.requireNonNull(purchaseOrderUnitRepository);
        this.orderHistoryRepository = Objects.requireNonNull(orderHistoryRepository);
        this.paymentRepository = Objects.requireNonNull(paymentRepository);
        this.refundRepository = Objects.requireNonNull(refundRepository);
        this.lineReturnRepository = Objects.requireNonNull(lineReturnRepository);
        this.lineReturnUnitRepository = Objects.requireNonNull(lineReturnUnitRepository);
        this.entitlementGrantRepository = Objects.requireNonNull(entitlementGrantRepository);
        this.entitlementGrantService = Objects.requireNonNull(entitlementGrantService);
        this.decisions = Objects.requireNonNull(decisions);
        this.refundService = Objects.requireNonNull(refundService);
        this.unitBalances = Objects.requireNonNull(unitBalances);
        this.idempotentCommand = Objects.requireNonNull(idempotentCommand);
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
        PlatformTransactionManager txMgr = Objects.requireNonNull(transactionManager);
        this.txTemplate = new TransactionTemplate(txMgr);
        TransactionTemplate ro = new TransactionTemplate(txMgr);
        ro.setReadOnly(true);
        this.readOnlyTx = ro;
        this.clock = Objects.requireNonNull(clock);
    }

    public LineReturnQuote returnQuote(String orderCode, UUID lineId, Integer requestedUnits) {
        if (requestedUnits != null && (requestedUnits < MIN_UNITS || requestedUnits > MAX_UNITS)) {
            throw new ValidationException(
                    "VALIDATION_FAILED",
                    null,
                    List.of(new FieldError("units", "RANGE", "units must be between 1 and 10")));
        }
        String normalizedCode = normalizeOrderCode(orderCode);
        return readOnlyTx.execute(status -> {
            PurchaseOrder order = purchaseOrderRepository.findByCode(normalizedCode)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
            PurchaseOrderLine line = findLine(order.getId(), lineId);

            List<PurchaseOrderUnit> unreturnedDesc = findUnreturnedUnitsDesc(line.getId());
            int maxByAttempts = computeMaxReturnableByAttempts(order, line);
            int maxUnits = Math.min(unreturnedDesc.size(), maxByAttempts);

            String blockedBy = resolveBlockedBy(order);
            if (blockedBy != null) {
                return new LineReturnQuote(maxUnits, List.of(), 0L, blockedBy);
            }

            int targetUnits = requestedUnits != null
                    ? Math.min(requestedUnits, maxUnits)
                    : Math.min(1, maxUnits);
            List<PurchaseOrderUnit> selected = unreturnedDesc.subList(0, targetUnits);
            List<Integer> ordinals = selected.stream().map(PurchaseOrderUnit::getOrdinal).toList();
            Map<UUID, Long> balances = unitBalances.of(order.getId());
            long amountVnd = selected.stream()
                    .mapToLong(unit -> Math.max(0L, balances.getOrDefault(unit.getId(), 0L)))
                    .sum();
            return new LineReturnQuote(maxUnits, ordinals, amountVnd, null);
        });
    }

    public LineReturnView createReturn(
            String orderCode,
            UUID lineId,
            String idempotencyKey,
            CreateLineReturnRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        String normalizedCode = normalizeOrderCode(orderCode);
        String requiredKey = idempotentCommand.requireKey(idempotencyKey);

        AtomicBoolean freshlyCreated = new AtomicBoolean(false);
        CreateTx1Outcome tx1 = idempotentCommand.execute(
                requiredKey,
                "line-return.create",
                normalizedCode + ":" + lineId,
                request,
                CreateTx1Outcome.class,
                () -> createReturnTx1(normalizedCode, lineId, actor, requiredKey, request, freshlyCreated));

        if (freshlyCreated.get() && tx1.gatewaySubmission() != null) {
            refundService.executeApiRefundGateway(tx1.gatewaySubmission());
        }
        return loadView(tx1.returnId());
    }

    public LineReturnView cancel(UUID returnId, LineReturnActionRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        String trimmedReason = request.reason().trim();
        return txTemplate.execute(status -> {
            UUID orderId = lineReturnRepository.findOrderIdById(returnId)
                    .orElseThrow(() -> new NotFoundException("LINE_RETURN_NOT_FOUND", null));
            PurchaseOrder order = purchaseOrderRepository.lockById(orderId)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
            paymentRepository.lockAllByOrderIdOrderByAttemptSeqAsc(order.getId());
            OrderLineReturn lineReturn = lineReturnRepository.lockById(returnId)
                    .orElseThrow(() -> new NotFoundException("LINE_RETURN_NOT_FOUND", null));

            if (lineReturn.getState() != OrderLineReturnState.WAITING_MANUAL) {
                throw new ConflictException("LINE_RETURN_NOT_CANCELLABLE");
            }
            PurchaseOrderLine line = findLine(order.getId(), lineReturn.getLineId());
            int attemptsToRestore = Math.multiplyExact(lineReturn.getUnits(), line.getAttemptsPerUnit());

            if (lineReturn.getDecisionId() != null) {
                decisions.close(lineReturn.getDecisionId(), actor.id(), trimmedReason);
            }
            List<LineGrantChange> restored = entitlementGrantService.restoreForLine(line.getId(), attemptsToRestore);
            recordGrantRestoredAudits(order.getId(), lineReturn.getId(), restored);

            lineReturn.markCancelled();
            lineReturnRepository.saveAndFlush(lineReturn);

            Map<String, Object> auditAfter = new LinkedHashMap<>();
            auditAfter.put("orderCode", order.getCode());
            auditAfter.put("lineId", line.getId().toString());
            auditAfter.put("units", lineReturn.getUnits());
            auditAfter.put("amountVnd", lineReturn.getAmountVnd());
            auditAfter.put("state", lineReturn.getState().name());
            if (lineReturn.getDecisionId() != null) {
                auditAfter.put("decisionId", lineReturn.getDecisionId().toString());
            }
            auditRecorder.record(AuditEvent.builder("commerce", AuditEvent.ACTION_LINE_RETURN_CANCELLED)
                    .target(AUDIT_TARGET_TYPE, lineReturn.getId().toString(), order.getCode())
                    .reason(trimmedReason)
                    .after(auditAfter)
                    .build());

            return toView(lineReturn);
        });
    }

    public LineReturnView restoreAttempts(UUID returnId, LineReturnActionRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrentUser();
        String trimmedReason = request.reason().trim();
        return txTemplate.execute(status -> {
            UUID orderId = lineReturnRepository.findOrderIdById(returnId)
                    .orElseThrow(() -> new NotFoundException("LINE_RETURN_NOT_FOUND", null));
            PurchaseOrder order = purchaseOrderRepository.lockById(orderId)
                    .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
            paymentRepository.lockAllByOrderIdOrderByAttemptSeqAsc(order.getId());
            OrderLineReturn lineReturn = lineReturnRepository.lockById(returnId)
                    .orElseThrow(() -> new NotFoundException("LINE_RETURN_NOT_FOUND", null));

            if (lineReturn.getState() != OrderLineReturnState.REVERSED) {
                throw new ConflictException("LINE_RETURN_NOT_RESTORABLE");
            }
            if (lineReturn.getAttemptsRestoredAt() != null) {
                return toView(lineReturn);
            }
            if (order.getState() == OrderState.REFUNDED) {
                throw new ConflictException("LINE_RETURN_NOT_RESTORABLE");
            }

            PurchaseOrderLine line = findLine(order.getId(), lineReturn.getLineId());
            int attemptsToRestore = Math.multiplyExact(lineReturn.getUnits(), line.getAttemptsPerUnit());
            List<LineGrantChange> restored = entitlementGrantService.restoreForLine(line.getId(), attemptsToRestore);

            lineReturn.markAttemptsRestored(actor.id(), trimmedReason, clock.instant().truncatedTo(ChronoUnit.MICROS));
            lineReturnRepository.saveAndFlush(lineReturn);
            recordGrantRestoredAudits(order.getId(), lineReturn.getId(), restored);

            return toView(lineReturn);
        });
    }

    private CreateTx1Outcome createReturnTx1(
            String normalizedCode,
            UUID lineId,
            CurrentUser actor,
            String requiredKey,
            CreateLineReturnRequest request,
            AtomicBoolean freshlyCreated) {
        String trimmedReason = request.reason().trim();

        // Lock order (B3): purchase_order -> payment -> entitlement (exam_id unsigned ASC) -> entitlement_grant.
        PurchaseOrder order = purchaseOrderRepository.lockByCode(normalizedCode)
                .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));

        Optional<OrderLineReturn> existingByKey =
                lineReturnRepository.findByOrderIdAndIdempotencyKey(order.getId(), requiredKey);
        if (existingByKey.isPresent()) {
            OrderLineReturn existing = existingByKey.get();
            if (!existing.getLineId().equals(lineId)
                    || existing.getUnits() != request.units()
                    || !existing.getReason().equals(trimmedReason)) {
                throw new ConflictException("IDEMPOTENCY_KEY_REUSED");
            }
            return new CreateTx1Outcome(existing.getId(), null);
        }

        List<Payment> payments = paymentRepository.lockAllByOrderIdOrderByAttemptSeqAsc(order.getId());
        PurchaseOrderLine line = findLine(order.getId(), lineId);
        if (order.getState() != OrderState.FULFILLED) {
            throw new ConflictException("ORDER_NOT_FULFILLED");
        }

        Payment principalPayment = null;
        if (order.getPaymentMethod() != PaymentMethod.FREE) {
            principalPayment = findPrincipalSucceededPayment(payments)
                    .orElseThrow(() -> new ConflictException("REFUND_PAYMENT_NOT_SUCCEEDED"));
            if (refundRepository.requiresReconciliation(principalPayment.getId())
                    || decisions.needsSourceReview(principalPayment.getId())) {
                throw new ConflictException("REFUND_RECONCILIATION_REQUIRED");
            }
            if (decisions.hasUnsettledDecisionForLineReturn(principalPayment.getId())) {
                throw new ConflictException("REFUND_PREVIOUS_DECISION_UNSETTLED");
            }
            if (refundRepository.existsActiveByPaymentId(principalPayment.getId())) {
                throw new ConflictException("REFUND_ACTIVE_EXISTS");
            }
        }

        List<PurchaseOrderUnit> unreturnedDesc = findUnreturnedUnitsDesc(line.getId());
        if (unreturnedDesc.size() < request.units()) {
            throw new ConflictException("REFUND_UNITS_EXCEED_UNUSED");
        }
        List<PurchaseOrderUnit> selectedUnits = unreturnedDesc.subList(0, request.units());

        Map<UUID, Long> balances = unitBalances.of(order.getId());
        long amountVnd = 0L;
        for (PurchaseOrderUnit unit : selectedUnits) {
            long bal = balances.getOrDefault(unit.getId(), 0L);
            if (bal < 0L) {
                throw new IllegalStateException("Negative balance for unit " + unit.getId());
            }
            amountVnd += bal;
        }

        long succeededSumBefore = 0L;
        if (amountVnd > 0L) {
            if (principalPayment == null) {
                throw new ConflictException("REFUND_PAYMENT_NOT_SUCCEEDED");
            }
            succeededSumBefore = refundRepository.sumSucceededAmountByPaymentId(principalPayment.getId());
            long activeSum = refundRepository.sumActiveAmountByPaymentId(principalPayment.getId());
            long refundable = principalPayment.getAmountVnd() - succeededSumBefore - activeSum;
            if (amountVnd > refundable) {
                throw new ConflictException("REFUND_AMOUNT_EXCEEDED");
            }
            if (!StringUtils.hasText(principalPayment.getVnpCreateDate())) {
                throw new IllegalStateException("Payment " + principalPayment.getId() + " is missing vnpCreateDate");
            }
        }

        int attemptsPerExam = Math.multiplyExact(request.units(), line.getAttemptsPerUnit());
        entitlementGrantService.revokeForLine(line.getId(), attemptsPerExam);

        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        UUID returnId = Ids.newId();
        List<Integer> ordinals = selectedUnits.stream().map(PurchaseOrderUnit::getOrdinal).toList();

        if (amountVnd == 0L) {
            OrderLineReturn lineReturn = OrderLineReturn.createZeroAmountCompleted(
                    returnId, order.getId(), line.getId(), request.units(), trimmedReason, actor.id(), now, requiredKey);
            lineReturnRepository.saveAndFlush(lineReturn);
            saveReturnUnits(returnId, line.getId(), ordinals);
            recordLineReturnCreatedAudit(order, lineReturn, ordinals);

            if (order.getPaymentMethod() == PaymentMethod.FREE) {
                int totalUnits = purchaseOrderUnitRepository.findByOrderIdOrdered(order.getId()).size();
                long heldUnits = lineReturnUnitRepository.countHeldUnitsByOrderId(order.getId());
                if (totalUnits > 0 && heldUnits >= totalUnits && order.getState() != OrderState.REFUNDED) {
                    OrderState prevState = order.getState();
                    order.markRefunded(now);
                    purchaseOrderRepository.save(order);
                    orderHistoryRepository.save(new OrderHistory(
                            Ids.newId(),
                            order.getId(),
                            prevState,
                            OrderState.REFUNDED,
                            actor.username(),
                            "REFUNDED:LINE_RETURN:" + returnId,
                            now));
                }
            }
            freshlyCreated.set(true);
            return new CreateTx1Outcome(returnId, null);
        }

        RefundDecisions.Decision decision = decisions.createLineReturnClaimAndDecision(
                principalPayment.getId(), returnId, amountVnd, actor.id(), trimmedReason, now);
        OrderLineReturn lineReturn = OrderLineReturn.createProcessing(
                returnId, order.getId(), line.getId(), request.units(), amountVnd,
                trimmedReason, actor.id(), now, requiredKey, decision.id());
        lineReturnRepository.saveAndFlush(lineReturn);
        saveReturnUnits(returnId, line.getId(), ordinals);
        recordLineReturnCreatedAudit(order, lineReturn, ordinals);

        UUID refundId = Ids.newId();
        String vnpRequestId = Ids.newId().toString().replace("-", "");
        String scopedRefundKey = actor.id() + ":" + principalPayment.getId() + ":line-return:" + returnId;
        Refund refund = Refund.createApiProcessing(
                refundId,
                vnpRequestId,
                principalPayment.getId(),
                order.getId(),
                amountVnd,
                trimmedReason,
                actor.username(),
                actor.id(),
                now,
                scopedRefundKey);
        refund.bindDecision(decision.id());
        refundRepository.saveAndFlush(refund);
        MoneyAudit.refund(auditRecorder, AuditEvent.Operation.REFUND_REQUESTED, refund, refundId);

        freshlyCreated.set(true);
        return new CreateTx1Outcome(
                returnId,
                new ApiGatewaySubmission(
                        refundId,
                        vnpRequestId,
                        principalPayment.getTxnRef(),
                        principalPayment.getVnpTransactionNo(),
                        principalPayment.getVnpCreateDate(),
                        amountVnd,
                        principalPayment.getAmountVnd(),
                        succeededSumBefore,
                        order.getId(),
                        principalPayment.getId(),
                        order.getCode(),
                        actor.username()));
    }

    private void saveReturnUnits(UUID returnId, UUID lineId, List<Integer> ordinals) {
        List<OrderLineReturnUnit> rows = new ArrayList<>(ordinals.size());
        for (Integer ordinal : ordinals) {
            rows.add(new OrderLineReturnUnit(returnId, lineId, ordinal));
        }
        lineReturnUnitRepository.saveAllAndFlush(rows);
    }

    private void recordLineReturnCreatedAudit(PurchaseOrder order, OrderLineReturn lineReturn, List<Integer> ordinals) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("orderCode", order.getCode());
        after.put("lineId", lineReturn.getLineId().toString());
        after.put("units", lineReturn.getUnits());
        after.put("ordinals", ordinals);
        after.put("amountVnd", lineReturn.getAmountVnd());
        after.put("state", lineReturn.getState().name());
        if (lineReturn.getDecisionId() != null) {
            after.put("decisionId", lineReturn.getDecisionId().toString());
        }
        auditRecorder.record(AuditEvent.builder("commerce", AuditEvent.ACTION_LINE_RETURN_CREATED)
                .target(AUDIT_TARGET_TYPE, lineReturn.getId().toString(), order.getCode())
                .reason(lineReturn.getReason())
                .after(after)
                .build());
    }

    private void recordGrantRestoredAudits(UUID orderId, UUID lineReturnId, List<LineGrantChange> restored) {
        for (LineGrantChange change : restored) {
            auditRecorder.record(AuditEvent.Operation.GRANT_RESTORED.on(change.grantId(), lineReturnId)
                    .reason("OPERATOR_REASON_PROVIDED")
                    .after(Map.of(
                            "orderId", orderId,
                            "examId", change.examId(),
                            "sourceResultId", lineReturnId,
                            "attempts", change.attempts()))
                    .build());
        }
    }

    private PurchaseOrderLine findLine(UUID orderId, UUID lineId) {
        return purchaseOrderLineRepository.findByOrderIdOrderByPositionAsc(orderId).stream()
                .filter(l -> l.getId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("ORDER_LINE_NOT_FOUND", null));
    }

    private List<PurchaseOrderUnit> findUnreturnedUnitsDesc(UUID lineId) {
        Set<Integer> held = lineReturnUnitRepository.findHeldOrdinalsByLineId(lineId);
        return purchaseOrderUnitRepository.findByLineIdOrderByOrdinalAsc(lineId).stream()
                .filter(u -> !held.contains(u.getOrdinal()))
                .sorted(Comparator.comparingInt(PurchaseOrderUnit::getOrdinal).reversed())
                .toList();
    }

    private int computeMaxReturnableByAttempts(PurchaseOrder order, PurchaseOrderLine line) {
        if (order.getState() != OrderState.FULFILLED) {
            return 0;
        }
        List<EntitlementGrant> grants = entitlementGrantRepository.findByOrderLineIdOrderByExamIdAscIdAsc(line.getId());
        if (grants.isEmpty()) {
            return 0;
        }
        int minUnits = Integer.MAX_VALUE;
        for (EntitlementGrant grant : grants) {
            int unitsForGrant = grant.isRefunded() ? 0 : Math.max(0, grant.attemptsLeft() / line.getAttemptsPerUnit());
            if (unitsForGrant < minUnits) {
                minUnits = unitsForGrant;
            }
        }
        return minUnits == Integer.MAX_VALUE ? 0 : minUnits;
    }

    private String resolveBlockedBy(PurchaseOrder order) {
        if (order.getState() != OrderState.FULFILLED) {
            return "ORDER_NOT_FULFILLED";
        }
        if (order.getPaymentMethod() == PaymentMethod.FREE) {
            return null;
        }
        Optional<Payment> principalOpt = findPrincipalSucceededPayment(
                paymentRepository.findByOrderIdOrderByCreatedAtDesc(order.getId()));
        if (principalOpt.isEmpty()) {
            return "REFUND_PAYMENT_NOT_SUCCEEDED";
        }
        UUID paymentId = principalOpt.get().getId();
        if (refundRepository.requiresReconciliation(paymentId) || decisions.needsSourceReview(paymentId)) {
            return "REFUND_RECONCILIATION_REQUIRED";
        }
        if (decisions.hasUnsettledDecisionForLineReturn(paymentId)) {
            return "REFUND_PREVIOUS_DECISION_UNSETTLED";
        }
        if (refundRepository.existsActiveByPaymentId(paymentId)) {
            return "REFUND_ACTIVE_EXISTS";
        }
        return null;
    }

    private static Optional<Payment> findPrincipalSucceededPayment(List<Payment> payments) {
        return payments.stream()
                .filter(p -> p.getState() == PaymentState.SUCCEEDED && !p.isDuplicate())
                .findFirst();
    }

    private LineReturnView loadView(UUID returnId) {
        return readOnlyTx.execute(status -> {
            OrderLineReturn lineReturn = lineReturnRepository.findById(returnId)
                    .orElseThrow(() -> new NotFoundException("LINE_RETURN_NOT_FOUND", null));
            return toView(lineReturn);
        });
    }

    private LineReturnView toView(OrderLineReturn lineReturn) {
        List<Integer> ordinals = lineReturnUnitRepository.findOrdinalsByReturnIdDesc(lineReturn.getId());
        UUID refundId = lineReturn.getDecisionId() == null
                ? null
                : refundRepository.findLatestIdByDecisionId(lineReturn.getDecisionId()).orElse(null);
        return new LineReturnView(
                lineReturn.getId(),
                lineReturn.getLineId(),
                ordinals,
                lineReturn.getAmountVnd(),
                LineReturnView.State.valueOf(lineReturn.getState().name()),
                lineReturn.getDecisionId(),
                refundId,
                lineReturn.getCreatedAt(),
                lineReturn.getAttemptsRestoredAt());
    }

    private static String normalizeOrderCode(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private record CreateTx1Outcome(UUID returnId, ApiGatewaySubmission gatewaySubmission) {
    }
}
