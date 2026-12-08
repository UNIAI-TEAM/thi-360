package vn.unicom.thi360.commerce.reconciliation.credit;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.commerce.spi.RefundCreditSource;
import vn.unicom.thi360.commerce.spi.RefundCreditSource.Facts;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader;
import vn.unicom.thi360.identity.spi.OperationsDelegationReader.*;
import vn.unicom.thi360.shared.api.*;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;

import java.time.*;
import java.util.*;

@Service
class RefundCreditEvidence {
    private final RefundCreditSource source;
    private final OperationsDelegationReader delegations;
    private final Optional<OfficialCreditStatements> statements;
    private final BusinessDeadlines calendar;
    private final Clock clock;
    private final JdbcClient db;
    private final AuditRecorder audit;

    RefundCreditEvidence(
            RefundCreditSource source,
            OperationsDelegationReader delegations,
            Optional<OfficialCreditStatements> statements,
            BusinessDeadlines calendar,
            Clock clock,
            JdbcClient db,
            AuditRecorder audit) {
        this.source = source;
        this.delegations = delegations;
        this.statements = statements;
        this.calendar = calendar;
        this.clock = clock;
        this.db = db;
        this.audit = audit;
    }

    enum Status {
        AWAITING_CREDIT,
        DUE_UNCONFIRMED,
        DEADLINE_UNAVAILABLE,
        VERIFIED,
        RECONCILIATION_REQUIRED
    }

