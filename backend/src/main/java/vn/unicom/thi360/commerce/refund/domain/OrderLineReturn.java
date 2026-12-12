package vn.unicom.thi360.commerce.refund.domain;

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

@Entity
@Table(name = "order_line_return", schema = "commerce")
public class OrderLineReturn {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    @Column(name = "units", nullable = false, updatable = false)
    private short units;

    @Column(name = "amount_vnd", nullable = false, updatable = false)
    private long amountVnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private OrderLineReturnState state;

    @Column(name = "reason", nullable = false, updatable = false)
    private String reason;

    @Column(name = "created_by", nullable = false, updatable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "idempotency_key", nullable = false, updatable = false)
    private String idempotencyKey;

    @Column(name = "decision_id", updatable = false)
    private UUID decisionId;

    @Column(name = "attempts_restored_at")
    private Instant attemptsRestoredAt;

    @Column(name = "attempts_restored_by")
    private UUID attemptsRestoredBy;

    @Column(name = "restore_reason")
    private String restoreReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected OrderLineReturn() {
    }

    private OrderLineReturn(
            UUID id,
            UUID orderId,
            UUID lineId,
            int units,
            long amountVnd,
            OrderLineReturnState state,
            String reason,
            UUID createdBy,
            Instant createdAt,
            String idempotencyKey,
            UUID decisionId) {
        if (units < 1) {
            throw new IllegalArgumentException("units must be >= 1");
        }
        if (amountVnd < 0) {
            throw new IllegalArgumentException("amountVnd must be >= 0");
        }
        String trimmedReason = Objects.requireNonNull(reason, "reason must not be null").trim();
        if (trimmedReason.isEmpty()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
        this.lineId = Objects.requireNonNull(lineId, "lineId must not be null");
        this.units = (short) units;
        this.amountVnd = amountVnd;
        this.state = Objects.requireNonNull(state, "state must not be null");
        this.reason = trimmedReason;
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy must not be null");
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        this.decisionId = decisionId;
    }

    public static OrderLineReturn createProcessing(
            UUID id,
            UUID orderId,
            UUID lineId,
            int units,
            long amountVnd,
            String reason,
            UUID createdBy,
            Instant createdAt,
            String idempotencyKey,
            UUID decisionId) {
        if (amountVnd <= 0) {
            throw new IllegalArgumentException("PROCESSING line return requires positive amountVnd");
        }
        return new OrderLineReturn(
                id,
                orderId,
                lineId,
                units,
                amountVnd,
                OrderLineReturnState.PROCESSING,
                reason,
                createdBy,
                createdAt,
                idempotencyKey,
                Objects.requireNonNull(decisionId, "decisionId must not be null"));
    }

    public static OrderLineReturn createZeroAmountCompleted(
            UUID id,
            UUID orderId,
            UUID lineId,
            int units,
            String reason,
            UUID createdBy,
            Instant createdAt,
            String idempotencyKey) {
        return new OrderLineReturn(
                id,
                orderId,
                lineId,
                units,
                0L,
                OrderLineReturnState.COMPLETED,
                reason,
                createdBy,
                createdAt,
                idempotencyKey,
                null);
    }

    public void markCompleted() {
        if (state != OrderLineReturnState.PROCESSING && state != OrderLineReturnState.WAITING_MANUAL) {
            throw new IllegalStateException("Cannot mark line return COMPLETED from state " + state);
        }
        this.state = OrderLineReturnState.COMPLETED;
    }

    public void markWaitingManual() {
        if (state != OrderLineReturnState.PROCESSING) {
            throw new IllegalStateException("Cannot mark line return WAITING_MANUAL from state " + state);
        }
        this.state = OrderLineReturnState.WAITING_MANUAL;
    }

    public void markCancelled() {
        if (state != OrderLineReturnState.WAITING_MANUAL) {
            throw new IllegalStateException("Cannot mark line return CANCELLED from state " + state);
        }
        this.state = OrderLineReturnState.CANCELLED;
    }

    public void markReversed() {
        if (state != OrderLineReturnState.PROCESSING && state != OrderLineReturnState.COMPLETED) {
            throw new IllegalStateException("Cannot mark line return REVERSED from state " + state);
        }
        this.state = OrderLineReturnState.REVERSED;
    }

    public void markAttemptsRestored(UUID restoredBy, String reason, Instant now) {
        if (state != OrderLineReturnState.REVERSED) {
            throw new IllegalStateException("Cannot restore attempts from state " + state);
        }
        if (attemptsRestoredAt != null) {
            return;
        }
        String trimmedReason = Objects.requireNonNull(reason, "reason must not be null").trim();
        if (trimmedReason.isEmpty()) {
            throw new IllegalArgumentException("reason must not be blank");
        }
        this.attemptsRestoredAt = Objects.requireNonNull(now, "now must not be null");
        this.attemptsRestoredBy = Objects.requireNonNull(restoredBy, "restoredBy must not be null");
        this.restoreReason = trimmedReason;
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public UUID getLineId() { return lineId; }
    public int getUnits() { return units; }
    public long getAmountVnd() { return amountVnd; }
    public OrderLineReturnState getState() { return state; }
    public String getReason() { return reason; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getCreatedAt() { return createdAt; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public UUID getDecisionId() { return decisionId; }
    public Instant getAttemptsRestoredAt() { return attemptsRestoredAt; }
    public UUID getAttemptsRestoredBy() { return attemptsRestoredBy; }
    public String getRestoreReason() { return restoreReason; }
    public Long getVersion() { return version; }
}
