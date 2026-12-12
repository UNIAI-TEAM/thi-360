package vn.unicom.thi360.commerce.refund.application;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.payment.domain.Payment;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository;
import vn.unicom.thi360.commerce.refund.domain.RefundKind;
import vn.unicom.thi360.commerce.refund.infrastructure.RefundRepository;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.web.AppMessages;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.support.intake.spi.SupportCaseChanges;

@Service
public class RefundDecisions {
    public record Claim(UUID id, String sourceType, UUID sourceCaseId, long ceilingVnd) {}
    public record Decision(UUID id, UUID verifiedClaimId, long amountVnd, UUID previousId) {}
    public record Summary(UUID paymentId, long collectedAmountVnd, long refundedAmountVnd,
                          long heldAmountVnd, long availableAmountVnd, boolean requiresReconciliation,
                          List<Claim> claims, List<Decision> decisions) {}

    private final JdbcClient db;
    private final PurchaseOrderRepository orders;
    private final PaymentRepository payments;
    private final RefundRepository refunds;
    private final CurrentUserProvider users;
    private final AuditRecorder audit;
    private final Clock clock;
    private final SupportCaseChanges tickets;
    private final OperationsAccess access;
    private final AppMessages messages;

    public RefundDecisions(JdbcClient db, PurchaseOrderRepository orders, PaymentRepository payments,
                           RefundRepository refunds, CurrentUserProvider users, AuditRecorder audit, Clock clock,
                           SupportCaseChanges tickets, OperationsAccess access, AppMessages messages) {
        this.db = db;
        this.orders = orders;
        this.payments = payments;
        this.refunds = refunds;
        this.users = users;
        this.audit = audit;
        this.clock = clock;
        this.tickets = tickets;
        this.access = access;
        this.messages = messages;
    }

