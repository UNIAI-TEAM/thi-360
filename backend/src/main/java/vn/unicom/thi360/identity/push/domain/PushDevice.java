package vn.unicom.thi360.identity.push.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.identity.spi.Delivery;

@Entity
@Table(name = "push_device", schema = "identity")
public class PushDevice {

    @Id
    private UUID id;

    @Column(name = "installation_id", nullable = false, unique = true)
    private UUID installationId;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "session_id", nullable = false, columnDefinition = "text")
    private String sessionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", nullable = false, columnDefinition = "text")
    private Delivery.Platform platform;

    @Column(name = "token", nullable = false, columnDefinition = "text")
    private String token;

    @Column(name = "token_digest", nullable = false, columnDefinition = "bytea")
    private byte[] tokenDigest;

    @Column(name = "apns_environment", columnDefinition = "text")
    private String apnsEnvironment;

    @Column(name = "app_locale", columnDefinition = "text")
    private String appLocale;

    @Column(name = "app_version", columnDefinition = "text")
    private String appVersion;

    @Column(name = "registration_version", nullable = false)
    private int registrationVersion;

    @Column(name = "client_sequence", nullable = false)
    private long clientSequence;

    @Column(name = "active", nullable = false)
    private boolean active;

    @Enumerated(EnumType.STRING)
    @Column(name = "inactive_reason", columnDefinition = "text")
    private PushDeviceInactiveReason inactiveReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PushDevice() {}

    public PushDevice(
            UUID id,
            UUID installationId,
            UUID userId,
            String sessionId,
            Delivery.Platform platform,
            String token,
            byte[] tokenDigest,
            String apnsEnvironment,
            String appLocale,
            String appVersion,
            int registrationVersion,
            long clientSequence,
            boolean active,
            PushDeviceInactiveReason inactiveReason,
            Instant createdAt,
            Instant lastSeenAt,
            Instant updatedAt) {
        this.id = Objects.requireNonNull(id);
        this.installationId = Objects.requireNonNull(installationId);
        this.userId = Objects.requireNonNull(userId);
        this.sessionId = Objects.requireNonNull(sessionId);
        this.platform = Objects.requireNonNull(platform);
        this.token = Objects.requireNonNull(token);
        this.tokenDigest = Objects.requireNonNull(tokenDigest).clone();
        this.apnsEnvironment = apnsEnvironment;
        this.appLocale = appLocale;
        this.appVersion = appVersion;
        this.registrationVersion = registrationVersion;
        this.clientSequence = clientSequence;
        this.active = active;
        this.inactiveReason = inactiveReason;
        this.createdAt = Objects.requireNonNull(createdAt);
        this.lastSeenAt = Objects.requireNonNull(lastSeenAt);
        this.updatedAt = Objects.requireNonNull(updatedAt);
    }

    public UUID getId() {
        return id;
    }

    public UUID getInstallationId() {
        return installationId;
    }

    public UUID getUserId() {
        return userId;
    }

    public String getSessionId() {
        return sessionId;
    }

    public Delivery.Platform getPlatform() {
        return platform;
    }

    public String getToken() {
        return token;
    }

    public byte[] getTokenDigest() {
        return tokenDigest == null ? null : tokenDigest.clone();
    }

    public String getApnsEnvironment() {
        return apnsEnvironment;
    }

    public String getAppLocale() {
        return appLocale;
    }

    public String getAppVersion() {
        return appVersion;
    }

    public int getRegistrationVersion() {
        return registrationVersion;
    }

    public long getClientSequence() {
        return clientSequence;
    }

    public boolean isActive() {
        return active;
    }

    public PushDeviceInactiveReason getInactiveReason() {
        return inactiveReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "PushDevice[id=" + id
                + ", installationId=" + installationId
                + ", userId=" + userId
                + ", platform=" + platform
                + ", registrationVersion=" + registrationVersion
                + ", clientSequence=" + clientSequence
                + ", active=" + active
                + ", inactiveReason=" + inactiveReason + "]";
    }
}
