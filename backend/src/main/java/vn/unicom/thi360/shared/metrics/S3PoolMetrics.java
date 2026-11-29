package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricPublisher;
import software.amazon.awssdk.metrics.SdkMetric;

/**
 * Pool kết nối tới kho (AC-44). SDK không có móc toàn cục cho pool HTTP; số liệu tới qua
 * {@link MetricPublisher} gắn vào {@code S3Client}. Mỗi lần gọi kho, SDK báo số kết nối đang mượn và
 * số request đang chờ kết nối tại lúc lấy kết nối; gauge giữ giá trị của lần báo gần nhất.
 */
@Component
public class S3PoolMetrics implements MetricPublisher {

    private final AtomicInteger leased = new AtomicInteger();
    private final AtomicInteger pending = new AtomicInteger();

    public S3PoolMetrics(MeterRegistry registry) {
        Gauge.builder("thi360.s3.pool.leased", leased, AtomicInteger::get)
                .description("Kết nối tới kho đang được mượn")
                .register(registry);
        Gauge.builder("thi360.s3.pool.pending", pending, AtomicInteger::get)
                .description("Request đang chờ kết nối tới kho")
                .register(registry);
    }

    @Override
    public void publish(MetricCollection metrics) {
        Integer latestLeased = latest(metrics, HttpMetric.LEASED_CONCURRENCY);
        if (latestLeased != null) {
            leased.set(latestLeased);
        }
        Integer latestPending = latest(metrics, HttpMetric.PENDING_CONCURRENCY_ACQUIRES);
        if (latestPending != null) {
            pending.set(latestPending);
        }
    }

    @Override
    public void close() {
    }

    /** Giá trị cuối cùng trong cây (lần thử sau cùng của một lời gọi), hoặc {@code null} nếu không có. */
    private static Integer latest(MetricCollection collection, SdkMetric<Integer> metric) {
        Integer found = null;
        List<Integer> own = collection.metricValues(metric);
        if (!own.isEmpty()) {
            found = own.getLast();
        }
        for (MetricCollection child : collection.children()) {
            Integer nested = latest(child, metric);
            if (nested != null) {
                found = nested;
            }
        }
        return found;
    }
}
