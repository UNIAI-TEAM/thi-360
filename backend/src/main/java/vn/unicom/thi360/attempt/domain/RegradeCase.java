package vn.unicom.thi360.attempt.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;

@Entity
@Table(name = "regrade_case", schema = "attempt")
public class RegradeCase {

    @Id
    private UUID id;

    @Column(name = "attempt_id", nullable = false, updatable = false)
    private UUID attemptId;

    @Enumerated(EnumType.STRING)
    @Column(name = "source", nullable = false, updatable = false)
    private RegradeSource source;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private RegradeState state;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private UUID requestedBy;

    @Column(name = "reason")
    private String reason;

    @Column(name = "decided_by")
    private UUID decidedBy;

    @Column(name = "self_approved", nullable = false)
    private boolean selfApproved;

    @Column(name = "reject_reason")
    private String rejectReason;

    @Column(name = "regrader_id")
    private UUID regraderId;

    @Column(name = "submitted_at", nullable = false, updatable = false)
    private Instant submittedAt;

    @Column(name = "decided_at")
    private Instant decidedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "idempotency_key", updatable = false)
    private String idempotencyKey;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected RegradeCase() {}

    private RegradeCase(
            UUID id,
            UUID attemptId,
            RegradeSource source,
            RegradeState state,
            UUID requestedBy,
            String reason,
            Instant submittedAt,
            String idempotencyKey) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.attemptId = Objects.requireNonNull(attemptId, "attemptId must not be null");
        this.source = Objects.requireNonNull(source, "source must not be null");
        this.state = Objects.requireNonNull(state, "state must not be null");
        this.requestedBy = Objects.requireNonNull(requestedBy, "requestedBy must not be null");
        this.reason = reason;
        this.submittedAt = Objects.requireNonNull(submittedAt, "submittedAt must not be null");
        this.idempotencyKey = idempotencyKey;
    }

    public static RegradeCase openStaffRequest(
            UUID id, UUID attemptId, UUID requestedBy, String reason, Instant submittedAt) {
        return new RegradeCase(
                id, attemptId, RegradeSource.STAFF, RegradeState.PENDING, requestedBy, reason, submittedAt, null);
    }

    public static RegradeCase openAppeal(
            UUID id,
            UUID attemptId,
            UUID requestedBy,
            String reason,
            Instant submittedAt,
            String idempotencyKey) {
        return new RegradeCase(
                id,
                attemptId,
                RegradeSource.APPEAL,
                RegradeState.SUBMITTED,
                requestedBy,
                reason,
                submittedAt,
                idempotencyKey);
    }

    public void approve(UUID decidedBy, boolean selfApproved, UUID regraderId, Instant decidedAt) {
        this.state = RegradeState.APPROVED;
        this.decidedBy = Objects.requireNonNull(decidedBy, "decidedBy must not be null");
        this.selfApproved = selfApproved;
        this.regraderId = Objects.requireNonNull(regraderId, "regraderId must not be null");
        this.decidedAt = Objects.requireNonNull(decidedAt, "decidedAt must not be null");
    }

    public void reject(UUID decidedBy, boolean selfApproved, String rejectReason, Instant decidedAt) {
        this.state = RegradeState.REJECTED;
        this.decidedBy = Objects.requireNonNull(decidedBy, "decidedBy must not be null");
        this.selfApproved = selfApproved;
        this.rejectReason = rejectReason;
        this.decidedAt = Objects.requireNonNull(decidedAt, "decidedAt must not be null");
    }

    public void resolve(Instant resolvedAt) {
        this.state = RegradeState.RESOLVED;
        this.resolvedAt = Objects.requireNonNull(resolvedAt, "resolvedAt must not be null");
    }

    public UUID getId() {
        return id;
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public RegradeSource getSource() {
        return source;
    }

    public RegradeState getState() {
        return state;
    }

    public UUID getRequestedBy() {
        return requestedBy;
    }

    public String getReason() {
        return reason;
    }

    public UUID getDecidedBy() {
        return decidedBy;
    }

    public boolean isSelfApproved() {
        return selfApproved;
    }

    public String getRejectReason() {
        return rejectReason;
    }

    public UUID getRegraderId() {
        return regraderId;
    }

    public Instant getSubmittedAt() {
        return submittedAt;
    }

    public Instant getDecidedAt() {
        return decidedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public Long getVersion() {
        return version;
    }
}
