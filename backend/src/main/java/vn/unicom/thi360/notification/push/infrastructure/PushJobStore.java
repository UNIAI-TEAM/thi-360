package vn.unicom.thi360.notification.push.infrastructure;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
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

    private static final String INSERT_BATCH_SQL = """
            INSERT INTO notification.push_job (
                id, notification_id, user_id, announcement_id,
                registration_id, registration_version, platform,
                status, attempts, created_at, deadline_at, next_attempt_at
            )
            SELECT u.id,
                   u.notification_id,
                   u.user_id,
                   u.announcement_id,
                   u.registration_id,
                   u.registration_version,
                   u.platform,
                   'PENDING',
                   0,
                   u.created_at,
                   u.deadline_at,
                   u.next_attempt_at
            FROM unnest(
                ?::uuid[],
                ?::uuid[],
                ?::uuid[],
                ?::uuid[],
                ?::uuid[],
                ?::int[],
                ?::text[],
                ?::timestamptz[],
                ?::timestamptz[],
                ?::timestamptz[]
            ) AS u(
                id, notification_id, user_id, announcement_id,
                registration_id, registration_version, platform,
                created_at, deadline_at, next_attempt_at
            )
            ON CONFLICT (notification_id, registration_id, registration_version) DO NOTHING
            """;

    private static final String CLAIM_BATCH_SQL = """
            WITH candidates AS (
                SELECT id
                FROM notification.push_job
                WHERE platform = ?
                  AND status = 'PENDING'
                  AND next_attempt_at <= ?
                  AND deadline_at > ?
                  AND attempts < 5
                  AND (claim_token IS NULL OR lease_until < ?)
                ORDER BY next_attempt_at ASC, created_at ASC, id ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.push_job j
            SET claim_token = ?,
                lease_until = ?
            FROM candidates
            WHERE j.id = candidates.id
            RETURNING j.id, j.notification_id, j.user_id, j.announcement_id,
                      j.registration_id, j.registration_version, j.platform,
                      j.attempts, j.created_at, j.deadline_at, j.next_attempt_at,
                      j.claim_token, j.lease_until
            """;

    private static final String CAS_INCREMENT_ATTEMPT_SQL = """
            UPDATE notification.push_job
            SET attempts = attempts + 1,
                next_attempt_at = ?
            WHERE id = ?
              AND claim_token = ?
              AND lease_until > ?
              AND deadline_at > ?
              AND status = 'PENDING'
              AND attempts < 5
            """;

    private static final String CAS_MARK_ACCEPTED_SQL = """
            UPDATE notification.push_job
            SET status = 'ACCEPTED',
                final_reason = NULL,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = ?
              AND claim_token = ?
              AND status = 'PENDING'
            """;

    private static final String CAS_MARK_FAILED_SQL = """
            UPDATE notification.push_job
            SET status = 'FAILED',
                final_reason = ?,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = ?
              AND claim_token = ?
              AND status = 'PENDING'
            """;

    private static final String CAS_SCHEDULE_RETRY_SQL = """
            UPDATE notification.push_job
            SET next_attempt_at = ?,
                claim_token = NULL,
                lease_until = NULL
            WHERE id = ?
              AND claim_token = ?
              AND status = 'PENDING'
            """;

    private static final String FAIL_UNCLAIMED_FOR_PLATFORM_SQL = """
            WITH targets AS (
                SELECT id
                FROM notification.push_job
                WHERE platform = ?
                  AND status = 'PENDING'
                  AND (claim_token IS NULL OR lease_until < ?)
                ORDER BY id ASC
                FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.push_job j
            SET status = 'FAILED',
                final_reason = ?,
                claim_token = NULL,
                lease_until = NULL
            FROM targets
            WHERE j.id = targets.id
            RETURNING j.id, j.platform, j.final_reason, j.attempts
            """;

    private static final String SWEEP_PAST_DEADLINE_SQL = """
            WITH expired AS (
                SELECT id
                FROM notification.push_job
                WHERE status = 'PENDING'
                  AND deadline_at <= ?
                  AND (claim_token IS NULL OR lease_until < ?)
                ORDER BY id ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.push_job j
            SET status = 'FAILED',
                final_reason = CASE
                    WHEN j.platform = 'IOS' AND ? THEN 'CHANNEL_DISABLED'
                    WHEN j.platform = 'ANDROID' AND ? THEN 'CHANNEL_DISABLED'
                    ELSE 'DEADLINE_EXCEEDED'
                END,
                claim_token = NULL,
                lease_until = NULL
            FROM expired
            WHERE j.id = expired.id
            RETURNING j.id, j.platform, j.final_reason, j.attempts
            """;

    private static final String SWEEP_EXHAUSTED_SQL = """
            WITH exhausted AS (
                SELECT id
                FROM notification.push_job
                WHERE status = 'PENDING'
                  AND attempts >= 5
                  AND (claim_token IS NULL OR lease_until < ?)
                ORDER BY id ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.push_job j
            SET status = 'FAILED',
                final_reason = 'RETRIES_EXHAUSTED',
                claim_token = NULL,
                lease_until = NULL
            FROM exhausted
            WHERE j.id = exhausted.id
            RETURNING j.id, j.platform, j.final_reason, j.attempts
            """;

    private static final String SWEEP_RELEASE_STALE_LEASE_SQL = """
            WITH stale AS (
                SELECT id
                FROM notification.push_job
                WHERE status = 'PENDING'
                  AND claim_token IS NOT NULL
                  AND lease_until < ?
                  AND deadline_at > ?
                  AND attempts < 5
                ORDER BY id ASC
                LIMIT ?
                FOR UPDATE SKIP LOCKED
            )
            UPDATE notification.push_job j
            SET claim_token = NULL,
                lease_until = NULL
            FROM stale
            WHERE j.id = stale.id
            """;

    private static final String RELEASE_CLAIMS_SQL = """
            UPDATE notification.push_job
            SET claim_token = NULL,
                lease_until = NULL
            WHERE claim_token = ?
              AND id = ANY(?::uuid[])
              AND status = 'PENDING'
            """;

    private final JdbcTemplate jdbcTemplate;

    public PushJobStore(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
    }

    public int insertBatch(List<NewPushJob> jobs) {
        if (jobs == null || jobs.isEmpty()) {
            return 0;
        }
        int n = jobs.size();
        UUID[] ids = new UUID[n];
        UUID[] notificationIds = new UUID[n];
        UUID[] userIds = new UUID[n];
        UUID[] announcementIds = new UUID[n];
        UUID[] registrationIds = new UUID[n];
        Integer[] registrationVersions = new Integer[n];
        String[] platforms = new String[n];
        OffsetDateTime[] createdAts = new OffsetDateTime[n];
        OffsetDateTime[] deadlineAts = new OffsetDateTime[n];
        OffsetDateTime[] nextAttemptAts = new OffsetDateTime[n];

        for (int i = 0; i < n; i++) {
            NewPushJob job = jobs.get(i);
            ids[i] = job.id();
            notificationIds[i] = job.notificationId();
            userIds[i] = job.userId();
            announcementIds[i] = job.announcementId();
            registrationIds[i] = job.registrationId();
            registrationVersions[i] = job.registrationVersion();
            platforms[i] = job.platform().name();
            createdAts[i] = utc(job.createdAt());
            deadlineAts[i] = utc(job.deadlineAt());
            nextAttemptAts[i] = utc(job.nextAttemptAt());
        }

        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_BATCH_SQL);
            ps.setArray(1, con.createArrayOf("uuid", ids));
            ps.setArray(2, con.createArrayOf("uuid", notificationIds));
            ps.setArray(3, con.createArrayOf("uuid", userIds));
            ps.setArray(4, con.createArrayOf("uuid", announcementIds));
            ps.setArray(5, con.createArrayOf("uuid", registrationIds));
            ps.setArray(6, con.createArrayOf("int4", registrationVersions));
            ps.setArray(7, con.createArrayOf("text", platforms));
            ps.setArray(8, con.createArrayOf("timestamptz", createdAts));
            ps.setArray(9, con.createArrayOf("timestamptz", deadlineAts));
            ps.setArray(10, con.createArrayOf("timestamptz", nextAttemptAts));
            return ps;
        });
    }

    public List<ClaimedPushJob> claimBatch(
            PushChannel.Platform platform, int limit, Instant now, Instant leaseUntil, UUID claimToken) {
        if (limit <= 0) {
            return List.of();
        }
        OffsetDateTime nowUtc = utc(now);
        OffsetDateTime leaseUntilUtc = utc(leaseUntil);
        return jdbcTemplate.query(
                CLAIM_BATCH_SQL,
                ps -> {
                    ps.setString(1, platform.name());
                    ps.setObject(2, nowUtc);
                    ps.setObject(3, nowUtc);
                    ps.setObject(4, nowUtc);
                    ps.setInt(5, limit);
                    ps.setObject(6, claimToken);
                    ps.setObject(7, leaseUntilUtc);
                },
                (rs, rowNum) -> mapClaimed(rs));
    }

    public boolean casIncrementAttempt(
            UUID jobId, UUID claimToken, Instant now, Instant nextAttemptAt) {
        OffsetDateTime nowUtc = utc(now);
        return jdbcTemplate.update(CAS_INCREMENT_ATTEMPT_SQL, ps -> {
            ps.setObject(1, utc(nextAttemptAt));
            ps.setObject(2, jobId);
            ps.setObject(3, claimToken);
            ps.setObject(4, nowUtc);
            ps.setObject(5, nowUtc);
        }) == 1;
    }

    public boolean casMarkAccepted(UUID jobId, UUID claimToken) {
        return jdbcTemplate.update(CAS_MARK_ACCEPTED_SQL, ps -> {
            ps.setObject(1, jobId);
            ps.setObject(2, claimToken);
        }) == 1;
    }

    public boolean casMarkFailed(UUID jobId, UUID claimToken, PushJobFailureReason reason) {
        return jdbcTemplate.update(CAS_MARK_FAILED_SQL, ps -> {
            ps.setString(1, reason.name());
            ps.setObject(2, jobId);
            ps.setObject(3, claimToken);
        }) == 1;
    }

    public boolean casScheduleRetry(UUID jobId, UUID claimToken, Instant nextAttemptAt) {
        return jdbcTemplate.update(CAS_SCHEDULE_RETRY_SQL, ps -> {
            ps.setObject(1, utc(nextAttemptAt));
            ps.setObject(2, jobId);
            ps.setObject(3, claimToken);
        }) == 1;
    }

    public List<FailedJobInfo> failUnclaimedForPlatform(
            PushChannel.Platform platform, Instant now, PushJobFailureReason reason) {
        OffsetDateTime nowUtc = utc(now);
        return jdbcTemplate.query(
                FAIL_UNCLAIMED_FOR_PLATFORM_SQL,
                ps -> {
                    ps.setString(1, platform.name());
                    ps.setObject(2, nowUtc);
                    ps.setString(3, reason.name());
                },
                (rs, rowNum) -> mapFailed(rs));
    }

    public SweepResult sweepExpired(
            Instant now, boolean iosNotConfigured, boolean androidNotConfigured, int limit) {
        if (limit <= 0) {
            return SweepResult.empty();
        }
        OffsetDateTime nowUtc = utc(now);
        List<FailedJobInfo> failed = new ArrayList<>();
        failed.addAll(jdbcTemplate.query(
                SWEEP_PAST_DEADLINE_SQL,
                ps -> {
                    ps.setObject(1, nowUtc);
                    ps.setObject(2, nowUtc);
                    ps.setInt(3, limit);
                    ps.setBoolean(4, iosNotConfigured);
                    ps.setBoolean(5, androidNotConfigured);
                },
                (rs, rowNum) -> mapFailed(rs)));

        failed.addAll(jdbcTemplate.query(
                SWEEP_EXHAUSTED_SQL,
                ps -> {
                    ps.setObject(1, nowUtc);
                    ps.setInt(2, limit);
                },
                (rs, rowNum) -> mapFailed(rs)));

        int released = jdbcTemplate.update(SWEEP_RELEASE_STALE_LEASE_SQL, ps -> {
            ps.setObject(1, nowUtc);
            ps.setObject(2, nowUtc);
            ps.setInt(3, limit);
        });

        return new SweepResult(List.copyOf(failed), released);
    }

    public int releaseClaims(UUID claimToken, Collection<UUID> jobIds) {
        if (jobIds == null || jobIds.isEmpty()) {
            return 0;
        }
        UUID[] idArray = jobIds.toArray(UUID[]::new);
        return jdbcTemplate.update(con -> {
            PreparedStatement ps = con.prepareStatement(RELEASE_CLAIMS_SQL);
            ps.setObject(1, claimToken);
            ps.setArray(2, con.createArrayOf("uuid", idArray));
            return ps;
        });
    }

    public long countPending() {
        Long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM notification.push_job WHERE status = 'PENDING'", Long.class);
        return count == null ? 0L : count;
    }

    private static ClaimedPushJob mapClaimed(ResultSet rs) throws SQLException {
        return new ClaimedPushJob(
                rs.getObject("id", UUID.class),
                rs.getObject("notification_id", UUID.class),
                rs.getObject("user_id", UUID.class),
                rs.getObject("announcement_id", UUID.class),
                rs.getObject("registration_id", UUID.class),
                rs.getInt("registration_version"),
                PushChannel.Platform.valueOf(rs.getString("platform")),
                rs.getInt("attempts"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("deadline_at", OffsetDateTime.class).toInstant(),
                rs.getObject("next_attempt_at", OffsetDateTime.class).toInstant(),
                rs.getObject("claim_token", UUID.class),
                rs.getObject("lease_until", OffsetDateTime.class).toInstant());
    }

    private static FailedJobInfo mapFailed(ResultSet rs) throws SQLException {
        return new FailedJobInfo(
                rs.getObject("id", UUID.class),
                PushChannel.Platform.valueOf(rs.getString("platform")),
                PushJobFailureReason.valueOf(rs.getString("final_reason")),
                rs.getInt("attempts"));
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
