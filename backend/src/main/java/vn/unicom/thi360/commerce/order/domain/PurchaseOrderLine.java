package vn.unicom.thi360.commerce.order.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "purchase_order_line", schema = "commerce")
public class PurchaseOrderLine {

    @Id
    private UUID id;

    @Column(name = "order_id", nullable = false, updatable = false)
    private UUID orderId;

    @Column(name = "position", nullable = false, updatable = false)
    private short position;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, updatable = false)
    private ProductType productType;

    @Column(name = "exam_id", updatable = false)
    private UUID examId;

    @Column(name = "exam_version_no", updatable = false)
    private Integer examVersionNo;

    @Column(name = "bundle_id", updatable = false)
    private UUID bundleId;

    @Column(name = "bundle_version_no", updatable = false)
    private Integer bundleVersionNo;

    @Column(name = "product_code", nullable = false, updatable = false)
    private String productCode;

    @Column(name = "product_name", nullable = false, updatable = false)
    private String productName;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "option_codes", nullable = false, updatable = false, columnDefinition = "text[]")
    private String[] optionCodes;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "benefits", nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> benefits;

    @Column(name = "quantity", nullable = false, updatable = false)
    private short quantity;

    @Column(name = "attempts_per_unit", nullable = false, updatable = false)
    private int attemptsPerUnit;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected PurchaseOrderLine() {
    }

    private PurchaseOrderLine(
            UUID id,
            UUID orderId,
            int position,
            ProductType productType,
            UUID examId,
            Integer examVersionNo,
            UUID bundleId,
            Integer bundleVersionNo,
            String productCode,
            String productName,
            List<String> optionCodes,
            Map<String, Object> benefits,
            int quantity,
            int attemptsPerUnit,
            Instant createdAt) {
        if (position < 1 || position > 20) {
            throw new IllegalArgumentException("position must be in 1..20");
        }
        if (quantity < 1 || quantity > 10) {
            throw new IllegalArgumentException("quantity must be in 1..10");
        }
        if (attemptsPerUnit < 1) {
            throw new IllegalArgumentException("attemptsPerUnit must be >= 1");
        }
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.orderId = Objects.requireNonNull(orderId, "orderId must not be null");
        this.position = (short) position;
        this.productType = Objects.requireNonNull(productType, "productType must not be null");
        this.examId = examId;
        this.examVersionNo = examVersionNo;
        this.bundleId = bundleId;
        this.bundleVersionNo = bundleVersionNo;
        this.productCode = Objects.requireNonNull(productCode, "productCode must not be null");
        this.productName = Objects.requireNonNull(productName, "productName must not be null");
        this.optionCodes = optionCodes == null ? new String[0] : optionCodes.toArray(String[]::new);
        this.benefits = PurchaseOrder.copyNonNullEntries(benefits);
        this.quantity = (short) quantity;
        this.attemptsPerUnit = attemptsPerUnit;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public static PurchaseOrderLine forExam(
            UUID id,
            UUID orderId,
            int position,
            UUID examId,
            int examVersionNo,
            String productCode,
            String productName,
            List<String> optionCodes,
            Map<String, Object> benefits,
            int quantity,
            int attemptsPerUnit,
            Instant createdAt) {
        return new PurchaseOrderLine(
                id,
                orderId,
                position,
                ProductType.EXAM,
                Objects.requireNonNull(examId, "examId must not be null"),
                examVersionNo,
                null,
                null,
                productCode,
                productName,
                optionCodes,
                benefits,
                quantity,
                attemptsPerUnit,
                createdAt);
    }

    public static PurchaseOrderLine forBundle(
            UUID id,
            UUID orderId,
            int position,
            UUID bundleId,
            Integer bundleVersionNo,
            String productCode,
            String productName,
            List<String> optionCodes,
            Map<String, Object> benefits,
            int quantity,
            int attemptsPerUnit,
            Instant createdAt) {
        return new PurchaseOrderLine(
                id,
                orderId,
                position,
                ProductType.BUNDLE,
                null,
                null,
                Objects.requireNonNull(bundleId, "bundleId must not be null"),
                bundleVersionNo,
                productCode,
                productName,
                optionCodes,
                benefits,
                quantity,
                attemptsPerUnit,
                createdAt);
    }

    public UUID getId() { return id; }
    public UUID getOrderId() { return orderId; }
    public int getPosition() { return position; }
    public ProductType getProductType() { return productType; }
    public UUID getExamId() { return examId; }
    public Integer getExamVersionNo() { return examVersionNo; }
    public UUID getBundleId() { return bundleId; }
    public Integer getBundleVersionNo() { return bundleVersionNo; }
    public String getProductCode() { return productCode; }
    public String getProductName() { return productName; }
    public List<String> getOptionCodes() { return List.of(optionCodes); }
    public Map<String, Object> getBenefits() { return benefits; }
    public int getQuantity() { return quantity; }
    public int getAttemptsPerUnit() { return attemptsPerUnit; }
    public Instant getCreatedAt() { return createdAt; }
}
