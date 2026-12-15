package vn.unicom.thi360.attempt.notification;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.PrincipalKeyProperties;
import vn.unicom.thi360.shared.security.PrincipalTag;
import vn.unicom.thi360.shared.security.Realm;

@Service
public class StudentNotificationQuery {

    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 50;
    public static final String AUDIT_MODULE = "attempt";
    public static final String AUDIT_TARGET_TYPE = "STUDENT_NOTIFICATION";
    public static final String AUDIT_ACTION_READ = "STUDENT_NOTIFICATION_READ";
    public static final String AUDIT_ACTION_READ_ALL = "STUDENT_NOTIFICATION_READ_ALL";

    private static final String MARK_READ_SQL = """
            UPDATE attempt.student_notification
            SET read_at = ?
            WHERE id = ? AND user_id = ? AND read_at IS NULL
            RETURNING attempt_id, announcement_id, kind
            """;

    private static final String MARK_ALL_READ_SQL = """
            UPDATE attempt.student_notification
            SET read_at = ?
            WHERE user_id = ? AND read_at IS NULL
            """;

    private static final String MARK_ALL_SYSTEM_READ_SQL = """
            UPDATE attempt.student_notification
            SET read_at = ?
            WHERE user_id = ? AND read_at IS NULL AND kind <> 'ANNOUNCEMENT'
            """;

    private final StudentNotificationRepository repository;
    private final JdbcTemplate jdbcTemplate;
    private final AuditRecorder auditRecorder;
    private final Clock clock;
    private final RealtimePublisher realtimePublisher;
    private final PrincipalKeyProperties principalKeyProperties;

    public StudentNotificationQuery(
            StudentNotificationRepository repository,
            JdbcTemplate jdbcTemplate,
            AuditRecorder auditRecorder,
            Clock clock,
            RealtimePublisher realtimePublisher,
            PrincipalKeyProperties principalKeyProperties) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
        this.auditRecorder = Objects.requireNonNull(auditRecorder, "auditRecorder must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.realtimePublisher = Objects.requireNonNull(realtimePublisher, "realtimePublisher must not be null");
        this.principalKeyProperties =
                Objects.requireNonNull(principalKeyProperties, "principalKeyProperties must not be null");
    }

    public sealed interface ReadAllResult permits ReadAllResult.Ok, ReadAllResult.Mismatch {
        record Ok(int changedRows) implements ReadAllResult {}

        record Mismatch() implements ReadAllResult {}
    }

    @Transactional(readOnly = true)
    public Page<NotificationView> list(UUID userId, int page, int size, boolean includeAnnouncement) {
        Objects.requireNonNull(userId, "userId must not be null");
        int safePage = Math.max(0, page);
        int safeSize = Math.min(Math.max(1, size), MAX_PAGE_SIZE);
        Pageable pageable = PageRequest.of(safePage, safeSize, Sort.by(Sort.Order.desc("id")));
        Page<StudentNotification> rows = includeAnnouncement
                ? repository.findByUserIdOrderByCreatedAtDesc(userId, pageable)
                : repository.findByUserIdAndKindNotOrderByCreatedAtDesc(
                        userId, StudentNotificationWriter.Kind.ANNOUNCEMENT, pageable);
        return rows.map(NotificationView::from);
    }

    @Transactional(readOnly = true)
    public long unread(UUID userId, boolean includeAnnouncement) {
        Objects.requireNonNull(userId, "userId must not be null");
        return includeAnnouncement
                ? repository.countByUserIdAndReadAtIsNull(userId)
                : repository.countByUserIdAndReadAtIsNullAndKindNot(
                        userId, StudentNotificationWriter.Kind.ANNOUNCEMENT);
    }

    @Transactional(readOnly = true)
    public NotificationView get(UUID userId, UUID id) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(id, "id must not be null");
        return repository.findByIdAndUserId(id, userId)
                .map(NotificationView::from)
                .orElseThrow(() -> new NotFoundException("NOT_FOUND", null));
    }

    @Transactional
    public void markRead(UUID userId, UUID id) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(id, "id must not be null");
        Instant now = Instant.now(clock);
        List<MarkedNotification> updated = jdbcTemplate.query(
                MARK_READ_SQL,
                (rs, rowNum) -> new MarkedNotification(
                        rs.getObject("attempt_id", UUID.class),
                        rs.getObject("announcement_id", UUID.class),
                        rs.getString("kind")),
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                id,
                userId);
        if (updated.isEmpty()) {
            if (repository.findByIdAndUserId(id, userId).isEmpty()) {
                throw new NotFoundException("NOT_FOUND", null);
            }
            return;
        }
        MarkedNotification row = updated.getFirst();
        Map<String, Object> after = new LinkedHashMap<>();
        if (row.attemptId() != null) {
            after.put("attemptId", row.attemptId().toString());
        }
        if (row.announcementId() != null) {
            after.put("announcementId", row.announcementId().toString());
        }
        after.put("kind", row.kind());
        after.put("readAt", now.toString());
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, AUDIT_ACTION_READ)
                .target(AUDIT_TARGET_TYPE, id.toString(), row.kind())
                .after(after)
                .build());
        emitLearnerBell(userId);
    }

    @Transactional
    public void markAllRead(UUID userId) {
        readAll(userId, Set.of(), Optional.empty());
    }

    @Transactional
    public ReadAllResult readAll(
            UUID userId, Set<StudentNotificationWriter.Kind> supports, Optional<String> expectedPrincipal) {
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(supports, "supports must not be null");
        Objects.requireNonNull(expectedPrincipal, "expectedPrincipal must not be null");

        if (expectedPrincipal.isPresent()) {
            PrincipalTag actual = PrincipalTag.of(Realm.APP, userId, principalKeyProperties.keyBytes());
            if (!actual.matches(expectedPrincipal.get())) {
                return new ReadAllResult.Mismatch();
            }
        }

        boolean includeAnnouncement = supports.contains(StudentNotificationWriter.Kind.ANNOUNCEMENT);
        Instant now = Instant.now(clock);
        int updated = jdbcTemplate.update(
                includeAnnouncement ? MARK_ALL_READ_SQL : MARK_ALL_SYSTEM_READ_SQL,
                OffsetDateTime.ofInstant(now, ZoneOffset.UTC),
                userId);
        if (updated == 0) {
            return new ReadAllResult.Ok(0);
        }
        auditRecorder.record(AuditEvent.builder(AUDIT_MODULE, AUDIT_ACTION_READ_ALL)
                .target(AUDIT_TARGET_TYPE, userId.toString(), null)
                .after(Map.of(
                        "updatedCount", updated,
                        "readAt", now.toString()))
                .build());
        emitLearnerBell(userId);
        return new ReadAllResult.Ok(updated);
    }

    private void emitLearnerBell(UUID userId) {
        realtimePublisher.afterCommit(
                new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(userId, Realm.APP, null)));
    }

    private record MarkedNotification(UUID attemptId, UUID announcementId, String kind) {}
}
