package vn.unicom.thi360;

import static org.assertj.core.api.Assertions.assertThat;

import com.redis.testcontainers.RedisContainer;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import vn.unicom.thi360.shared.security.TestSecurity;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Testcontainers
class OpsModuleBootstrapIT {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final RedisContainer REDIS = new RedisContainer(DockerImageName.parse("redis:7-alpine"));

    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource({"api,empty", "api,legacy", "worker,empty", "worker,legacy"})
    void createsSchemasAndGrantsAgreedOperationsDefaults(String profile, String baseline) {
        String url = PublishedExamSetSupport.createDatabase(POSTGRES, profile + "_" + baseline);
        var dataSource = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
        var jdbc = new JdbcTemplate(dataSource);
        boolean legacy = baseline.equals("legacy");
        if (legacy) {
            Flyway.configure().dataSource(dataSource).defaultSchema("shared")
                    .schemas("shared", "identity", "catalog", "audit", "classroom", "questionbank", "exam",
                            "commerce", "attempt")
                    .target("202612012326").placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load().migrate();
            assertThat(jdbc.update("update identity.role set name = 'Legacy operations' where code = 'OPERATIONS'"))
                    .isOne();
        }
        String schemas = "select nspname from pg_namespace where nspname in ('support', 'reporting')";
        assertThat(jdbc.queryForList(schemas, String.class)).isEmpty();

        String key = Base64.getEncoder().encodeToString(new SecureRandom().generateSeed(32));
        try (var context = new SpringApplicationBuilder(Thi360Application.class, TestSecurity.class).run(
                "--spring.profiles.active=" + profile,
                "--server.port=0", "--server.address=127.0.0.1",
                "--spring.datasource.url=" + url,
                "--spring.datasource.username=" + POSTGRES.getUsername(),
                "--spring.datasource.password=" + POSTGRES.getPassword(),
                "--spring.data.redis.host=" + REDIS.getHost(),
                "--spring.data.redis.port=" + REDIS.getMappedPort(6379),
                "--thi360.keycloak.realm=ops-bootstrap", "--thi360.keycloak.url=http://keycloak.invalid",
                "--thi360.ctx.secret=" + key, "--thi360.security.principal-key=" + key, "--thi360.token.pepper=" + key,
                "--thi360.s3.mode=memory", "--thi360.file.enc-key=" + key,
                "--thi360.vnpay.mode=MOCK", "--thi360.vnpay.mock-secret=" + key,
                "--thi360.vnpay.mock-tmn-code=BOOTSTRAP")) {
            assertThat(context instanceof WebServerApplicationContext).isEqualTo(profile.equals("api"));
            assertThat(jdbc.queryForList(schemas, String.class)).containsExactlyInAnyOrder("support", "reporting");
            assertThat(jdbc.queryForList("""
                    select r.code_normalized || ':' || p.code
                    from identity.role_permission rp
                    join identity.role r on r.id = rp.role_id
                    join identity.permission p on p.id = rp.permission_id
                    where p.code in ('SUPPORT.VIEW', 'SUPPORT.MODIFY', 'SUPPORT.MANAGE',
                                     'REPORT.VIEW', 'REPORT.EXPORT')
                    """, String.class)).containsExactlyInAnyOrder(
                    "system_admin:SUPPORT.VIEW",
                    "system_admin:SUPPORT.MODIFY",
                    "system_admin:SUPPORT.MANAGE",
                    "system_admin:REPORT.VIEW",
                    "system_admin:REPORT.EXPORT",
                    "operations:SUPPORT.VIEW",
                    "operations:SUPPORT.MODIFY",
                    "operations:REPORT.VIEW");
            assertThat(jdbc.queryForList("""
                    select p.code from identity.user_permission up
                    join identity.permission p on p.id = up.permission_id
                    where p.code in ('SUPPORT.VIEW', 'SUPPORT.MODIFY', 'SUPPORT.MANAGE',
                                     'REPORT.VIEW', 'REPORT.EXPORT')
                    """, String.class)).isEmpty();
            if (legacy) {
                assertThat(jdbc.queryForObject("select name from identity.role where code = 'OPERATIONS'", String.class))
                        .isEqualTo("Legacy operations");
            }
        }
    }
}
