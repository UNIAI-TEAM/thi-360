package vn.unicom.thi360.commerce.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "purchase_order_unit", schema = "commerce")
public class PurchaseOrderUnit {

    @Id
    private UUID id;

    @Column(name = "line_id", nullable = false, updatable = false)
    private UUID lineId;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "ordinal", nullable = false, updatable = false)
    private short ordinal;

    @Column(name = "list_price_vnd", nullable = false, updatable = false)
    private long listPriceVnd;

    @Column(name = "promotion_id", updatable = false)
    private UUID promotionId;

    @Column(name = "promotion_discount_vnd", nullable = false, updatable = false)
    private long promotionDiscountVnd;

    @Column(name = "voucher_discount_vnd", nullable = false, updatable = false)
    private long voucherDiscountVnd;

    @Column(name = "amount_due_vnd", nullable = false, updatable = false)
    private long amountDueVnd;

    protected PurchaseOrderUnit() {
    }

    public PurchaseOrderUnit(
            UUID id,
            UUID lineId,
            UUID orderId,
            int ordinal,
            long listPriceVnd,
            UUID promotionId,
            long promotionDiscountVnd,
            long voucherDiscountVnd,
            long amountDueVnd) {
        if (ordinal < 1) {
            throw new IllegalArgumentException("ordinal must be >= 1");
        }
        if (listPriceVnd < 0 || promotionDiscountVnd < 0 || voucherDiscountVnd < 0 || amountDueVnd < 0) {
            throw new IllegalArgumentException("unit amounts must be non-negative");
        }
        if (amountDueVnd != listPriceVnd - promotionDiscountVnd - voucherDiscountVnd) {
            throw new IllegalArgumentException("amountDueVnd must equal listPriceVnd - promotionDiscountVnd - voucherDiscountVnd");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.lineId = Objects.requireNonNull(lineId, "lineId must not be null");
        this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
        this.ordinal = (short) ordinal;
        this.listPriceVnd = listPriceVnd;
        this.promotionId = promotionId;
        this.promotionDiscountVnd = promotionDiscountVnd;
        this.voucherDiscountVnd = voucherDiscountVnd;
        this.amountDueVnd = amountDueVnd;
    }

    public UUID getId() { return id; }
    public UUID getLineId() { return lineId; }
    public UUID getOrderId() { return orderId; }
    public int getOrdinal() { return ordinal; }
    public long getListPriceVnd() { return listPriceVnd; }
    public UUID getPromotionId() { return promotionId; }
    public long getPromotionDiscountVnd() { return promotionDiscountVnd; }
    public long getVoucherDiscountVnd() { return voucherDiscountVnd; }
    public long getAmountDueVnd() { return amountDueVnd; }
}
