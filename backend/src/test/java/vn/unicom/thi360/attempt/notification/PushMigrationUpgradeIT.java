package vn.unicom.thi360.attempt.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.support.PublishedExamSetSupport;

class PushMigrationUpgradeIT extends AbstractIntegrationTest {

    // Cập nhật mỗi khi K-2 đổi số.
    private static final String LAST_DEVELOP_VERSION = "202612141700";
    private static final String PUSH_ANNOUNCEMENT_SCHEMA_VERSION = "202612150100";
    private static final String PUSH_NOTIFICATION_MODULE_VERSION = "202612150110";
    private static final String PUSH_DEVICE_VERSION = "202612150120";
    private static final List<String> ORDERED_VERSIONS = List.of(
            LAST_DEVELOP_VERSION,
            PUSH_ANNOUNCEMENT_SCHEMA_VERSION,
            PUSH_NOTIFICATION_MODULE_VERSION,
            PUSH_DEVICE_VERSION);

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper objectMapper;

    @Test
    void upgradesFromLastDevelopMigrationPreservingSystemNotifications() throws Exception {
        String dbName = newTempDbName("push_upg_");
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, dbName);
        try {
            DriverManagerDataSource dataSource =
                    new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            String[] prePushSchemas = Arrays.stream(ApplicationFlyway.schemas())
                    .filter(schema -> !schema.equals("notification"))
                    .toArray(String[]::new);

            Flyway.configure()
                    .dataSource(dataSource)
                    .outOfOrder(false)
                    .defaultSchema("shared")
                    .schemas(prePushSchemas)
                    .table("flyway_schema_history")
                    .locations("classpath:db/migration")
                    .target(LAST_DEVELOP_VERSION)
                    .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load()
                    .migrate();

            JdbcTemplate targetJdbc = new JdbcTemplate(dataSource);
            List<String> pushHistoryBefore = targetJdbc.queryForList(
                    """
                    SELECT version FROM shared.flyway_schema_history
                    WHERE version IN (?, ?, ?)
                    """,
                    String.class,
                    PUSH_ANNOUNCEMENT_SCHEMA_VERSION,
                    PUSH_NOTIFICATION_MODULE_VERSION,
                    PUSH_DEVICE_VERSION);
            assertThat(pushHistoryBefore).isEmpty();
            assertThat(targetJdbc.queryForObject(
                            "SELECT success FROM shared.flyway_schema_history WHERE version = ?",
                            Boolean.class,
                            LAST_DEVELOP_VERSION))
                    .isTrue();

            UUID userId = Ids.newId();
            Instant base = Instant.parse("2026-12-14T10:00:00Z");
            List<SampleSystemNotification> sampleRows = List.of(
                    new SampleSystemNotification(
                            Ids.newId(),
                            userId,
                            "ESSAY_GRADED",
                            "PUSH_UPGRADE_GRADED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Ngữ Văn 1\",\"score\":8.5,\"scaleMax\":10}",
                            base,
                            null),
                    new SampleSystemNotification(
                            Ids.newId(),
                            userId,
                            "ESSAY_REGRADED",
                            "PUSH_UPGRADE_REGRADED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Ngữ Văn 2\",\"before\":7.0,\"after\":8.25}",
                            base.plusSeconds(60),
                            base.plusSeconds(240)),
                    new SampleSystemNotification(
                            Ids.newId(),
                            userId,
                            "APPEAL_APPROVED",
                            "PUSH_UPGRADE_APPROVED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Ngữ Văn 3\",\"itemNumbers\":[1,2]}",
                            base.plusSeconds(120),
                            null),
                    new SampleSystemNotification(
                            Ids.newId(),
                            userId,
                            "APPEAL_REJECTED",
                            "PUSH_UPGRADE_REJECTED:" + Ids.newId(),
                            Ids.newId(),
                            "{\"examName\":\"Đề Ngữ Văn 4\",\"rejectReason\":\"Giữ nguyên điểm\"}",
                            base.plusSeconds(180),
                            base.plusSeconds(480)));

            for (SampleSystemNotification row : sampleRows) {
                targetJdbc.update(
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

            Flyway latest = latestFlyway(dataSource);
            var upgradeResult = latest.migrate();
            latest.validate();
            assertThat(upgradeResult.migrationsExecuted).isGreaterThanOrEqualTo(3);
            assertPushVersionsAppliedAfterDevelop(targetJdbc);

            List<Map<String, Object>> actualRows = targetJdbc.queryForList(
                    """
                    SELECT id, user_id, kind, source_key, attempt_id, announcement_id,
                           payload::text AS payload_text, created_at, read_at
                    FROM attempt.student_notification
                    WHERE user_id = ?
                    ORDER BY created_at ASC
                    """,
                    userId);
            assertThat(actualRows).hasSize(sampleRows.size());
            for (int i = 0; i < sampleRows.size(); i++) {
                SampleSystemNotification expected = sampleRows.get(i);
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

            assertThat(latest.migrate().migrationsExecuted).isZero();
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    @Test
    void migratesEmptyDatabaseToLatest() {
        String dbName = newTempDbName("push_clean_");
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, dbName);
        try {
            DriverManagerDataSource dataSource =
                    new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            Flyway latest = latestFlyway(dataSource);

            var result = latest.migrate();
            latest.validate();
            assertThat(result.migrationsExecuted).isPositive();

            JdbcTemplate targetJdbc = new JdbcTemplate(dataSource);
            assertPushVersionsAppliedAfterDevelop(targetJdbc);
            assertThat(latest.migrate().migrationsExecuted).isZero();
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private Flyway latestFlyway(DriverManagerDataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .outOfOrder(false)
                .defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .table("flyway_schema_history")
                .locations("classpath:db/migration")
                .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                .load();
    }

    private static void assertPushVersionsAppliedAfterDevelop(JdbcTemplate targetJdbc) {
        List<HistoryRow> rows = targetJdbc.query(
                """
                SELECT version, installed_rank, success
                FROM shared.flyway_schema_history
                WHERE version IN (?, ?, ?, ?)
                ORDER BY installed_rank ASC
                """,
                (rs, rowNum) -> new HistoryRow(
                        rs.getString("version"),
                        rs.getInt("installed_rank"),
                        rs.getBoolean("success")),
                LAST_DEVELOP_VERSION,
                PUSH_ANNOUNCEMENT_SCHEMA_VERSION,
                PUSH_NOTIFICATION_MODULE_VERSION,
                PUSH_DEVICE_VERSION);

        assertThat(rows)
                .extracting(HistoryRow::version)
                .containsExactlyElementsOf(ORDERED_VERSIONS);
        assertThat(rows).allSatisfy(row -> assertThat(row.success()).isTrue());
        for (int i = 1; i < rows.size(); i++) {
            assertThat(rows.get(i).installedRank()).isGreaterThan(rows.get(i - 1).installedRank());
        }
    }

    private static String newTempDbName(String prefix) {
        return prefix + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    private record HistoryRow(String version, int installedRank, boolean success) {}

    private record SampleSystemNotification(
            UUID id,
            UUID userId,
            String kind,
            String sourceKey,
            UUID attemptId,
            String payloadJson,
            Instant createdAt,
            Instant readAt) {}
}
