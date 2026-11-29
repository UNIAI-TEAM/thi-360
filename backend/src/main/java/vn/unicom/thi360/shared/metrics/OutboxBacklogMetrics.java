package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Hàng chờ outbox theo chủ đề (AC-44): một câu đếm theo chu kỳ trên worker, không chạy theo request.
 * Câu đếm đi theo chỉ mục một phần {@code idx_outbox_event_unprocessed}. Chủ đề đã thấy một lần thì
 * giữ series (về 0 khi hết sự kiện chờ) để cảnh báo và bảng không bị đứt.
 */
@Component
@Profile("worker")
@ConditionalOnExpression(MetricsListener.PORT_SET)
public class OutboxBacklogMetrics {

    private static final String BACKLOG_SQL = """
            SELECT topic,
                   COUNT(*) AS pending,
                   EXTRACT(EPOCH FROM (now() - MIN(created_at))) AS oldest_age_seconds
            FROM shared.outbox_event
            WHERE processed_at IS NULL AND failed_at IS NULL
            GROUP BY topic
            """;

    private record Backlog(long pending, double oldestAgeSeconds) {
        static final Backlog EMPTY = new Backlog(0, 0);
    }

    private final JdbcTemplate jdbc;
    private final MeterRegistry registry;
    private final Map<String, Backlog> backlogByTopic = new ConcurrentHashMap<>();

    public OutboxBacklogMetrics(JdbcTemplate jdbc, MeterRegistry registry) {
        this.jdbc = jdbc;
        this.registry = registry;
    }

    @Scheduled(fixedDelayString = "${thi360.metrics.outbox-poll-interval:PT10S}")
    public void refresh() {
        Map<String, Backlog> current = new HashMap<>();
        jdbc.query(BACKLOG_SQL, rs -> {
            current.put(rs.getString("topic"),
                    new Backlog(rs.getLong("pending"), rs.getDouble("oldest_age_seconds")));
        });
        current.keySet().stream().filter(topic -> !backlogByTopic.containsKey(topic)).forEach(this::register);
        backlogByTopic.replaceAll((topic, previous) -> current.getOrDefault(topic, Backlog.EMPTY));
    }

    private void register(String topic) {
        backlogByTopic.put(topic, Backlog.EMPTY);
        Gauge.builder("thi360.outbox.pending", backlogByTopic, m -> m.getOrDefault(topic, Backlog.EMPTY).pending())
                .description("Sự kiện outbox chưa xử lý, chưa hỏng hẳn")
                .tag("topic", topic)
                .register(registry);
        Gauge.builder("thi360.outbox.oldest.age", backlogByTopic,
                        m -> m.getOrDefault(topic, Backlog.EMPTY).oldestAgeSeconds())
                .description("Tuổi của sự kiện outbox chờ lâu nhất")
                .baseUnit("seconds")
                .tag("topic", topic)
                .register(registry);
    }
}
