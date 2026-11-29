package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricPublisher;
import software.amazon.awssdk.metrics.SdkMetric;

/**
 * Pool kết nối tới kho của bucket đề (AC-44), gắn vào {@code S3ObjectStorage} làm {@link MetricPublisher}: SDK
 * không có móc toàn cục cho pool HTTP. SDK chỉ báo số kết nối đang mượn và số request đang chờ khi một lần lấy
 * kết nối thành công, nên mỗi gauge là giá trị lớn nhất báo về trong {@link #WINDOW} gần nhất: không có lời gọi
 * nào thì về 0 thay vì giữ mẫu cũ. Lần lấy kết nối quá hạn không có mẫu; nó thành 503 của request (số đo HTTP).
 */
@Component
public class S3PoolMetrics implements MetricPublisher {

    /** Ba lần scrape của stack đo (5 giây): một đỉnh ngắn giữa hai lần scrape vẫn hiện ra. */
    static final Duration WINDOW = Duration.ofSeconds(15);

    private final Clock clock;
    private final WindowedMax leased = new WindowedMax();
    private final WindowedMax pending = new WindowedMax();

    public S3PoolMetrics(MeterRegistry registry, Clock clock) {
        this.clock = clock;
        Gauge.builder("thi360.s3.pool.leased", this, m -> m.leased.max(m.clock.millis()))
                .description("Kết nối tới kho đang được mượn (lớn nhất trong 7,5-15 giây gần nhất)")
                .register(registry);
        Gauge.builder("thi360.s3.pool.pending", this, m -> m.pending.max(m.clock.millis()))
                .description("Request đang chờ kết nối tới kho (lớn nhất trong 7,5-15 giây gần nhất)")
                .register(registry);
    }

    @Override
    public void publish(MetricCollection metrics) {
        long now = clock.millis();
        record(metrics, HttpMetric.LEASED_CONCURRENCY, leased, now);
        record(metrics, HttpMetric.PENDING_CONCURRENCY_ACQUIRES, pending, now);
    }

    @Override
    public void close() {
    }

    private static void record(MetricCollection collection, SdkMetric<Integer> metric, WindowedMax target, long now) {
        List<Integer> values = collection.metricValues(metric);
        values.forEach(value -> target.record(value, now));
        collection.children().forEach(child -> record(child, metric, target, now));
    }

    /** Hai ô nửa cửa sổ: giá trị lớn nhất của ô hiện tại và ô trước, nên mỗi mẫu sống từ nửa tới trọn cửa sổ. */
    private static final class WindowedMax {

        private static final long SLOT_MILLIS = WINDOW.toMillis() / 2;

        private long slot = Long.MIN_VALUE;
        private int current;
        private int previous;

        synchronized void record(int value, long nowMillis) {
            roll(nowMillis);
            current = Math.max(current, value);
        }

        synchronized int max(long nowMillis) {
            roll(nowMillis);
            return Math.max(current, previous);
        }

        private void roll(long nowMillis) {
            long nowSlot = Math.floorDiv(nowMillis, SLOT_MILLIS);
            // Mốc giờ đọc trước khi vào khóa có thể đến sau một mốc mới hơn: coi như thuộc ô hiện tại, không lăn lùi.
            if (nowSlot <= slot) {
                return;
            }
            previous = nowSlot == slot + 1 ? current : 0;
            current = 0;
            slot = nowSlot;
        }
    }
}
