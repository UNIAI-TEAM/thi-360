package vn.unicom.thi360.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** R-2 AC-10: {@code THI360_DB_POOL_*} tới đúng pool Hikari thật; không đặt thì dùng mặc định ghi trong .env.example. */
class DataSourcePoolConfigIT {

    private static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @BeforeAll
    static void startDatabase() {
        POSTGRES.start();
    }

    @AfterAll
    static void stopDatabase() {
        POSTGRES.stop();
    }

    @Test
    void variablesReachThePool() {
        runner().withPropertyValues("THI360_DB_POOL_MAX=7", "THI360_DB_POOL_TIMEOUT=1234").run(context -> {
            HikariDataSource dataSource = context.getBean(HikariDataSource.class);
            try (Connection connection = dataSource.getConnection()) {
                assertThat(connection.isValid(2)).isTrue();
            }
            assertThat(dataSource.getMaximumPoolSize()).isEqualTo(7);
            assertThat(dataSource.getConnectionTimeout()).isEqualTo(1234);
        });
    }

    @Test
    void unsetVariablesUseTheDefaultsDocumentedInEnvExample() throws IOException {
        Map<String, String> envExample = readEnvExample();
        runner().run(context -> {
            HikariDataSource dataSource = context.getBean(HikariDataSource.class);
            assertThat(dataSource.getMaximumPoolSize())
                    .isEqualTo(Integer.parseInt(envExample.get("THI360_DB_POOL_MAX")));
            assertThat(dataSource.getConnectionTimeout())
                    .isEqualTo(Long.parseLong(envExample.get("THI360_DB_POOL_TIMEOUT")));
        });
    }

    @Test
    void testProfileKeepsEachCachedContextPoolSmall() {
        runner().withPropertyValues("spring.profiles.active=test").run(context ->
                assertThat(context.getBean(HikariDataSource.class).getMaximumPoolSize()).isEqualTo(4));
    }

    private static ApplicationContextRunner runner() {
        return new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class))
                .withUserConfiguration(DataSourcePoolConfig.class)
                .withPropertyValues(
                        "THI360_DB_URL=" + POSTGRES.getJdbcUrl(),
                        "THI360_DB_USER=" + POSTGRES.getUsername(),
                        "THI360_DB_PASSWORD=" + POSTGRES.getPassword());
    }

    private static Map<String, String> readEnvExample() throws IOException {
        Path file = Files.exists(Path.of("..", ".env.example")) ? Path.of("..", ".env.example") : Path.of(".env.example");
        return Files.readAllLines(file).stream()
                .filter(line -> line.startsWith("THI360_DB_POOL_"))
                .map(line -> line.split("=", 2))
                .collect(Collectors.toMap(pair -> pair[0], pair -> pair[1].trim()));
    }
}
