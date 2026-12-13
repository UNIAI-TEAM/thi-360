package vn.unicom.thi360.notification.announcement.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.commerce.spi.SaleProduct;

@Entity
@Table(name = "announcement", schema = "notification")
public class Announcement {

    @Id
    private UUID id;

    @Column(name = "title", nullable = false)
    private String title;

    @Column(name = "body", nullable = false)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "link_product_type")
    private SaleProduct.Type linkProductType;

    @Column(name = "link_product_id")
    private UUID linkProductId;

    @Column(name = "link_product_code")
    private String linkProductCode;

    @Column(name = "link_product_name")
    private String linkProductName;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience_type", nullable = false)
    private AudienceType audienceType;

    @Enumerated(EnumType.STRING)
    @Column(name = "audience_product_type")
    private SaleProduct.Type audienceProductType;

    @Column(name = "audience_product_id")
    private UUID audienceProductId;

    @Enumerated(EnumType.STRING)
    @Column(name = "timing_mode", nullable = false)
    private TimingMode timingMode;

    @Column(name = "scheduled_at", nullable = false)
    private Instant scheduledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false)
    private AnnouncementStatus status;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "estimated_count", nullable = false)
    private int estimatedCount;

    @Column(name = "recipient_count")
    private Integer recipientCount;

    @Column(name = "failure_code")
    private String failureCode;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "created_by", nullable = false)
    private UUID createdBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_by")
    private UUID updatedBy;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @Column(name = "cancelled_by")
    private UUID cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected Announcement() {
    }

    public Announcement(
            UUID id,
            String title,
            String body,
            SaleProduct link,
            Audience audience,
            Timing timing,
            Instant now,
            int estimatedCount,
            String idempotencyKey,
            UUID createdBy) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.title = Objects.requireNonNull(title, "title must not be null");
        this.body = Objects.requireNonNull(body, "body must not be null");
        if (link != null) {
            this.linkProductType = link.type();
            this.linkProductId = link.productId();
            this.linkProductCode = link.code();
            this.linkProductName = link.name();
        }
        applyAudience(Objects.requireNonNull(audience, "audience must not be null"));
        applyTiming(Objects.requireNonNull(timing, "timing must not be null"), Objects.requireNonNull(now));
        this.status = AnnouncementStatus.SCHEDULED;
        this.version = 0;
        this.estimatedCount = estimatedCount;
        this.idempotencyKey = Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        this.createdBy = Objects.requireNonNull(createdBy, "createdBy must not be null");
        this.createdAt = now;
    }

    private void applyAudience(Audience audience) {
        switch (audience) {
            case Audience.AllStudents ignored -> {
                this.audienceType = AudienceType.ALL_STUDENTS;
                this.audienceProductType = null;
                this.audienceProductId = null;
            }
            case Audience.Buyers b -> {
                this.audienceType = AudienceType.BUYERS;
                this.audienceProductType = b.productType();
                this.audienceProductId = b.productId();
            }
            case Audience.Selected ignored -> {
                this.audienceType = AudienceType.SELECTED;
                this.audienceProductType = null;
                this.audienceProductId = null;
            }
        }
    }

    private void applyTiming(Timing timing, Instant now) {
        switch (timing) {
            case Timing.Now ignored -> {
                this.timingMode = TimingMode.NOW;
                this.scheduledAt = now;
            }
            case Timing.Scheduled s -> {
                this.timingMode = TimingMode.SCHEDULED;
                this.scheduledAt = s.scheduledAt();
            }
        }
    }

    public Audience toAudience(List<UUID> selectedUserIds) {
        return switch (audienceType) {
            case ALL_STUDENTS -> new Audience.AllStudents();
            case BUYERS -> new Audience.Buyers(audienceProductType, audienceProductId);
            case SELECTED -> new Audience.Selected(selectedUserIds == null ? List.of() : selectedUserIds);
        };
    }

    public Timing toTiming() {
        return switch (timingMode) {
            case NOW -> new Timing.Now();
            case SCHEDULED -> new Timing.Scheduled(scheduledAt);
        };
    }

    public UUID getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public String getBody() {
        return body;
    }

    public SaleProduct.Type getLinkProductType() {
        return linkProductType;
    }

    public UUID getLinkProductId() {
        return linkProductId;
    }

    public String getLinkProductCode() {
        return linkProductCode;
    }

    public String getLinkProductName() {
        return linkProductName;
    }

    public AudienceType getAudienceType() {
        return audienceType;
    }

    public SaleProduct.Type getAudienceProductType() {
        return audienceProductType;
    }

    public UUID getAudienceProductId() {
        return audienceProductId;
    }

    public TimingMode getTimingMode() {
        return timingMode;
    }

    public Instant getScheduledAt() {
        return scheduledAt;
    }

    public AnnouncementStatus getStatus() {
        return status;
    }

    public int getVersion() {
        return version;
    }

    public int getEstimatedCount() {
        return estimatedCount;
    }

    public Integer getRecipientCount() {
        return recipientCount;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public UUID getCancelledBy() {
        return cancelledBy;
    }

    public Instant getCancelledAt() {
        return cancelledAt;
    }
}
