package vn.unicom.thi360.attempt.application;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Bounded background generation pool and stale-STARTING thresholds (LT §5.2, plan B2). Defaults sized for a
 * 1000-candidate session (R-2, R-3 AC-22); a running job takes a database connection whenever it reads or
 * persists, so the pool formula in README counts {@code threads}. Keep in sync with {@code application.yml}.
 */
@ConfigurationProperties(prefix = "thi360.attempt.generation")
public record AttemptGenerationProperties(
        int threads,
        int queueCapacity,
        Duration maxQueueWait,
        Duration staleStartingAfter) {

    static final int DEFAULT_THREADS = 8;
    static final int DEFAULT_QUEUE_CAPACITY = 256;

    public AttemptGenerationProperties {
        threads = threads <= 0 ? DEFAULT_THREADS : threads;
        queueCapacity = queueCapacity < 0 ? DEFAULT_QUEUE_CAPACITY : queueCapacity;
        maxQueueWait = (maxQueueWait == null || maxQueueWait.isNegative())
                ? Duration.ofSeconds(60)
                : maxQueueWait;
        staleStartingAfter = (staleStartingAfter == null
                        || staleStartingAfter.isZero()
                        || staleStartingAfter.isNegative())
                ? Duration.ofMinutes(2)
                : staleStartingAfter;
    }
}
