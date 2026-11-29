package vn.unicom.thi360;

import java.util.HashMap;
import java.util.Map;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import vn.unicom.thi360.shared.security.TestSecurity;

/**
 * Khởi động tiến trình worker riêng như khi triển khai ({@code SPRING_PROFILES_ACTIVE=worker}, không máy chủ
 * web) trên Testcontainers của {@link AbstractIntegrationTest}. Thuộc tính đi qua tham số dòng lệnh để thắng
 * {@code ${THI360_DB_URL:...}} của application.yml.
 */
public final class WorkerContexts {

    private WorkerContexts() {
    }

    public static ConfigurableApplicationContext start(Map<String, Object> extra) {
        Map<String, Object> properties = new HashMap<>(Map.of(
                "spring.datasource.url", AbstractIntegrationTest.POSTGRES.getJdbcUrl(),
                "spring.datasource.username", AbstractIntegrationTest.POSTGRES.getUsername(),
                "spring.datasource.password", AbstractIntegrationTest.POSTGRES.getPassword(),
                "spring.data.redis.host", AbstractIntegrationTest.REDIS.getHost(),
                "spring.data.redis.port", AbstractIntegrationTest.REDIS.getMappedPort(6379),
                "thi360.metrics.port", ""));
        properties.putAll(extra);
        String[] args = properties.entrySet().stream()
                .map(e -> "--" + e.getKey() + "=" + e.getValue())
                .toArray(String[]::new);
        return new SpringApplicationBuilder(Thi360Application.class, TestSecurity.class)
                .profiles("worker", "test")
                .web(WebApplicationType.NONE)
                .run(args);
    }
}