    /** Chỉ đọc: không khóa đơn và khoản thu để IPN, hoàn tiền và cấp quyền không phải chờ. */
    @Transactional(readOnly = true)
    public Summary list(String code, UUID id) {
        var order = orders.findByCode(code.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
        Payment payment = payments.findById(id)
                .filter(p -> p.getOrderId().equals(order.getId()))
                .orElseThrow(() -> new NotFoundException("ORDER_PAYMENT_NOT_FOUND", null));
        return summary(payment);
    }

    private Payment lockPayment(String code, UUID id) {
        var order = orders.lockByCode(code.trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new NotFoundException("ORDER_NOT_FOUND", null));
        return payments.lockAllByOrderIdOrderByAttemptSeqAsc(order.getId()).stream()
                .filter(p -> p.getId().equals(id)).findFirst()
                .orElseThrow(() -> new NotFoundException("ORDER_PAYMENT_NOT_FOUND", null));
    }

    private Summary summary(Payment p) {
        UUID id = p.getId();
        var claims = db.sql("""
                SELECT id,source_type,source_case_id,ceiling_vnd FROM commerce.verified_refund_claim
                WHERE payment_id=? ORDER BY verified_at,id
                """).param(id).query(Claim.class).list();
        var decisions = db.sql("""
                SELECT id,verified_claim_id,amount_vnd,previous_id FROM commerce.refund_decision
                WHERE payment_id=? ORDER BY approved_at,id
                """).param(id).query(Decision.class).list();
        long received = p.getState() == PaymentState.SUCCEEDED ? p.getAmountVnd() : 0;
        long refunded = refunds.sumSucceededAmountByPaymentId(id);
        long activeRefunds = refunds.sumActiveAmountByPaymentId(id);
        long uncommandedDecisions = db.sql("""
                SELECT COALESCE(SUM(d.amount_vnd), 0) FROM commerce.refund_decision d
                WHERE d.payment_id=? AND d.closed_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM commerce.refund r WHERE r.decision_id=d.id)
                """).param(id).query(Long.class).single();
        long waitingManualLineReturns = db.sql("""
                SELECT COALESCE(SUM(r.amount_vnd), 0)
                FROM commerce.order_line_return r
                JOIN commerce.refund_decision d ON d.id = r.decision_id
                WHERE d.payment_id=? AND r.state = 'WAITING_MANUAL'
                  AND NOT EXISTS (
                      SELECT 1 FROM commerce.refund rf
                      WHERE rf.decision_id = d.id AND rf.state IN ('PROCESSING', 'UNKNOWN')
                  )
                """).param(id).query(Long.class).single();
        long held = activeRefunds + uncommandedDecisions + waitingManualLineReturns;
        boolean review = refunds.requiresReconciliation(id) || needsSourceReview(id);
        long available = review || held > 0 ? 0 : Math.max(0L, received - refunded);
        return new Summary(id, received, refunded, held, available, review, claims, decisions);
    }

    /**
     * Lệnh hoàn tạo trước khi có quyết định (decision_id NULL) chưa rõ căn cứ nên cần đối soát nguồn.
     * Chỉ lệnh cũ FAILED đã xác minh bị từ chối (verified_decline) mới chắc chắn không chuyển tiền nên
     * không chặn; FAILED đánh tay hoặc đổi từ SUCCEEDED vẫn cần đối soát.
     */
    boolean needsSourceReview(UUID paymentId) {
        return db.sql("""
                SELECT EXISTS(SELECT FROM commerce.refund WHERE payment_id=? AND decision_id IS NULL
                    AND NOT verified_decline)
                    OR EXISTS(SELECT FROM commerce.refund_source_finding WHERE payment_id=?
                    GROUP BY canonical_case_id HAVING min(ceiling_vnd)<>max(ceiling_vnd)
                    OR min(original_txn_ref)<>max(original_txn_ref))
                """).params(paymentId,paymentId).query(Boolean.class).single();
    }

    @Transactional
    public Decision approve(String code, UUID paymentId, UUID claimId, UUID sourceCase, long amount, UUID previous,
                            UUID ticketId, String reason) {
        Payment p = lockPayment(code, paymentId);
        if (sourceCase != null) sourceCase = resolveDocument(p, sourceCase);
        final UUID canonicalCase = sourceCase;
        Summary summary = summary(p);
        var matching = summary.claims().stream()
                .filter(c -> claimId == null || c.id().equals(claimId))
                .filter(c -> canonicalCase == null || c.sourceCaseId().equals(canonicalCase)).toList();
        if ((claimId == null && sourceCase == null) || matching.size() != 1) {
            throw new ConflictException("REFUND_CLAIM_NOT_VERIFIED");
        }
        Claim claim = matching.getFirst();
        var same = summary.decisions().stream().filter(d -> d.verifiedClaimId().equals(claim.id())).findFirst();
        if (same.isPresent()) {
            if (same.get().amountVnd() != amount || !Objects.equals(previous, same.get().previousId())) {
                throw new ConflictException("REFUND_DECISION_MISMATCH");
            }
            linkTicket(p, same.get(), ticketId);
            return same.get();
        }
        if (summary.requiresReconciliation()) throw new ConflictException("REFUND_RECONCILIATION_REQUIRED");
        if (hasBlockingLineReturn(p.getId(), null)) throw new ConflictException("REFUND_BLOCKED_BY_LINE_RETURN");
        if (summary.heldAmountVnd() > 0) throw new ConflictException("REFUND_ACTIVE_EXISTS");
        if (amount <= 0 || amount > claim.ceilingVnd() || amount > summary.availableAmountVnd()) {
            throw new ConflictException("REFUND_AMOUNT_EXCEEDED");
        }
        if (!chainsFromLatest(summary.decisions(), previous)) {
            throw new ConflictException("REFUND_PREVIOUS_DECISION_REQUIRED");
        }
        if (previous != null && !db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM commerce.refund_decision d
                    JOIN commerce.verified_refund_claim c ON c.id = d.verified_claim_id
                    WHERE d.id=?
                      AND (
                          d.closed_at IS NOT NULL
                          OR EXISTS (SELECT 1 FROM commerce.refund r WHERE r.decision_id=d.id AND r.state='SUCCEEDED')
                          OR (c.source_type <> 'LINE_RETURN'
                              AND EXISTS (SELECT 1 FROM commerce.refund r WHERE r.decision_id=d.id AND r.verified_decline))
                      )
                )
                """).param(previous).query(Boolean.class).single()) {
            throw new ConflictException("REFUND_PREVIOUS_DECISION_UNSETTLED");
        }
        Decision decision = new Decision(Ids.newId(), claim.id(), amount, previous);
        db.sql("""
                INSERT INTO commerce.refund_decision
                (id,payment_id,verified_claim_id,amount_vnd,approved_by,approved_at,previous_id)
                VALUES (?,?,?,?,?,?,?)
                """).params(decision.id(),paymentId,claim.id(),amount,users.requireCurrentUser().id(),
                        Timestamp.from(clock.instant())).param(7, previous, Types.OTHER).update();
        audit.record(AuditEvent.builder("commerce", "REFUND_DECISION_APPROVED")
                .target("REFUND_DECISION", decision.id().toString(), null).reason(reason).build());
        linkTicket(p, decision, ticketId);
        return decision;
    }

    /**
     * The first decision has no predecessor; every later one names an existing decision that nothing
     * else has replaced yet.
     */
    private static boolean chainsFromLatest(List<Decision> decisions, UUID previous) {
        if (decisions.isEmpty()) return previous == null;
        if (previous == null) return false;
        boolean exists = decisions.stream().anyMatch(d -> d.id().equals(previous));
        boolean replaced = decisions.stream().anyMatch(d -> previous.equals(d.previousId()));
        return exists && !replaced;
    }

    private void linkTicket(Payment payment, Decision decision, UUID id) {
        if (id == null) return;
        var ticket = tickets.lock(id);
        if (ticket.queueId() == null || !access.queues(access.currentSession(), OperationsAccess.QueueAction.MODIFY)
                .contains(ticket.queueId())) throw new ForbiddenException();
        if (!orders.findById(payment.getOrderId()).orElseThrow().getUserId().equals(ticket.ownerId())) {
            throw new NotFoundException("TICKET_NOT_FOUND", null);
        }
        int linked = db.sql("""
                INSERT INTO commerce.refund_decision_ticket(decision_id,ticket_id,linked_by,linked_at)
                VALUES (?,?,?,?) ON CONFLICT DO NOTHING
                """).params(decision.id(), id, users.requireCurrentUser().id(), Timestamp.from(clock.instant())).update();
        if (linked > 0) audit.record(AuditEvent.builder("commerce", "REFUND_DECISION_TICKET_LINKED")
                .target("REFUND_DECISION", decision.id().toString(), null)
                .after(Map.of("ticketId", id.toString())).build());
    }

    private record Finding(UUID canonicalCaseId, String originalTxnRef, long ceilingVnd, Timestamp verifiedAt) {}

    private UUID resolveDocument(Payment payment, UUID documentId) {
        var match = db.sql("""
                SELECT canonical_case_id,original_txn_ref,ceiling_vnd,verified_at FROM commerce.refund_source_finding
                WHERE document_id=? AND payment_id=?
                """).params(documentId, payment.getId()).query(Finding.class).optional();
        if (match.isEmpty()) return documentId;
        Finding finding = match.get();
        if (payment.getState() != PaymentState.SUCCEEDED || !payment.getTxnRef().equals(finding.originalTxnRef())
                || finding.ceilingVnd() > payment.getAmountVnd()) {
            throw new ConflictException("REFUND_CLAIM_NOT_VERIFIED");
        }
        if (db.sql("""
                SELECT EXISTS (SELECT FROM commerce.refund_source_finding
                WHERE payment_id=? AND canonical_case_id=? AND (ceiling_vnd<>? OR original_txn_ref<>?))
                """).params(payment.getId(), finding.canonicalCaseId(), finding.ceilingVnd(), finding.originalTxnRef())
                .query(Boolean.class).single()) throw new ConflictException("REFUND_CLAIM_AMBIGUOUS");
        db.sql("""
                INSERT INTO commerce.verified_refund_claim(id,payment_id,source_type,source_case_id,ceiling_vnd,verified_at)
                VALUES (?,?,'VERIFIED_SYSTEM_FAULT',?,?,?)
                ON CONFLICT (payment_id,source_type,source_case_id) DO NOTHING
                """).params(Ids.newId(), payment.getId(), finding.canonicalCaseId(), finding.ceilingVnd(),
                        finding.verifiedAt()).update();
        return finding.canonicalCaseId();
    }

    Decision require(UUID paymentId, UUID id, long amount) {
        if (id == null) {
            String msg = messages.get("REFUND_SYSTEM_ERROR_NOT_VERIFIED");
            throw new BusinessRuleException("REFUND_SYSTEM_ERROR_NOT_VERIFIED", msg,
                    List.of(new FieldError("decisionId", "REFUND_SYSTEM_ERROR_NOT_VERIFIED", msg)));
        }
        Decision decision = db.sql("""
                SELECT id,verified_claim_id,amount_vnd,previous_id FROM commerce.refund_decision
                WHERE payment_id=? AND id=? FOR UPDATE
                """).params(paymentId,id).query(Decision.class).optional()
                .orElseThrow(() -> new ConflictException("REFUND_DECISION_MISMATCH"));
        if (decision.amountVnd() != amount) throw new ConflictException("REFUND_DECISION_MISMATCH");
        return decision;
    }

    Optional<UUID> command(UUID decisionId, RefundKind kind) {
        return db.sql("SELECT id FROM commerce.refund WHERE decision_id=? AND kind=?")
                .params(decisionId,kind.name()).query(UUID.class).optional();
    }

    boolean manualAllowed(UUID decisionId, String reference, long amount) {
        return db.sql("""
                SELECT EXISTS (SELECT FROM commerce.verified_manual_settlement s
                JOIN commerce.refund_decision d ON d.id=s.decision_id AND d.closed_at IS NULL
                JOIN commerce.refund r ON r.decision_id=s.decision_id AND r.kind='API' AND r.state='FAILED'
                WHERE s.decision_id=? AND s.external_ref=? AND s.amount_vnd=? AND r.verified_decline
                AND NOT EXISTS (SELECT FROM commerce.money_transition m WHERE m.refund_id=r.id AND m.kind='REFUND'))
                """).params(decisionId,reference,amount).query(Boolean.class).single();
    }

    boolean hasBlockingLineReturn(UUID paymentId, UUID excludedDecisionId) {
        if (excludedDecisionId == null) {
            return db.sql("""
                    SELECT EXISTS (
                        SELECT 1 FROM commerce.order_line_return r
                        JOIN commerce.refund_decision d ON d.id = r.decision_id
                        WHERE d.payment_id=? AND r.state IN ('PROCESSING', 'WAITING_MANUAL')
                    )
                    """).param(paymentId).query(Boolean.class).single();
        }
        return db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM commerce.order_line_return r
                    JOIN commerce.refund_decision d ON d.id = r.decision_id
                    WHERE d.payment_id=? AND r.state IN ('PROCESSING', 'WAITING_MANUAL')
                      AND r.decision_id <> ?
                )
                """).params(paymentId, excludedDecisionId).query(Boolean.class).single();
    }