    @Schema(name = "RefundCreditVerification")
    record Verification(
            UUID documentId,
            Instant effectiveAt,
            Instant verifiedAt,
            UUID verifierId,
            Realm verifierRealm) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "RefundCreditSummary")
    record Summary(
            Status status,
            Instant approvedAt,
            Instant dueAt,
            Instant recordedAt,
            Verification verification,
            boolean canConfirm) {}

    private record Case(Facts facts, Scope scope, Receipt delegate) {}

    private Case lock(UUID order, UUID payment, UUID decision, UUID refund) {
        Facts f =
                source.lockForCredit(order, payment, decision, refund)
                        .orElseThrow(() -> new NotFoundException("REFUND_NOT_FOUND", null));
        Scope scope =
                new Scope(
                        Action.VERIFY_REFUND_CREDIT,
                        f.decisionId(),
                        f.refundId(),
                        f.approvalRevision(),
                        Set.of(f.orderId(), f.paymentId()),
                        null);
        var delegate = delegations.requireCurrent(scope);
        // MONEY locks the order, payment and refund. Pin the exact approval row it joined
        // as well; a supplementary decision can never stand in for the original approval.
        if (db.sql(
                        """
                        SELECT id FROM commerce.refund_decision
                        WHERE id=? AND payment_id=? AND amount_vnd=? AND approved_at=? FOR SHARE
                        """)
                .params(
                        f.decisionId(),
                        f.paymentId(),
                        f.amountVnd(),
                        f.approvedAt().atOffset(ZoneOffset.UTC))
                .query(UUID.class)
                .optional()
                .isEmpty()) throw new ConflictException("REFUND_APPROVAL_CHANGED");
        return new Case(f, scope, delegate);
    }

    @Transactional
    public Summary read(UUID order, UUID payment, UUID decision, UUID refund) {
        return summary(lock(order, payment, decision, refund).facts());
    }

    private boolean reversed(Facts f) {
        return f.requiresReconciliation() || f.reversalTransitionId() != null;
    }

    private boolean hasSources(Facts f) {
        return statements.isPresent()
                && f.maskedOriginalMethodRef() != null
                && !f.maskedOriginalMethodRef().isBlank()
                && f.state() == RefundCreditSource.State.SUCCEEDED
                && f.recordedTransitionId() != null
                && f.recordedAt() != null;
    }

    private Summary summary(Facts f) {
        var v =
                db.sql(
                                """
SELECT document_id,effective_at,verified_at,verifier_id,verifier_realm
FROM commerce.refund_credit_verification
WHERE refund_id=? AND decision_id=? AND payment_id=? AND order_id=? AND approval_revision=?
""")
                        .params(
                                f.refundId(),
                                f.decisionId(),
                                f.paymentId(),
                                f.orderId(),
                                f.approvalRevision())
                        .query(
                                (rs, n) ->
                                        new Verification(
                                                rs.getObject(1, UUID.class),
                                                rs.getTimestamp(2).toInstant(),
                                                rs.getTimestamp(3).toInstant(),
                                                rs.getObject(4, UUID.class),
                                                Realm.valueOf(rs.getString(5))))
                        .optional()
                        .orElse(null);
        var due =
                calendar.calculate(
                        BusinessDeadlines.Rule.REFUND_APPROVED_7D_V1,
                        new BusinessDeadlines.Milestone(f.decisionId(), f.approvedAt()));
        Instant at = due instanceof BusinessDeadlines.Known k ? k.dueAt() : null;
        Status status = status(reversed(f), v != null, at, clock.instant());
        return new Summary(
                status,
                f.approvedAt(),
                at,
                f.recordedAt(),
                v,
                !reversed(f) && v == null && hasSources(f));
    }

    static Status status(boolean reversed, boolean verified, Instant dueAt, Instant now) {
        if (reversed) return Status.RECONCILIATION_REQUIRED;
        if (verified) return Status.VERIFIED;
        if (dueAt == null) return Status.DEADLINE_UNAVAILABLE;
        return now.isBefore(dueAt) ? Status.AWAITING_CREDIT : Status.DUE_UNCONFIRMED;
    }

    @Transactional
    public Summary confirm(UUID order, UUID payment, UUID decision, UUID refund, UUID document) {
        var c = lock(order, payment, decision, refund);
        var f = c.facts();
        var before = summary(f);
        if (reversed(f)) throw new ConflictException("REFUND_RECONCILIATION_REQUIRED");
        if (before.verification() != null) {
            if (before.verification().documentId().equals(document)) return before;
            throw new ConflictException("REFUND_CREDIT_ALREADY_VERIFIED");
        }
        if (!hasSources(f)) throw new BusinessRuleException("REFUND_CREDIT_EVIDENCE_UNAVAILABLE");
        Instant now = clock.instant();
        var proof =
                statements
                        .orElseThrow()
                        .findFinalCredit(
                                new OfficialCreditStatements.Lookup(
                                        order,
                                        payment,
                                        decision,
                                        refund,
                                        f.approvalRevision(),
                                        c.delegate()),
                                document)
                        .filter(
                                p ->
                                        document.equals(p.documentId())
                                                && p.issuer() != null
                                                && payment.equals(p.paymentId())
                                                && refund.equals(p.refundId())
                                                && p.amountVnd() == f.amountVnd()
                                                && f.maskedOriginalMethodRef()
                                                        .equals(p.maskedOriginalMethodRef())
                                                && p.effectiveAt() != null
                                                && !p.effectiveAt().isBefore(f.approvedAt())
                                                && !p.effectiveAt().isAfter(now))
                        .orElseThrow(
                                () -> new BusinessRuleException("REFUND_CREDIT_EVIDENCE_MISMATCH"));
        delegations.recheck(c.delegate(), c.scope());
        var actor = c.delegate().owner();
        db.sql(
                        """
INSERT INTO commerce.refund_credit_verification
(refund_id,decision_id,payment_id,order_id,approval_revision,document_id,effective_at,verified_at,verifier_id,verifier_realm)
VALUES (?,?,?,?,?,?,?,?,?,?)
""")
                .params(
                        refund,
                        decision,
                        payment,
                        order,
                        f.approvalRevision(),
                        document,
                        proof.effectiveAt().atOffset(ZoneOffset.UTC),
                        now.atOffset(ZoneOffset.UTC),
                        actor.principalId(),
                        actor.realm().name())
                .update();
        // Use the stored timestamptz precision for both the human receipt and the audit.
        var confirmed = summary(f);
        audit.record(
                AuditEvent.builder("commerce", "REFUND_CREDIT_VERIFIED")
                        .target("refund", refund.toString(), null)
                        .transition(UUID.randomUUID())
                        .actor(
                                actor.principalId(),
                                null,
                                List.of(),
                                actor.realm() == Realm.MASTER
                                        ? AuditActorType.PLATFORM
                                        : AuditActorType.USER)
                        .after(
                                Map.of(
                                        "status",
                                        "VERIFIED",
                                        "version",
                                        1,
                                        "verifiedAt",
                                        confirmed.verification().verifiedAt().toString()))
                        .build());
        return confirmed;
    }
}
