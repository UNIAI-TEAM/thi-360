package vn.unicom.thi360.identity.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "user_avatar", schema = "identity")
public class UserAvatar {

    public record PreviousObjects(UUID assetId, String objectKey, String sourceObjectKey) {
    }

    @Id
    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "asset_id", nullable = false, unique = true)
    private UUID assetId;

    @Column(name = "object_key", nullable = false)
    private String objectKey;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(name = "source_object_key")
    private String sourceObjectKey;

    @Column(name = "source_id")
    private UUID sourceId;

    @Column(name = "focus_x", precision = 4, scale = 3)
    private BigDecimal focusX;

    @Column(name = "focus_y", precision = 4, scale = 3)
    private BigDecimal focusY;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserAvatar() {
    }

    public UserAvatar(
            UUID userId,
            UUID assetId,
            String objectKey,
            long sizeBytes,
            Instant now) {
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.assetId = Objects.requireNonNull(assetId, "assetId must not be null");
        this.objectKey = Objects.requireNonNull(objectKey, "objectKey must not be null");
        this.sizeBytes = sizeBytes;
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public UserAvatar(
            UUID userId,
            UUID assetId,
            String objectKey,
            long sizeBytes,
            UUID sourceId,
            String sourceObjectKey,
            Instant now) {
        this(userId, assetId, objectKey, sizeBytes, now);
        this.sourceId = Objects.requireNonNull(sourceId, "sourceId must not be null");
        this.sourceObjectKey = Objects.requireNonNull(sourceObjectKey, "sourceObjectKey must not be null");
    }

    public PreviousObjects replace(
            UUID newAssetId,
            String newObjectKey,
            long newSizeBytes,
            UUID newSourceId,
            String newSourceObjectKey,
            Instant now) {
        PreviousObjects previous = new PreviousObjects(this.assetId, this.objectKey, this.sourceObjectKey);
        this.assetId = Objects.requireNonNull(newAssetId, "assetId must not be null");
        this.objectKey = Objects.requireNonNull(newObjectKey, "objectKey must not be null");
        this.sizeBytes = newSizeBytes;
        this.sourceId = Objects.requireNonNull(newSourceId, "sourceId must not be null");
        this.sourceObjectKey = Objects.requireNonNull(newSourceObjectKey, "sourceObjectKey must not be null");
        this.focusX = null;
        this.focusY = null;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
        return previous;
    }

    public PreviousObjects updateFocus(
            UUID newAssetId,
            String newObjectKey,
            long newSizeBytes,
            BigDecimal newFocusX,
            BigDecimal newFocusY,
            Instant now) {
        PreviousObjects previous = new PreviousObjects(this.assetId, this.objectKey, null);
        this.assetId = Objects.requireNonNull(newAssetId, "assetId must not be null");
        this.objectKey = Objects.requireNonNull(newObjectKey, "objectKey must not be null");
        this.sizeBytes = newSizeBytes;
        this.focusX = Objects.requireNonNull(newFocusX, "focusX must not be null");
        this.focusY = Objects.requireNonNull(newFocusY, "focusY must not be null");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
        return previous;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getAssetId() {
        return assetId;
    }

    public String getObjectKey() {
        return objectKey;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public String getSourceObjectKey() {
        return sourceObjectKey;
    }

    public UUID getSourceId() {
        return sourceId;
    }

    public boolean hasSource() {
        return sourceId != null && sourceObjectKey != null;
    }

    public BigDecimal getFocusX() {
        return focusX;
    }

    public BigDecimal getFocusY() {
        return focusY;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
