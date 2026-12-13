package vn.unicom.thi360.notification.push.infrastructure;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.notification.push.domain.PushJobFailureReason;
import vn.unicom.thi360.shared.push.PushChannel;

@Repository
public class PushJobStore {

    public record NewPushJob(
            UUID id,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            PushChannel.Platform platform,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt) {}

    public record ClaimedPushJob(
            UUID id,
            UUID notificationId,
            UUID userId,
            UUID announcementId,
            UUID registrationId,
            int registrationVersion,
            PushChannel.Platform platform,
            int attempts,
            Instant createdAt,
            Instant deadlineAt,
            Instant nextAttemptAt,
            UUID claimToken,
            Instant leaseUntil) {

        public RegistrationRef registrationRef() {
            return new RegistrationRef(registrationId, registrationVersion);
        }

        public ClaimedPushJob withIncrementedAttempt(Instant updatedNextAttemptAt) {
            return new ClaimedPushJob(
                    id,
                    notificationId,
                    userId,
                    announcementId,
                    registrationId,
                    registrationVersion,
                    platform,
                    attempts + 1,
                    createdAt,
                    deadlineAt,
                    updatedNextAttemptAt,
                    claimToken,
                    leaseUntil);
        }
    }

    public record FailedJobInfo(
            UUID id,
            PushChannel.Platform platform,
            PushJobFailureReason reason,
            int attempts) {}

    public record SweepResult(List<FailedJobInfo> failed, int releasedLeases) {
        public static SweepResult empty() {
            return new SweepResult(List.of(), 0);
        }
    }

    private final JdbcTemplate jdbcTemplate;

    public PushJobStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public int insertBatch(List<NewPushJob> jobs) {
        return 0;
    }

    public List<ClaimedPushJob> claimBatch(
            PushChannel.Platform platform, int limit, Instant now, Instant leaseUntil, UUID claimToken) {
        return List.of();
    }

    public boolean casIncrementAttempt(
            UUID jobId, UUID claimToken, Instant now, Instant nextAttemptAt) {
        return false;
    }

    public boolean casMarkAccepted(UUID jobId, UUID claimToken) {
        return false;
    }

    public boolean casMarkFailed(UUID jobId, UUID claimToken, PushJobFailureReason reason) {
        return false;
    }

    public boolean casScheduleRetry(UUID jobId, UUID claimToken, Instant nextAttemptAt) {
        return false;
    }

    public List<FailedJobInfo> failUnclaimedForPlatform(
            PushChannel.Platform platform, Instant now, PushJobFailureReason reason) {
        return List.of();
    }

    public SweepResult sweepExpired(
            Instant now, boolean iosNotConfigured, boolean androidNotConfigured, int limit) {
        return SweepResult.empty();
    }

    public int releaseClaims(UUID claimToken, Collection<UUID> jobIds) {
        return 0;
    }

    public long countPending() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE status = 'PENDING'", Long.class);
        return count == null ? 0L : count;
    }
}
