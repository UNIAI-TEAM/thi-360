package vn.unicom.thi360.notification.push.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.shared.push.PushChannel;

@Entity
@Table(name = "push_job", schema = "notification")
public class PushJob {

    @Id
    private UUID id;

    @Column(name = "notification_id", nullable = false, updatable = false)
    private UUID notificationId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "announcement_id", updatable = false)
    private UUID announcementId;

    @Column(name = "registration_id", nullable = false, updatable = false)
    private UUID registrationId;

    @Column(name = "registration_version", nullable = false, updatable = false)
    private int registrationVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, columnDefinition = "text", updatable = false)
    private PushChannel.Platform platform;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, columnDefinition = "text")
    private PushJobStatus status;

    @Column(name = "attempts", nullable = false)
    private short attempts;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "deadline_at", nullable = false, updatable = false)
    private Instant deadlineAt;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "claim_token")
    private UUID claimToken;

    @Column(name = "lease_until")
    private Instant leaseUntil;

    @Enumerated(EnumType.STRING)
    @Column(name = "final_reason", columnDefinition = "text")
    private PushJobFailureReason finalReason;

    protected PushJob() {}

    public PushJob(
            UUID id,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            PushChannel.Platform platform,
            PushJobStatus status,
            short attempts,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt,
            UUID claimToken,
            Instant leaseUntil,
            PushJobFailureReason finalReason) {
        this.id = Objects.requireNonNull(id);
        this.notificationId = Objects.requireNonNull(notificationId);
        this.userId = Objects.requireNonNull(userId);
        this.announcementId = announcementId;
        this.registrationId = Objects.requireNonNull(registrationId);
        this.registrationVersion = registrationVersion;
        this.platform = Objects.requireNonNull(platform);
        this.status = Objects.requireNonNull(status);
        this.attempts = attempts;
        this.createdAt = Objects.requireNonNull(createdAt);
        this.deadlineAt = Objects.requireNonNull(deadlineAt);
        this.nextAttemptAt = Objects.requireNonNull(nextAttemptAt);
        this.claimToken = claimToken;
        this.leaseUntil = leaseUntil;
        this.finalReason = finalReason;
    }

    public UUID getId() {
        return id;
    }

    public UUID getNotificationId() {
        return notificationId;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getAnnouncementId() {
        return announcementId;
    }

    public UUID getRegistrationId() {
        return registrationId;
    }

    public int getRegistrationVersion() {
        return registrationVersion;
    }

    public PushChannel.Platform getPlatform() {
        return platform;
    }

    public PushJobStatus getStatus() {
        return status;
    }

    public short getAttempts() {
        return attempts;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getDeadlineAt() {
        return deadlineAt;
    }

    public Instant getNextAttemptAt() {
        return nextAttemptAt;
    }

    public UUID getClaimToken() {
        return claimToken;
    }

    public Instant getLeaseUntil() {
        return leaseUntil;
    }

    public PushJobFailureReason getFinalReason() {
        return finalReason;
    }

    @Override
    public String toString() {
        return "PushJob[id=" + id
                + ", notificationId=" + notificationId
                + ", registrationId=" + registrationId
                + ", registrationVersion=" + registrationVersion
                + ", platform=" + platform
                + ", status=" + status
                + ", attempts=" + attempts
                + ", finalReason=" + finalReason + "]";
    }
}
