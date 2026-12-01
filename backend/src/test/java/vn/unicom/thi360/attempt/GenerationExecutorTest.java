package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.attempt.application.AttemptGenerationProperties;
import vn.unicom.thi360.attempt.application.GenerationExecutor;
import vn.unicom.thi360.shared.metrics.Thi360Metrics;
import vn.unicom.thi360.shared.testapi.MutableClock;

/** Unit tests for {@link GenerationExecutor} queue bounds and 60s wait-time cap (AC-8, plan B2). */
class GenerationExecutorTest {

    @Test
    void zeroQueueCapacityRejectsSecondConcurrentJobImmediately() throws Exception {
        AttemptGenerationProperties props = new AttemptGenerationProperties(
                1, 0, Duration.ofSeconds(60), Duration.ofMinutes(2));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        GenerationExecutor executor =
                new GenerationExecutor(props, Clock.systemUTC(), new Thi360Metrics(registry));
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger busyCalls = new AtomicInteger();
        AtomicInteger firstDone = new AtomicInteger();
        try {
            executor.submit(() -> {
                started.countDown();
                try {
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                    firstDone.incrementAndGet();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, busyCalls::incrementAndGet);

            assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();
            executor.submit(() -> {}, busyCalls::incrementAndGet);

            assertThat(busyCalls.get()).isEqualTo(1);
            assertThat(registry.get("thi360.generation.rejected").counter().count()).isEqualTo(1);
            assertThat(registry.get("thi360.generation.active").gauge().value()).isEqualTo(1);
            release.countDown();
        } finally {
            executor.shutdown();
        }
        assertThat(firstDone.get()).isEqualTo(1);
    }

    @Test
    void queuedJobAtExact60sRunsWhile60sPlus1sIsDropped() throws Exception {
        MutableClock clock = new MutableClock(
                Clock.fixed(Instant.parse("2026-11-20T10:00:00Z"), ZoneOffset.UTC));
        AttemptGenerationProperties props = new AttemptGenerationProperties(
                1, 4, Duration.ofSeconds(60), Duration.ofMinutes(2));
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        GenerationExecutor executor = new GenerationExecutor(props, clock, new Thi360Metrics(registry));
        try {
            // Case 1: queued job waits exactly 60s -> still runs
            CountDownLatch firstStarted = new CountDownLatch(1);
            CountDownLatch releaseFirst = new CountDownLatch(1);
            CountDownLatch secondDone = new CountDownLatch(1);
            AtomicInteger secondRan = new AtomicInteger();
            AtomicInteger secondBusy = new AtomicInteger();

            executor.submit(() -> {
                firstStarted.countDown();
                try {
                    assertThat(releaseFirst.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, () -> {});
            assertThat(firstStarted.await(10, TimeUnit.SECONDS)).isTrue();

            executor.submit(() -> {
                secondRan.incrementAndGet();
                secondDone.countDown();
            }, () -> {
                secondBusy.incrementAndGet();
                secondDone.countDown();
            });

            clock.advance(Duration.ofSeconds(60));
            releaseFirst.countDown();
            assertThat(secondDone.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(secondRan.get()).isEqualTo(1);
            assertThat(secondBusy.get()).isZero();
            assertThat(registry.get("thi360.generation.rejected").counter().count()).isZero();

            // Case 2: queued job waits 61s (> 60s) -> dropped and calls onBusy
            CountDownLatch blockerStarted = new CountDownLatch(1);
            CountDownLatch releaseBlocker = new CountDownLatch(1);
            CountDownLatch thirdDone = new CountDownLatch(1);
            AtomicInteger thirdRan = new AtomicInteger();
            AtomicInteger thirdBusy = new AtomicInteger();

            executor.submit(() -> {
                blockerStarted.countDown();
                try {
                    assertThat(releaseBlocker.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, () -> {});
            assertThat(blockerStarted.await(10, TimeUnit.SECONDS)).isTrue();

            executor.submit(() -> {
                thirdRan.incrementAndGet();
                thirdDone.countDown();
            }, () -> {
                thirdBusy.incrementAndGet();
                thirdDone.countDown();
            });
            assertThat(registry.get("thi360.generation.queue.size").gauge().value()).isEqualTo(1);
            assertThat(registry.get("thi360.generation.active").gauge().value()).isEqualTo(1);

            clock.advance(Duration.ofSeconds(61));
            releaseBlocker.countDown();
            assertThat(thirdDone.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(thirdRan.get()).isZero();
            assertThat(thirdBusy.get()).isEqualTo(1);
            assertThat(registry.get("thi360.generation.rejected").counter().count()).isEqualTo(1);
            assertThat(registry.get("thi360.generation.duration").timer().count()).isEqualTo(3);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void propertiesClampInvalidAndNegativeDurations() {
        AttemptGenerationProperties clamped = new AttemptGenerationProperties(
                0, -5, Duration.ofSeconds(-1), Duration.ZERO);
        assertThat(clamped.threads()).isEqualTo(8);
        assertThat(clamped.queueCapacity()).isEqualTo(256);
        assertThat(clamped.maxQueueWait()).isEqualTo(Duration.ofSeconds(60));
        assertThat(clamped.staleStartingAfter()).isEqualTo(Duration.ofMinutes(2));

        AttemptGenerationProperties negativeStale = new AttemptGenerationProperties(
                2, 0, Duration.ZERO, Duration.ofSeconds(-10));
        assertThat(negativeStale.threads()).isEqualTo(2);
        assertThat(negativeStale.queueCapacity()).isZero();
        assertThat(negativeStale.maxQueueWait()).isEqualTo(Duration.ZERO);
        assertThat(negativeStale.staleStartingAfter()).isEqualTo(Duration.ofMinutes(2));

        AttemptGenerationProperties nullDurations = new AttemptGenerationProperties(
                1, 1, null, null);
        assertThat(nullDurations.maxQueueWait()).isEqualTo(Duration.ofSeconds(60));
        assertThat(nullDurations.staleStartingAfter()).isEqualTo(Duration.ofMinutes(2));
    }
}
