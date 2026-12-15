package vn.unicom.thi360.commerce.reconciliation.credit;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditActorType;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.commerce.spi.RefundCreditSource;
import vn.unicom.thi360.commerce.spi.RefundCreditSource.Facts;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.shared.api.BusinessRuleException;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.spi.BusinessDeadlines;

@Service
class RefundCreditEvidence {
    static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    static final int MAX_DOCUMENT_ID_LENGTH = 128;
    private static final Pattern DOCUMENT_ID_PATTERN =
            Pattern.compile("^(?=.*[A-Za-z0-9])[A-Za-z0-9._/-]{1,128}$");

    private final RefundCreditSource source;
    private final OperationsAccess access;
    private final UserDirectory users;
    private final BusinessDeadlines calendar;
    private final Clock clock;
    private final JdbcClient db;
    private final AuditRecorder audit;

    RefundCreditEvidence(
            RefundCreditSource source,
            OperationsAccess access,
            UserDirectory users,
            BusinessDeadlines calendar,
            Clock clock,
            JdbcClient db,
            AuditRecorder audit) {
        this.source = source;
        this.access = access;
        this.users = users;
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
            String documentId,
            LocalDate effectiveDate,
            Instant verifiedAt,
            UUID verifierId,
            Realm verifierRealm,
            String verifierName) {}

    @JsonInclude(JsonInclude.Include.ALWAYS)
    @Schema(name = "RefundCreditSummary")
    record Summary(
            Status status,
            Instant approvedAt,
            Instant dueAt,
            Instant recordedAt,
            Verification verification,
            boolean canConfirm) {}

    private record Case(Facts facts, Session actor) {}

    private Case lock(UUID order, UUID payment, UUID decision, UUID refund) {
        Session actor = access.currentSession();
        access.requirePermission(actor, Permission.ORDER_REFUND);
        Facts f =
                source.lockForCredit(order, payment, decision, refund)
                        .orElseThrow(() -> new NotFoundException("REFUND_NOT_FOUND", null));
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
        access.requirePermission(actor, Permission.ORDER_REFUND);
        return new Case(f, actor);
    }

    @Transactional
    public Summary read(UUID order, UUID payment, UUID decision, UUID refund) {
        return summary(lock(order, payment, decision, refund).facts());
    }

    private boolean reversed(Facts f) {
        return f.requiresReconciliation() || f.reversalTransitionId() != null;
    }

    private boolean eligibleForConfirmation(Facts f) {
        return !reversed(f)
                && f.state() == RefundCreditSource.State.SUCCEEDED
                && f.recordedTransitionId() != null
                && f.recordedAt() != null;
    }

    private Summary summary(Facts f) {
        var row =
                db.sql(
                                """
                                SELECT document_id,effective_date,verified_at,verifier_id,verifier_realm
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
                                (rs, n) -> {
                                    UUID verifierId = rs.getObject(4, UUID.class);
                                    Realm verifierRealm = Realm.valueOf(rs.getString(5));
                                    return new Verification(
                                            rs.getString(1),
                                            rs.getObject(2, LocalDate.class),
                                            rs.getTimestamp(3).toInstant(),
                                            verifierId,
                                            verifierRealm,
                                            resolveVerifierName(verifierRealm, verifierId));
                                })
                        .optional()
                        .orElse(null);
        var due =
                calendar.calculate(
                        BusinessDeadlines.Rule.REFUND_APPROVED_7D_V1,
                        new BusinessDeadlines.Milestone(f.decisionId(), f.approvedAt()));
        Instant at = due instanceof BusinessDeadlines.Known k ? k.dueAt() : null;
        Status status = status(reversed(f), row != null, at, clock.instant());
        return new Summary(
                status,
                f.approvedAt(),
                at,
                f.recordedAt(),
                row,
                row == null && eligibleForConfirmation(f));
    }

    private String resolveVerifierName(Realm realm, UUID verifierId) {
        var key = new UserDirectory.ActorKey(realm, verifierId);
        var found = users.findSummariesByActors(List.of(key)).get(key);
        return found == null ? null : found.displayName();
    }

    static Status status(boolean reversed, boolean verified, Instant dueAt, Instant now) {
        if (reversed) return Status.RECONCILIATION_REQUIRED;
        if (verified) return Status.VERIFIED;
        if (dueAt == null) return Status.DEADLINE_UNAVAILABLE;
        return now.isBefore(dueAt) ? Status.AWAITING_CREDIT : Status.DUE_UNCONFIRMED;
    }

    private static String normalizeDocumentId(String raw) {
        if (raw == null) {
            throw new ValidationException("REFUND_CREDIT_DOCUMENT_INVALID", null, List.of());
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()
                || trimmed.length() > MAX_DOCUMENT_ID_LENGTH
                || !DOCUMENT_ID_PATTERN.matcher(trimmed).matches()) {
            throw new ValidationException("REFUND_CREDIT_DOCUMENT_INVALID", null, List.of());
        }
        return trimmed;
    }

    @Transactional
    public Summary confirm(
            UUID order,
            UUID payment,
            UUID decision,
            UUID refund,
            String rawDocumentId,
            LocalDate effectiveDate) {
        var c = lock(order, payment, decision, refund);
        var f = c.facts();
        if (reversed(f)) throw new ConflictException("REFUND_RECONCILIATION_REQUIRED");
        String documentId = normalizeDocumentId(rawDocumentId);
        Instant now = clock.instant();
        LocalDate approvedDate = f.approvedAt().atZone(VIETNAM_ZONE).toLocalDate();
        LocalDate today = now.atZone(VIETNAM_ZONE).toLocalDate();
        if (effectiveDate == null
                || effectiveDate.isBefore(approvedDate)
                || effectiveDate.isAfter(today)) {
            throw new BusinessRuleException("REFUND_CREDIT_DATE_OUT_OF_RANGE");
        }
        var before = summary(f);
        if (before.verification() != null) {
            if (before.verification().documentId().equals(documentId)
                    && before.verification().effectiveDate().equals(effectiveDate)) {
                return before;
            }
            throw new ConflictException("REFUND_CREDIT_ALREADY_VERIFIED");
        }
        if (!eligibleForConfirmation(f)) {
            throw new ConflictException("REFUND_NOT_SUCCEEDED");
        }
        var actor = c.actor();
        access.requirePermission(actor, Permission.ORDER_REFUND);
        db.sql(
                        """
                        INSERT INTO commerce.refund_credit_verification
                        (refund_id,decision_id,payment_id,order_id,approval_revision,document_id,effective_date,verified_at,verifier_id,verifier_realm)
                        VALUES (?,?,?,?,?,?,?,?,?,?)
                        """)
                .params(
                        refund,
                        decision,
                        payment,
                        order,
                        f.approvalRevision(),
                        documentId,
                        effectiveDate,
                        now.atOffset(ZoneOffset.UTC),
                        actor.principalId(),
                        actor.realm().name())
                .update();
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
                                        "documentId",
                                        documentId,
                                        "effectiveDate",
                                        effectiveDate.toString(),
                                        "verifiedAt",
                                        confirmed.verification().verifiedAt().toString()))
                        .build());
        return confirmed;
    }
}
