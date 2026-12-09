package vn.unicom.thi360.support;

import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * Provisions a fresh PostgreSQL database inside the shared Testcontainers instance, migrates it to
 * the pre-R13/R11 baseline ({@link #BASELINE_VERSION}), runs caller-supplied legacy-shape SQL
 * against the old schema, and returns its JDBC URL so a Spring context can migrate forward over
 * the exact same database.
 */
public final class LegacyShapeDatabase {

    public static final String BASELINE_VERSION = "202612081735";

    private static final String[] SCHEMAS = {
        "shared",
        "identity",
        "catalog",
        "audit",
        "classroom",
        "questionbank",
        "exam",
        "commerce",
        "attempt",
        "support",
        "reporting"
    };

    private LegacyShapeDatabase() {
    }

    public static String createAndSeed(
            PostgreSQLContainer<?> postgres, String dbName, Consumer<JdbcTemplate> legacySeeder) {
        String url = PublishedExamSetSupport.createDatabase(postgres, dbName);
        var dataSource = new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .defaultSchema("shared")
                .schemas(SCHEMAS)
                .table("flyway_schema_history")
                .locations("classpath:db/migration")
                .placeholders(Map.of("auditAppRole", postgres.getUsername()))
                .target(BASELINE_VERSION)
                .load()
                .migrate();
        if (legacySeeder != null) {
            legacySeeder.accept(new JdbcTemplate(dataSource));
        }
        return url;
    }

    public static void pointAt(DynamicPropertyRegistry registry, String url) {
        PublishedExamSetSupport.pointAt(registry, url);
    }

    public static void insertStudent(JdbcTemplate jdbc, UUID userId, String username, String fullName) {
        Long next = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String code = String.format(java.util.Locale.ROOT, "U%06d", next);
        String email = username + "@thi360.test";
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false)
                """,
                userId,
                code,
                username,
                username.toLowerCase(java.util.Locale.ROOT),
                fullName,
                email,
                email.toLowerCase(java.util.Locale.ROOT));
    }
}
