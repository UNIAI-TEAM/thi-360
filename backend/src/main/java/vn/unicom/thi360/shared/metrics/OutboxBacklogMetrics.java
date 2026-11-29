package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Hàng chờ outbox theo chủ đề (AC-44): một câu đếm theo chu kỳ trên worker, không chạy theo request.
 * Câu đếm đi theo chỉ mục một phần {@code idx_outbox_event_unprocessed}. Chủ đề đã thấy một lần thì
 * giữ series (về 0 khi hết sự kiện chờ) để cảnh báo và bảng không bị đứt.
 *
 * <p>Chạy trên luồng riêng: {@code taskScheduler} của Boot chỉ có một luồng, dùng chung với relay outbox và
 * worker đóng bài, nên đúng lúc outbox ứ thì lần đếm sẽ phải chờ. Tuổi sự kiện cũ nhất tính lúc scrape từ
 * {@code created_at} (do {@link Clock} của ứng dụng ghi) nên vẫn tăng giữa hai lần đếm.
 */
@Component
@Profile("worker")
@ConditionalOnExpression(MetricsListener.PORT_SET)
public class OutboxBacklogMetrics {

    private static final Logger log = LoggerFactory.getLogger(OutboxBacklogMetrics.class);

    private static final String BACKLOG_SQL = """
            SELECT topic, COUNT(*) AS pending, MIN(created_at) AS oldest_created_at
            FROM shared.outbox_event
            WHERE processed_at IS NULL AND failed_at IS NULL
            GROUP BY topic
            """;

    /** {@code oldestCreatedAt} rỗng khi chủ đề không còn sự kiện chờ. */
    private record Backlog(long pending, Instant oldestCreatedAt) {
        static final Backlog EMPTY = new Backlog(0, null);
    }

    private final JdbcTemplate jdbc;
    private final MeterRegistry registry;
    private final Clock clock;
    private final Map<String, Backlog> backlogByTopic = new ConcurrentHashMap<>();
    private final Duration pollInterval;
    private final ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().name("outbox-metrics").daemon(true).factory());

    public OutboxBacklogMetrics(
            JdbcTemplate jdbc,
            MeterRegistry registry,
            Clock clock,
            @Value("${thi360.metrics.outbox-poll-interval:PT10S}") Duration pollInterval) {
        this.jdbc = jdbc;
        this.registry = registry;
        this.clock = clock;
        this.pollInterval = pollInterval;
    }

    @PostConstruct
    void start() {
        poller.scheduleWithFixedDelay(this::refreshQuietly, 0, pollInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        poller.shutdownNow();
    }

    private void refresh() {
        Map<String, Backlog> current = new HashMap<>();
        jdbc.query(BACKLOG_SQL, rs -> {
            Timestamp oldest = rs.getTimestamp("oldest_created_at");
            current.put(rs.getString("topic"), new Backlog(rs.getLong("pending"), oldest.toInstant()));
        });
        current.keySet().stream().filter(topic -> !backlogByTopic.containsKey(topic)).forEach(this::register);
        backlogByTopic.replaceAll((topic, previous) -> current.getOrDefault(topic, Backlog.EMPTY));
    }

    private void refreshQuietly() {
        try {
            refresh();
        } catch (RuntimeException ex) {
            // Một lần đếm lỗi (mất kết nối, khởi động lại cơ sở dữ liệu) không được dừng lịch đếm.
            log.warn("Outbox backlog metrics refresh failed", ex);
        }
    }

    private double oldestAgeSeconds(String topic) {
        Instant oldest = backlogByTopic.getOrDefault(topic, Backlog.EMPTY).oldestCreatedAt();
        return oldest == null ? 0 : Math.max(0, Duration.between(oldest, clock.instant()).toMillis() / 1000.0);
    }

    private void register(String topic) {
        backlogByTopic.put(topic, Backlog.EMPTY);
        Gauge.builder("thi360.outbox.pending", backlogByTopic, m -> m.getOrDefault(topic, Backlog.EMPTY).pending())
                .description("Sự kiện outbox chưa xử lý, chưa hỏng hẳn")
                .tag("topic", topic)
                .register(registry);
        Gauge.builder("thi360.outbox.oldest.age", this, metrics -> metrics.oldestAgeSeconds(topic))
                .description("Tuổi của sự kiện outbox chờ lâu nhất")
                .baseUnit("seconds")
                .tag("topic", topic)
                .register(registry);
    }
}
