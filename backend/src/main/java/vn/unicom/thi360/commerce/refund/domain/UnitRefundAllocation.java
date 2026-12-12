package vn.unicom.thi360.commerce.refund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "unit_refund_allocation", schema = "commerce")
public class UnitRefundAllocation {

    @Id
    private UUID id;

    @Column(name = "unit_id", nullable = false, updatable = false)
    private UUID unitId;

    @Column(name = "refund_id", nullable = false, updatable = false)
    private UUID refundId;

    @Column(name = "amount_vnd", nullable = false, updatable = false)
    private long amountVnd;

    @Column(name = "corrects_id", updatable = false)
    private UUID correctsId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected UnitRefundAllocation() {
    }

    private UnitRefundAllocation(
            UUID id, UUID unitId, UUID refundId, long amountVnd, UUID correctsId, Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.unitId = Objects.requireNonNull(unitId, "unitId must not be null");
        this.refundId = Objects.requireNonNull(refundId, "refundId must not be null");
        this.amountVnd = amountVnd;
        this.correctsId = correctsId;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public static UnitRefundAllocation positive(
            UUID id, UUID unitId, UUID refundId, long amountVnd, Instant createdAt) {
        if (amountVnd <= 0) {
            throw new IllegalArgumentException("positive allocation requires amountVnd > 0");
        }
        return new UnitRefundAllocation(id, unitId, refundId, amountVnd, null, createdAt);
    }

    public static UnitRefundAllocation reversal(
            UUID id, UnitRefundAllocation original, Instant createdAt) {
        Objects.requireNonNull(original, "original must not be null");
        if (original.getCorrectsId() != null || original.getAmountVnd() <= 0) {
            throw new IllegalArgumentException("Can only reverse a positive original allocation");
        }
        return new UnitRefundAllocation(
                id, original.getUnitId(), original.getRefundId(), -original.getAmountVnd(), original.getId(), createdAt);
    }

    public UUID getId() { return id; }
    public UUID getUnitId() { return unitId; }
    public UUID getRefundId() { return refundId; }
    public long getAmountVnd() { return amountVnd; }
    public UUID getCorrectsId() { return correctsId; }
    public Instant getCreatedAt() { return createdAt; }
}
