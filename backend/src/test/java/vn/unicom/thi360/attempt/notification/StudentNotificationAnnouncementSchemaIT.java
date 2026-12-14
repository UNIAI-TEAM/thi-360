package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.support.PublishedExamSetSupport;

class StudentNotificationAnnouncementSchemaIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    private final List<UUID> createdUserIds = new ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID userId : createdUserIds) {
            jdbc.update("DELETE FROM attempt.student_notification WHERE user_id = ?", userId);
        }
        createdUserIds.clear();
    }

    @Test
    void acceptsValidSystemAndAnnouncementRows() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID attemptId = Ids.newId();
        UUID announcementId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ESSAY_GRADED', ?, ?, NULL, '{"examName":"Đề 1"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "SCHEMA_SYS:" + attemptId,
                attemptId);

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"Tin mới","body":"Nội dung"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "ANNOUNCEMENT:" + announcementId + ":" + userId,
                announcementId);

        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.student_notification WHERE user_id = ?",
                Integer.class,
                userId);
        assertThat(count).isEqualTo(2);
    }

    @Test
    void checksRejectInvalidKindAttemptAndAnnouncementCombinations() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID attemptId = Ids.newId();
        UUID announcementId = Ids.newId();

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, ?, ?, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_ANN_WITH_ATTEMPT:" + Ids.newId(),
                attemptId,
                announcementId));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ESSAY_GRADED', ?, NULL, NULL, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_SYS_NO_ATTEMPT:" + Ids.newId()));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, NULL, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_ANN_NO_ID:" + Ids.newId()));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'APPEAL_APPROVED', ?, ?, ?, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_SYS_WITH_ANN:" + Ids.newId(),
                attemptId,
                announcementId));

        assertCheckViolation(() -> jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'UNKNOWN_KIND', ?, ?, NULL, '{}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "BAD_UNKNOWN:" + Ids.newId(),
                attemptId));
    }

    @Test
    void uniqueIndexRejectsDuplicateAnnouncementPerUser() {
        UUID userId = Ids.newId();
        createdUserIds.add(userId);
        UUID announcementId = Ids.newId();

        jdbc.update(
                """
                INSERT INTO attempt.student_notification
                    (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"T","body":"B"}'::jsonb)
                """,
                Ids.newId(),
                userId,
                "ANNOUNCEMENT:" + announcementId + ":" + userId + ":1",
                announcementId);

        assertThatThrownBy(() -> jdbc.update(
                        """
                        INSERT INTO attempt.student_notification
                            (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                        VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"T","body":"B"}'::jsonb)
                        """,
                        Ids.newId(),
                        userId,
                        "ANNOUNCEMENT:" + announcementId + ":" + userId + ":2",
                        announcementId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23505"));
    }

    @Test
    void upgradeFromPreAnnouncementMigrationPreservesLegacySystemRowsAndEnforcesChecks() throws Exception {
        String dbName = "notif_upgrade_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, dbName);
        try {
            var dataSource = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            String[] preUpgradeSchemas = Arrays.stream(ApplicationFlyway.schemas())
                    .filter(s -> !s.equals("notification"))
                    .toArray(String[]::new);

            Flyway.configure()
                    .dataSource(dataSource)
                    .outOfOrder(false)
                    .defaultSchema("shared")
                    .schemas(preUpgradeSchemas)
                    .table("flyway_schema_history")
                    .locations("classpath:db/migration")
                    .target("202612130500")
                    .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load()
                    .migrate();

            JdbcTemplate upgradedJdbc = new JdbcTemplate(dataSource);
            assertThat(upgradedJdbc.queryForObject(
                            "SELECT COUNT(*) FROM information_schema.schemata WHERE schema_name = 'notification'",
                            Integer.class))
                    .isZero();
            assertThat(upgradedJdbc.queryForObject(
                            """
                            SELECT COUNT(*) FROM information_schema.columns
                            WHERE table_schema = 'attempt'
                              AND table_name = 'student_notification'
                              AND column_name = 'announcement_id'
                            """,
                            Integer.class))
                    .isZero();

            UUID userId = Ids.newId();
            Instant base = Instant.parse("2026-12-13T09:00:00Z");
            List<LegacyRow> legacyRows = List.of(
                    new LegacyRow(
                            Ids.newId(),
                            userId,
                            "ESSAY_GRADED",
                            "UPGRADE_GRADED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Văn 1\",\"score\":8.5,\"scaleMax\":10}",
                            base,
                            null),
                    new LegacyRow(
                            Ids.newId(),
                            userId,
                            "ESSAY_REGRADED",
                            "UPGRADE_REGRADED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Văn 2\",\"before\":7,\"after\":8.25}",
                            base.plusSeconds(60),
                            base.plusSeconds(300)),
                    new LegacyRow(
                            Ids.newId(),
                            userId,
                            "APPEAL_APPROVED",
                            "UPGRADE_APPROVED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Văn 3\",\"itemNumbers\":[1,2]}",
                            base.plusSeconds(120),
                            null),
                    new LegacyRow(
                            Ids.newId(),
                            userId,
                            "APPEAL_REJECTED",
                            "UPGRADE_REJECTED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Văn 4\",\"rejectReason\":\"Giữ nguyên điểm\"}",
                            base.plusSeconds(180),
                            base.plusSeconds(600)));

            for (LegacyRow row : legacyRows) {
                upgradedJdbc.update(
                        """
                        INSERT INTO attempt.student_notification
                            (id, user_id, kind, source_key, attempt_id, payload, created_at, read_at)
                        VALUES (?, ?, ?, ?, ?, CAST(? AS jsonb), ?, ?)
                        """,
                        row.id(),
                        row.userId(),
                        row.kind(),
                        row.sourceKey(),
                        row.attemptId(),
                        row.payloadJson(),
                        Timestamp.from(row.createdAt()),
                        row.readAt() == null ? null : Timestamp.from(row.readAt()));
            }

            Flyway latest = Flyway.configure()
                    .dataSource(dataSource)
                    .outOfOrder(false)
                    .defaultSchema("shared")
                    .schemas(ApplicationFlyway.schemas())
                    .table("flyway_schema_history")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load();
            latest.migrate();
            latest.validate();
            assertThat(latest.migrate().migrationsExecuted).isZero();

            List<String> appliedT1 = upgradedJdbc.queryForList(
                    """
                    SELECT version FROM shared.flyway_schema_history
                    WHERE success AND version IN ('202612150100', '202612150110')
                    ORDER BY installed_rank
                    """,
                    String.class);
            assertThat(appliedT1).containsExactly("202612150100", "202612150110");

            List<Map<String, Object>> actualRows = upgradedJdbc.queryForList(
                    """
                    SELECT id, user_id, kind, source_key, attempt_id, announcement_id,
                           payload::text AS payload_text, created_at, read_at
                    FROM attempt.student_notification
                    WHERE user_id = ?
                    ORDER BY created_at ASC
                    """,
                    userId);
            assertThat(actualRows).hasSize(4);
            for (int i = 0; i < legacyRows.size(); i++) {
                LegacyRow expected = legacyRows.get(i);
                Map<String, Object> actual = actualRows.get(i);
                assertThat(actual.get("id")).isEqualTo(expected.id());
                assertThat(actual.get("user_id")).isEqualTo(expected.userId());
                assertThat(actual.get("kind")).isEqualTo(expected.kind());
                assertThat(actual.get("source_key")).isEqualTo(expected.sourceKey());
                assertThat(actual.get("attempt_id")).isEqualTo(expected.attemptId());
                assertThat(actual.get("announcement_id")).isNull();
                assertThat(objectMapper.readTree((String) actual.get("payload_text")))
                        .isEqualTo(objectMapper.readTree(expected.payloadJson()));
                assertThat(((Timestamp) actual.get("created_at")).toInstant()).isEqualTo(expected.createdAt());
                Timestamp actualReadAt = (Timestamp) actual.get("read_at");
                if (expected.readAt() == null) {
                    assertThat(actualReadAt).isNull();
                } else {
                    assertThat(actualReadAt).isNotNull();
                    assertThat(actualReadAt.toInstant()).isEqualTo(expected.readAt());
                }
            }

            assertThat(upgradedJdbc.update(
                            "UPDATE attempt.student_notification SET read_at = read_at WHERE user_id = ?", userId))
                    .isEqualTo(4);

            UUID announcementId = Ids.newId();
            upgradedJdbc.update(
                    """
                    INSERT INTO attempt.student_notification
                        (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                    VALUES (?, ?, 'ANNOUNCEMENT', ?, NULL, ?, '{"title":"Sau nâng cấp","body":"OK"}'::jsonb)
                    """,
                    Ids.newId(),
                    userId,
                    "ANNOUNCEMENT:" + announcementId + ":" + userId,
                    announcementId);

            assertCheckViolation(() -> upgradedJdbc.update(
                    """
                    INSERT INTO attempt.student_notification
                        (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                    VALUES (?, ?, 'ANNOUNCEMENT', ?, ?, ?, '{"title":"Bad","body":"Bad"}'::jsonb)
                    """,
                    Ids.newId(),
                    userId,
                    "BAD_UPGRADE_ANN:" + Ids.newId(),
                    Ids.newId(),
                    Ids.newId()));

            assertCheckViolation(() -> upgradedJdbc.update(
                    """
                    INSERT INTO attempt.student_notification
                        (id, user_id, kind, source_key, attempt_id, announcement_id, payload)
                    VALUES (?, ?, 'ESSAY_GRADED', ?, NULL, NULL, '{}'::jsonb)
                    """,
                    Ids.newId(),
                    userId,
                    "BAD_UPGRADE_SYS:" + Ids.newId()));

            List<String> notifTables = upgradedJdbc.queryForList(
                    """
                    SELECT table_name FROM information_schema.tables
                    WHERE table_schema = 'notification'
                    """,
                    String.class);
            assertThat(notifTables)
                    .containsExactlyInAnyOrder(
                            "announcement", "announcement_selected_user", "announcement_recipient", "push_job");
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private record LegacyRow(
            UUID id,
            UUID userId,
            String kind,
            String sourceKey,
            UUID attemptId,
            String payloadJson,
            Instant createdAt,
            Instant readAt) {}

    private static void assertCheckViolation(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));
    }

    private static String sqlState(Throwable ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cursor = cursor.getCause();
        }
        return null;
    }
}
