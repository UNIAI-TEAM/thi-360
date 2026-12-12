package vn.unicom.thi360.commerce.refund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "order_line_return_unit", schema = "commerce")
@IdClass(OrderLineReturnUnit.Key.class)
public class OrderLineReturnUnit {

    @Id
    @Column(name = "return_id", nullable = false, updatable = false)
    private UUID returnId;

    @Id
    @Column(name = "ordinal", nullable = false, updatable = false)
    private short ordinal;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    /** Managed exclusively by DB triggers (trg_order_line_return_unit_set_holds / sync_holds). */
    @Column(name = "holds", insertable = false, updatable = false)
    private boolean holds;

    protected OrderLineReturnUnit() {
    }

    public OrderLineReturnUnit(UUID returnId, UUID lineId, int ordinal) {
        if (ordinal < 1) {
            throw new IllegalArgumentException("ordinal must be >= 1");
        }
        this.returnId = Objects.requireNonNull(returnId, "returnId must not be null");
        this.lineId = Objects.requireNonNull(lineId, "lineId must not be null");
        this.ordinal = (short) ordinal;
    }

    public UUID getReturnId() { return returnId; }
    public UUID getLineId() { return lineId; }
    public int getOrdinal() { return ordinal; }
    public boolean isHolds() { return holds; }

    public static class Key implements Serializable {
        private UUID returnId;
        private short ordinal;

        public Key() {
        }

        public Key(UUID returnId, short ordinal) {
            this.returnId = returnId;
            this.ordinal = ordinal;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof Key other)) return false;
            return ordinal == other.ordinal && Objects.equals(returnId, other.returnId);
        }

        @Override
        public int hashCode() {
            return Objects.hash(returnId, ordinal);
        }
    }
}
