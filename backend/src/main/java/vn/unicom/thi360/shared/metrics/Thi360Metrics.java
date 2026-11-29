package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadPoolExecutor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Số đo riêng {@code thi360_*} của phòng thi (R-7, AC-44). Tên ở đây là hợp đồng với
 * {@code perf/observability} và kịch bản k6; Micrometer đổi dấu chấm thành gạch dưới và thêm hậu tố
 * {@code _total}, {@code _seconds} khi xuất cho Prometheus.
 */
@Component
public class Thi360Metrics {

    /** Nơi phát hiện lượt quá hạn: request của client ({@code AttemptGuard}) hay worker quét hạn. */
    public enum CloseSource {
        REQUEST,
        WORKER
    }

    private static final Logger log = LoggerFactory.getLogger(Thi360Metrics.class);

    private final MeterRegistry registry;
    private final Counter generationRejected;
    private final Timer generationDuration;
    private final Map<CloseSource, Counter> attemptsClosed = new EnumMap<>(CloseSource.class);
    private final Timer closeLag;
    private final Timer gradingDuration;

    public Thi360Metrics(MeterRegistry registry) {
        this.registry = Objects.requireNonNull(registry);
        this.generationRejected = Counter.builder("thi360.generation.rejected")
                .description("Lần sinh đề trả GENERATION_BUSY: hàng chờ đầy hoặc chờ quá max-queue-wait")
                .register(registry);
        this.generationDuration = Timer.builder("thi360.generation.duration")
                .description("Thời gian chạy một việc sinh đề, không tính thời gian chờ trong hàng")
                .serviceLevelObjectives(seconds(0.5, 1, 2, 5, 10, 20, 30, 60))
                .register(registry);
        for (CloseSource source : CloseSource.values()) {
            attemptsClosed.put(source, Counter.builder("thi360.attempt.closed")
                    .description("Lượt quá hạn được đóng, theo nơi phát hiện")
                    .tag("source", source.name().toLowerCase(Locale.ROOT))
                    .register(registry));
        }
        this.closeLag = Timer.builder("thi360.attempt.close.lag")
                .description("Độ trễ từ hạn nộp tới lúc lượt quá hạn được đóng")
                .serviceLevelObjectives(seconds(1, 5, 10, 20, 30, 60, 120, 300))
                .register(registry);
        this.gradingDuration = Timer.builder("thi360.grading.duration")
                .description("Thời gian chấm một lượt, gồm cả transaction REQUIRES_NEW")
                .serviceLevelObjectives(seconds(0.05, 0.1, 0.25, 0.5, 1, 2, 5, 10))
                .register(registry);
    }

    public void bindGenerationExecutor(ThreadPoolExecutor executor) {
        Gauge.builder("thi360.generation.queue.size", executor, e -> e.getQueue().size())
                .description("Việc sinh đề đang chờ trong hàng")
                .register(registry);
        Gauge.builder("thi360.generation.active", executor, ThreadPoolExecutor::getActiveCount)
                .description("Việc sinh đề đang chạy")
                .register(registry);
    }

    public void generationRejected() {
        generationRejected.increment();
    }

    public void timeGeneration(Runnable task) {
        generationDuration.record(task);
    }

    public void gradingCompleted(Duration elapsed) {
        gradingDuration.record(elapsed);
    }

    /**
     * Ghi một lượt quá hạn vừa đóng sau khi transaction đóng lượt commit, để lần đóng bị rollback hay
     * thua khóa không được đếm. {@code deadline} là {@code finished_at} mà lượt nhận (đúng hạn hiệu lực).
     * Không bao giờ ném lỗi ra transaction đóng bài: số đo hỏng không được làm hỏng việc đóng.
     */
    public void attemptClosedAfterCommit(CloseSource source, Instant deadline, Instant closedAt) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            log.warn("Attempt close metric skipped: no transaction synchronization to wait for commit");
            return;
        }
        Counter counter = attemptsClosed.get(source);
        Duration lag = Duration.between(deadline, closedAt);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    counter.increment();
                    closeLag.record(lag);
                } catch (RuntimeException ex) {
                    // afterCommit chạy trong luồng của request: ngoại lệ ở đây sẽ thành lỗi trả cho client.
                    log.warn("Attempt close metric failed", ex);
                }
            }
        });
    }

    private static Duration[] seconds(double... values) {
        Duration[] result = new Duration[values.length];
        for (int i = 0; i < values.length; i++) {
            result[i] = Duration.ofMillis(Math.round(values[i] * 1000));
        }
        return result;
    }
}
