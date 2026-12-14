package vn.unicom.thi360.identity.supportgroup;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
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

class SupportGroupMigrationIT extends AbstractIntegrationTest {

    private static final String PRE_SUPPORT_GROUP_VERSION = "202612150120";
    private static final UUID DEMO_INTAKE_UUID = UUID.fromString("d15691d1-54c0-42b9-a3e8-dc44167a0d95");

    @Autowired private JdbcTemplate jdbc;

    @Test
    void migratesPreExistingTicketsIncidentsAndGrantsPreservingLinksAndCreatingLegacyGroups() throws Exception {
        String dbName = "sg_mig_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, dbName);
        try {
            var dataSource = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());

            Flyway.configure()
                    .dataSource(dataSource)
                    .outOfOrder(false)
                    .defaultSchema("shared")
                    .schemas(ApplicationFlyway.schemas())
                    .table("flyway_schema_history")
                    .locations("classpath:db/migration")
                    .target(PRE_SUPPORT_GROUP_VERSION)
                    .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load()
                    .migrate();

            var targetJdbc = new JdbcTemplate(dataSource);
            UUID ownerId = Ids.newId();
            UUID staffId = Ids.newId();
            UUID legacyFirst = UUID.fromString("00000000-0000-7000-8000-000000000001");
            UUID legacySecond = UUID.fromString("00000000-0000-7000-8000-000000000002");
            UUID intakeTicketId = Ids.newId();
            UUID legacyTicketId = Ids.newId();
            UUID intakeIncidentId = Ids.newId();
            UUID legacyIncidentId = Ids.newId();
            Timestamp now = Timestamp.from(Instant.parse("2026-12-14T08:00:00Z"));
            byte[] fp1 = new byte[] {1, 2, 3, 4};
            byte[] fp2 = new byte[] {5, 6, 7, 8};

            targetJdbc.update("""
                    INSERT INTO identity.ops_group_grant(realm, principal_id, kind, group_key)
                    VALUES ('APP', ?, 'QUEUE', ?), ('APP', ?, 'QUEUE', ?)
                    """, staffId, DEMO_INTAKE_UUID.toString(), staffId, legacyFirst.toString());

            targetJdbc.update("""
                    INSERT INTO support.ticket(id, owner_id, request_key, fingerprint, queue_id, category, channel, received_at)
                    VALUES (?, ?, 'req-intake', ?, ?, 'OTHER', 'WEB', ?),
                           (?, ?, 'req-legacy', ?, ?, 'OTHER', 'WEB', ?)
                    """,
                    intakeTicketId, ownerId, fp1, DEMO_INTAKE_UUID, now,
                    legacyTicketId, ownerId, fp2, legacyFirst, now);

            targetJdbc.update("""
                    INSERT INTO support.incident(id, queue_id, created_by, creator_realm, created_at, title)
                    VALUES (?, ?, ?, 'APP', ?, 'Sự cố tiếp nhận'),
                           (?, ?, ?, 'APP', ?, 'Sự cố nhóm cũ')
                    """,
                    intakeIncidentId, DEMO_INTAKE_UUID, staffId, now,
                    legacyIncidentId, legacySecond, staffId, now);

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

            List<GroupRow> groups = targetJdbc.query("""
                    SELECT id, name_vi, name_en, status, intake
                    FROM identity.support_group
                    ORDER BY intake DESC, id ASC
                    """, (rs, i) -> new GroupRow(
                    rs.getObject("id", UUID.class),
                    rs.getString("name_vi"),
                    rs.getString("name_en"),
                    rs.getString("status"),
                    rs.getBoolean("intake")));

            assertThat(groups).containsExactly(
                    new GroupRow(DEMO_INTAKE_UUID, "Tiếp nhận chung", "General intake", "ACTIVE", true),
                    new GroupRow(legacyFirst, "Nhóm cũ 1", "Legacy group 1", "INACTIVE", false),
                    new GroupRow(legacySecond, "Nhóm cũ 2", "Legacy group 2", "INACTIVE", false));

            assertThat(targetJdbc.queryForObject("""
                    SELECT sg.name_vi FROM support.ticket t
                    JOIN identity.support_group sg ON sg.id = t.queue_id
                    WHERE t.id = ?
                    """, String.class, intakeTicketId))
                    .isEqualTo("Tiếp nhận chung");

            assertThat(targetJdbc.queryForObject("SELECT queue_id FROM support.ticket WHERE id = ?",
                    UUID.class, legacyTicketId)).isEqualTo(legacyFirst);
            assertThat(targetJdbc.queryForObject("SELECT queue_id FROM support.incident WHERE id = ?",
                    UUID.class, intakeIncidentId)).isEqualTo(DEMO_INTAKE_UUID);
            assertThat(targetJdbc.queryForObject("SELECT queue_id FROM support.incident WHERE id = ?",
                    UUID.class, legacyIncidentId)).isEqualTo(legacySecond);

            assertThat(targetJdbc.queryForList("""
                    SELECT group_key::uuid FROM identity.ops_group_grant
                    WHERE principal_id = ? AND kind = 'QUEUE'
                    """, UUID.class, staffId))
                    .containsExactlyInAnyOrder(DEMO_INTAKE_UUID, legacyFirst);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }

    private record GroupRow(UUID id, String nameVi, String nameEn, String status, boolean intake) {}
}
