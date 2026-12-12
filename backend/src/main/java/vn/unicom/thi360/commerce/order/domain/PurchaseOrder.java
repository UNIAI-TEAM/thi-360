package vn.unicom.thi360.commerce.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.commerce.pricing.PriceCalculator.DiscountApplied;
import vn.unicom.thi360.shared.security.LoginChannel;

@Entity
@Table(name = "purchase_order", schema = "commerce")
public class PurchaseOrder extends org.springframework.data.domain.AbstractAggregateRoot<PurchaseOrder> {

    @Id
    private UUID id;

    @Column(name = "code", nullable = false, updatable = false)
    private String code;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "buyer_username", nullable = false, updatable = false)
    private String buyerUsername;

    @Column(name = "buyer_full_name", nullable = false, updatable = false)
    private String buyerFullName;

    @Column(name = "voucher_id", updatable = false)
    private UUID voucherId;

    @Column(name = "voucher_code", updatable = false)
    private String voucherCode;

    @Column(name = "voucher_discount_vnd", nullable = false, updatable = false)
    private long voucherDiscountVnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "discount_applied", nullable = false, updatable = false)
    private DiscountApplied discountApplied;

    @Column(name = "amount_due_vnd", nullable = false, updatable = false)
    private long amountDueVnd;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, updatable = false)
    private PaymentMethod paymentMethod;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false)
    private OrderState state;

    @Column(name = "replaced_by_order_id")
    private UUID replacedByOrderId;

    @Column(name = "needs_review", nullable = false)
    private boolean needsReview;

    @Column(name = "review_reason")
    private String reviewReason;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "fulfilled_at")
    private Instant fulfilledAt;

    @Column(name = "fulfillment_error")
    private String fulfillmentError;

    @Column(name = "fulfillment_tries", nullable = false)
    private int fulfillmentTries;

    @Enumerated(EnumType.STRING)
    @Column(name = "creation_channel", updatable = false)
    private LoginChannel creationChannel;

    public void recordCreationChannel(LoginChannel channel) {
        if (version != null || creationChannel != null) {
            throw new IllegalStateException("Creation channel can only be recorded for a new order");
        }
        creationChannel = Objects.requireNonNull(channel);
    }

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    protected PurchaseOrder() {
    }

    private PurchaseOrder(
            UUID id,
            String code,
            UUID userId,
            String buyerUsername,
            String buyerFullName,
            UUID voucherId,
            String voucherCode,
            long voucherDiscountVnd,
            DiscountApplied discountApplied,
            long amountDueVnd,
            PaymentMethod paymentMethod,
            OrderState state,
            Instant expiresAt,
            Instant paidAt,
            Instant now) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.code = Objects.requireNonNull(code, "code must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.buyerUsername = Objects.requireNonNull(buyerUsername, "buyerUsername must not be null");
        this.buyerFullName = Objects.requireNonNull(buyerFullName, "buyerFullName must not be null");
        this.voucherId = voucherId;
        this.voucherCode = voucherCode;
        this.voucherDiscountVnd = voucherDiscountVnd;
        this.discountApplied = Objects.requireNonNull(discountApplied, "discountApplied must not be null");
        this.amountDueVnd = amountDueVnd;
        this.paymentMethod = Objects.requireNonNull(paymentMethod, "paymentMethod must not be null");
        this.state = Objects.requireNonNull(state, "state must not be null");
        this.expiresAt = expiresAt;
        this.paidAt = paidAt;
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public static PurchaseOrder createPending(
            UUID id,
            String code,
            UUID userId,
            String buyerUsername,
            String buyerFullName,
            Totals totals,
            VoucherInfo voucher,
            Instant expiresAt,
            Instant now) {
        Objects.requireNonNull(totals, "totals must not be null");
        return new PurchaseOrder(
                id,
                code,
                userId,
                buyerUsername,
                buyerFullName,
                voucher == null ? null : voucher.voucherId(),
                voucher == null ? null : voucher.voucherCode(),
                totals.voucherDiscountVnd(),
                totals.discountApplied(),
                totals.amountDueVnd(),
                PaymentMethod.VNPAY,
                OrderState.PENDING_PAYMENT,
                expiresAt,
                null,
                now);
    }

    public static PurchaseOrder createFree(
            UUID id,
            String code,
            UUID userId,
            String buyerUsername,
            String buyerFullName,
            Totals totals,
            VoucherInfo voucher,
            Instant now) {
        Objects.requireNonNull(totals, "totals must not be null");
        return new PurchaseOrder(
                id,
                code,
                userId,
                buyerUsername,
                buyerFullName,
                voucher == null ? null : voucher.voucherId(),
                voucher == null ? null : voucher.voucherCode(),
                totals.voucherDiscountVnd(),
                totals.discountApplied(),
                0L,
                PaymentMethod.FREE,
                OrderState.PAID,
                null,
                now,
                now);
    }

    public record Totals(
            long voucherDiscountVnd,
            DiscountApplied discountApplied,
            long amountDueVnd) {
    }

    public record VoucherInfo(UUID voucherId, String voucherCode) {
    }

    public record CountedPayment(UUID orderId, UUID paymentId, Instant receivedAt) {}

    public void markPaid(UUID countedPaymentId, Instant now) {
        this.state = OrderState.PAID;
        if (this.paidAt == null) {
            this.paidAt = Objects.requireNonNull(now, "now must not be null");
            registerEvent(new CountedPayment(id, Objects.requireNonNull(countedPaymentId), paidAt));
        }
        this.updatedAt = now;
    }

    public void markFulfilled(Instant now) {
        this.state = OrderState.FULFILLED;
        this.fulfilledAt = Objects.requireNonNull(now, "now must not be null");
        this.fulfillmentError = null;
        this.updatedAt = now;
    }

    public void recordFulfillmentFailure(String errorMessage, Instant now) {
        this.fulfillmentTries++;
        this.fulfillmentError = errorMessage == null ? "Fulfillment failed" : truncate(errorMessage, 1000);
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void markReplaced(UUID replacementOrderId, Instant now) {
        this.state = OrderState.REPLACED;
        this.replacedByOrderId = Objects.requireNonNull(replacementOrderId, "replacementOrderId must not be null");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void beginReplace(Instant now) {
        this.state = OrderState.REPLACED;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void linkReplacement(UUID replacementOrderId, Instant now) {
        this.replacedByOrderId = Objects.requireNonNull(replacementOrderId, "replacementOrderId must not be null");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void markCancelled(Instant now) {
        this.state = OrderState.CANCELLED;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void markRefunded(Instant now) {
        this.state = OrderState.REFUNDED;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void flagNeedsReview(String reason, Instant now) {
        this.needsReview = true;
        this.reviewReason = reason;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void clearNeedsReview(Instant now) {
        this.needsReview = false;
        this.reviewReason = null;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public static Map<String, Object> copyNonNullEntries(Map<String, Object> source) {
        if (source == null || source.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        source.forEach((k, v) -> {
            if (k != null && v != null) {
                clean.put(k, v);
            }
        });
        return clean.isEmpty() ? Map.of() : Map.copyOf(clean);
    }

    private static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    public UUID getId() { return id; }
    public String getCode() { return code; }
    public UUID getUserId() { return userId; }
    public String getBuyerUsername() { return buyerUsername; }
    public String getBuyerFullName() { return buyerFullName; }
    public UUID getVoucherId() { return voucherId; }
    public String getVoucherCode() { return voucherCode; }
    public long getVoucherDiscountVnd() { return voucherDiscountVnd; }
    public DiscountApplied getDiscountApplied() { return discountApplied; }
    public long getAmountDueVnd() { return amountDueVnd; }
    public PaymentMethod getPaymentMethod() { return paymentMethod; }
    public OrderState getState() { return state; }
    public UUID getReplacedByOrderId() { return replacedByOrderId; }
    public boolean isNeedsReview() { return needsReview; }
    public String getReviewReason() { return reviewReason; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getPaidAt() { return paidAt; }
    public Instant getFulfilledAt() { return fulfilledAt; }
    public String getFulfillmentError() { return fulfillmentError; }
    public int getFulfillmentTries() { return fulfillmentTries; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Long getVersion() { return version; }
}
