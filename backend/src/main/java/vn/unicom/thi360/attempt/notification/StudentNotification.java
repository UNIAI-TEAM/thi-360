package vn.unicom.thi360.attempt.notification;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "student_notification", schema = "attempt")
public class StudentNotification {

    @Id
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, updatable = false)
    private StudentNotificationWriter.Kind kind;

    @Column(name = "source_key", nullable = false, unique = true, updatable = false)
    private String sourceKey;

    @Column(name = "attempt_id", nullable = false, updatable = false)
    private UUID attemptId;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private Map<String, Object> payload;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected StudentNotification() {}

    public StudentNotification(
            UUID id,
            UUID userId,
            StudentNotificationWriter.Kind kind,
            String sourceKey,
            UUID attemptId,
            Map<String, Object> payload,
            Instant createdAt) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.userId = Objects.requireNonNull(userId, "userId must not be null");
        this.kind = Objects.requireNonNull(kind, "kind must not be null");
        this.sourceKey = Objects.requireNonNull(sourceKey, "sourceKey must not be null");
        this.attemptId = Objects.requireNonNull(attemptId, "attemptId must not be null");
        this.payload = payload == null ? Map.of() : Map.copyOf(payload);
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public boolean markRead(Instant now) {
        if (this.readAt != null) {
            return false;
        }
        this.readAt = Objects.requireNonNull(now, "now must not be null");
        return true;
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public StudentNotificationWriter.Kind getKind() {
        return kind;
    }

    public String getSourceKey() {
        return sourceKey;
    }

    public UUID getAttemptId() {
        return attemptId;
    }

    public Map<String, Object> getPayload() {
        return payload;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getReadAt() {
        return readAt;
    }
}