    boolean hasUnsettledDecisionForLineReturn(UUID paymentId) {
        return db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM commerce.refund_decision d
                    WHERE d.payment_id=?
                      AND d.closed_at IS NULL
                      AND NOT EXISTS (
                          SELECT 1 FROM commerce.refund r
                          WHERE r.decision_id = d.id AND r.state = 'SUCCEEDED'
                      )
                )
                """).param(paymentId).query(Boolean.class).single();
    }

    boolean isClosed(UUID decisionId) {
        return db.sql("SELECT closed_at IS NOT NULL FROM commerce.refund_decision WHERE id=?")
                .param(decisionId).query(Boolean.class).optional().orElse(false);
    }

    Decision createLineReturnClaimAndDecision(
            UUID paymentId, UUID returnId, long amountVnd, UUID actorId, String reason, Instant now) {
        UUID claimId = Ids.newId();
        UUID decisionId = Ids.newId();
        UUID previousId = db.sql("""
                SELECT id FROM commerce.refund_decision d
                WHERE d.payment_id=?
                  AND NOT EXISTS (SELECT 1 FROM commerce.refund_decision child WHERE child.previous_id = d.id)
                """).param(paymentId).query(UUID.class).optional().orElse(null);
        Timestamp ts = Timestamp.from(now);
        db.sql("""
                INSERT INTO commerce.verified_refund_claim
                    (id, payment_id, source_type, source_case_id, ceiling_vnd, verified_at)
                VALUES (?, ?, 'LINE_RETURN', ?, ?, ?)
                """).params(claimId, paymentId, returnId, amountVnd, ts).update();
        db.sql("""
                INSERT INTO commerce.refund_decision
                    (id, payment_id, verified_claim_id, amount_vnd, approved_by, approved_at, previous_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """).params(decisionId, paymentId, claimId, amountVnd, actorId, ts)
                .param(7, previousId, Types.OTHER).update();
        audit.record(AuditEvent.builder("commerce", "REFUND_DECISION_APPROVED")
                .target("REFUND_DECISION", decisionId.toString(), null)
                .reason(reason)
                .build());
        return new Decision(decisionId, claimId, amountVnd, previousId);
    }

    @Transactional
    public void close(UUID decisionId, String reason) {
        close(decisionId, users.requireCurrentUser().id(), reason);
    }

    @Transactional
    public void close(UUID decisionId) {
        close(decisionId, users.requireCurrentUser().id(), "DECISION_CLOSED");
    }

    @Transactional
    public void close(UUID decisionId, UUID actorId, String reason) {
        record DecisionRow(UUID paymentId, Timestamp closedAt) {}
        DecisionRow row = db.sql("SELECT payment_id, closed_at FROM commerce.refund_decision WHERE id=? FOR UPDATE")
                .param(decisionId).query(DecisionRow.class).optional()
                .orElseThrow(() -> new NotFoundException("REFUND_DECISION_NOT_FOUND", null));
        if (row.closedAt() != null) {
            return;
        }
        boolean hasActiveOrSucceeded = db.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM commerce.refund
                    WHERE decision_id=? AND state IN ('PROCESSING', 'UNKNOWN', 'SUCCEEDED')
                )
                """).param(decisionId).query(Boolean.class).single();
        if (hasActiveOrSucceeded) {
            throw new ConflictException("REFUND_DECISION_NOT_CLOSABLE");
        }
        String trimmedReason = reason == null || reason.isBlank() ? "DECISION_CLOSED" : reason.trim();
        db.sql("UPDATE commerce.refund_decision SET closed_at=?, closed_by=?, close_reason=? WHERE id=?")
                .params(Timestamp.from(clock.instant()), actorId, trimmedReason, decisionId)
                .update();
        audit.record(AuditEvent.builder("commerce", AuditEvent.ACTION_REFUND_DECISION_CLOSED)
                .target("REFUND_DECISION", decisionId.toString(), null)
                .reason(trimmedReason)
                .after(Map.of(
                        "paymentId", row.paymentId().toString(),
                        "decisionId", decisionId.toString()))
                .build());
    }
}
