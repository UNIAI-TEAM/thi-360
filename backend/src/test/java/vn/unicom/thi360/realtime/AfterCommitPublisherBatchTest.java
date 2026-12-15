package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.publish.AfterCommitPublisher;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

class AfterCommitPublisherBatchTest {

    private static final Clock FIXED_CLOCK =
            Clock.fixed(Instant.parse("2026-12-16T04:15:00Z"), ZoneOffset.UTC);

    @Test
    void queuedSignalsArePublishedInFewerTransportCallsThanSignalsAndKeepFifoOrder() throws Exception {
        int queuedCount = 300;
        int totalCount = queuedCount + 1;
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch allDelivered = new CountDownLatch(totalCount);
        AtomicBoolean blockFirst = new AtomicBoolean(true);
        List<Integer> batchSizes = new CopyOnWriteArrayList<>();
        List<String> deliveredKeys = new CopyOnWriteArrayList<>();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                batchSizes.add(signals.size());
                if (blockFirst.compareAndSet(true, false)) {
                    enteredFirst.countDown();
                    awaitQuietly(releaseFirst);
                }
                for (Signal signal : signals) {
                    deliveredKeys.add(signal.key());
                    allDelivered.countDown();
                }
            }

            @Override
            public void publishResync() {}
        };

        AfterCommitPublisher publisher = newPublisher(transport, 1_000);
        try {
            Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
            List<String> expectedKeys = new ArrayList<>(totalCount);
            expectedKeys.add("s-0");
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "s-0", owner));
            assertThat(enteredFirst.await(5, TimeUnit.SECONDS)).isTrue();

            for (int i = 1; i <= queuedCount; i++) {
                String key = "s-" + i;
                expectedKeys.add(key);
                publisher.afterCommit(new Signal(Topic.ATTEMPT, key, owner));
            }

            releaseFirst.countDown();
            assertThat(allDelivered.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(deliveredKeys).containsExactlyElementsOf(expectedKeys);
            assertThat(batchSizes.size())
                    .as("queued signals must be drained in batches so transport calls are fewer than signal count")
                    .isLessThan(totalCount);
            assertThat(batchSizes).allSatisfy(size -> assertThat(size).isBetween(1, 256));
            assertThat(batchSizes).containsExactly(1, 256, 44);
        } finally {
            releaseFirst.countDown();
            publisher.destroy();
        }
    }

    @Test
    void singleSignalIsPublishedImmediatelyWithoutWaitingForMoreSignals() throws Exception {
        CountDownLatch firstDelivered = new CountDownLatch(1);
        CountDownLatch secondDelivered = new CountDownLatch(1);
        List<Integer> batchSizes = new CopyOnWriteArrayList<>();
        List<String> deliveredKeys = new CopyOnWriteArrayList<>();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                batchSizes.add(signals.size());
                for (Signal signal : signals) {
                    deliveredKeys.add(signal.key());
                    if ("solo-1".equals(signal.key())) {
                        firstDelivered.countDown();
                    } else if ("solo-2".equals(signal.key())) {
                        secondDelivered.countDown();
                    }
                }
            }

            @Override
            public void publishResync() {}
        };

        AfterCommitPublisher publisher = newPublisher(transport, 100);
        try {
            Audience staff = new Audience.Staff(Set.of(StaffPermissionCodes.ORDER_VIEW), null);
            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "solo-1", staff));
            assertThat(firstDelivered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(deliveredKeys).containsExactly("solo-1");
            assertThat(batchSizes).containsExactly(1);

            publisher.afterCommit(new Signal(Topic.OPS_QUEUES, "solo-2", staff));
            assertThat(secondDelivered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(deliveredKeys).containsExactly("solo-1", "solo-2");
            assertThat(batchSizes).containsExactly(1, 1);
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void batchPublishFailureSetsResyncPendingAndWorkerContinues() throws Exception {
        CountDownLatch enteredGate = new CountDownLatch(1);
        CountDownLatch releaseGate = new CountDownLatch(1);
        CountDownLatch failedBatchAttempted = new CountDownLatch(1);
        CountDownLatch afterErrorDelivered = new CountDownLatch(1);
        CountDownLatch resyncPublished = new CountDownLatch(1);
        AtomicInteger resyncCalls = new AtomicInteger();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    if ("gate".equals(signal.key())) {
                        enteredGate.countDown();
                        awaitQuietly(releaseGate);
                    }
                }
                boolean isFailingBatch = signals.stream().anyMatch(s -> s.key() != null && s.key().startsWith("fail-"));
                if (isFailingBatch) {
                    failedBatchAttempted.countDown();
                    throw new RuntimeException("Simulated Redis pipeline failure");
                }
                for (Signal signal : signals) {
                    if ("after-error".equals(signal.key())) {
                        afterErrorDelivered.countDown();
                    }
                }
            }

            @Override
            public void publishResync() {
                resyncCalls.incrementAndGet();
                resyncPublished.countDown();
            }
        };

        AfterCommitPublisher publisher = newPublisher(transport, 100);
        try {
            Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "gate", owner));
            assertThat(enteredGate.await(5, TimeUnit.SECONDS)).isTrue();

            publisher.afterCommit(new Signal(Topic.ATTEMPT, "fail-1", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "fail-2", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "fail-3", owner));
            releaseGate.countDown();

            assertThat(failedBatchAttempted.await(5, TimeUnit.SECONDS)).isTrue();
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "after-error", owner));
            assertThat(afterErrorDelivered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(resyncPublished.await(5, TimeUnit.SECONDS)).isTrue();

            assertThat(resyncCalls.get())
                    .as("failed publish batch must trigger resync so clients reload missed updates")
                    .isGreaterThanOrEqualTo(1);
        } finally {
            releaseGate.countDown();
            publisher.destroy();
        }
    }

    @Test
    void overflowEmitsResyncOnlyAfterQueueHasCapacityAndAfterQueuedSignals() throws Exception {
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch resyncEmitted = new CountDownLatch(1);
        List<String> events = new CopyOnWriteArrayList<>();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    if ("first".equals(signal.key())) {
                        enteredFirst.countDown();
                        awaitQuietly(releaseFirst);
                    }
                    events.add("signal:" + signal.key());
                }
            }

            @Override
            public void publishResync() {
                events.add("resync");
                resyncEmitted.countDown();
            }
        };

        AfterCommitPublisher publisher = newPublisher(transport, 2);
        try {
            Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "first", owner));
            assertThat(enteredFirst.await(5, TimeUnit.SECONDS)).isTrue();

            publisher.afterCommit(new Signal(Topic.ATTEMPT, "q1", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "q2", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "dropped-1", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "dropped-2", owner));

            assertThat(publisher.droppedCount()).isEqualTo(2L);
            assertThat(events).doesNotContain("resync");

            releaseFirst.countDown();
            assertThat(resyncEmitted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(events).containsExactly("signal:first", "signal:q1", "signal:q2", "resync");
        } finally {
            releaseFirst.countDown();
            publisher.destroy();
        }
    }

    @Test
    void destroyDrainsRemainingQueuedSignals() throws Exception {
        int remainingCount = 50;
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        List<String> deliveredKeys = new CopyOnWriteArrayList<>();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    if ("first".equals(signal.key())) {
                        enteredFirst.countDown();
                        awaitQuietly(releaseFirst);
                    }
                    deliveredKeys.add(signal.key());
                }
            }

            @Override
            public void publishResync() {}
        };

        AfterCommitPublisher publisher = newPublisher(transport, 200);
        Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
        List<String> expectedKeys = new ArrayList<>(remainingCount + 1);
        expectedKeys.add("first");
        publisher.afterCommit(new Signal(Topic.ATTEMPT, "first", owner));
        assertThat(enteredFirst.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 1; i <= remainingCount; i++) {
            String key = "d-" + i;
            expectedKeys.add(key);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, key, owner));
        }

        releaseFirst.countDown();
        publisher.destroy();

        assertThat(deliveredKeys).containsExactlyElementsOf(expectedKeys);
    }

    @Test
    void failingResyncBacksOffForAtLeastOneSecondAndEmitsOnceRedisRecovers() throws Exception {
        AtomicBoolean redisDown = new AtomicBoolean(true);
        AtomicInteger resyncAttempts = new AtomicInteger();
        CountDownLatch firstResyncAttempted = new CountDownLatch(1);
        CountDownLatch resyncSucceeded = new CountDownLatch(1);

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                if (redisDown.get()) {
                    throw new RuntimeException("Simulated Redis outage during publish");
                }
            }

            @Override
            public void publishResync() {
                resyncAttempts.incrementAndGet();
                firstResyncAttempted.countDown();
                if (redisDown.get()) {
                    throw new RuntimeException("Simulated Redis outage during resync");
                }
                resyncSucceeded.countDown();
            }
        };

        AfterCommitPublisher publisher = newPublisher(transport, 100);
        try {
            Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "outage-1", owner));
            assertThat(firstResyncAttempted.await(5, TimeUnit.SECONDS)).isTrue();

            Thread.sleep(200);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "outage-2", owner));
            Thread.sleep(1_300);

            int attemptsDuringOutage = resyncAttempts.get();
            assertThat(attemptsDuringOutage)
                    .as("resync retries while Redis is down for ~1.5s must back off (>= 1s) instead of spinning")
                    .isLessThanOrEqualTo(3);

            redisDown.set(false);
            assertThat(resyncSucceeded.await(5, TimeUnit.SECONDS))
                    .as("resync must succeed once Redis recovers")
                    .isTrue();
        } finally {
            publisher.destroy();
        }
    }

    @Test
    void destroyDrainsQueuedSignalsWithoutInterruptingInFlightHealthyBatch() throws Exception {
        int remainingCount = 50;
        CountDownLatch enteredFirst = new CountDownLatch(1);
        CountDownLatch inFlightWait = new CountDownLatch(1);
        AtomicBoolean sawInterrupt = new AtomicBoolean(false);
        List<String> deliveredKeys = new CopyOnWriteArrayList<>();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                if (Thread.currentThread().isInterrupted()) {
                    sawInterrupt.set(true);
                }
                for (Signal signal : signals) {
                    if ("first".equals(signal.key())) {
                        enteredFirst.countDown();
                        try {
                            inFlightWait.await(200, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException ex) {
                            sawInterrupt.set(true);
                            Thread.currentThread().interrupt();
                        }
                    }
                    deliveredKeys.add(signal.key());
                }
                if (Thread.currentThread().isInterrupted()) {
                    sawInterrupt.set(true);
                }
            }

            @Override
            public void publishResync() {}
        };

        AfterCommitPublisher publisher = newPublisher(transport, 200);
        Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
        List<String> expectedKeys = new ArrayList<>(remainingCount + 1);
        expectedKeys.add("first");
        publisher.afterCommit(new Signal(Topic.ATTEMPT, "first", owner));
        assertThat(enteredFirst.await(5, TimeUnit.SECONDS)).isTrue();

        for (int i = 1; i <= remainingCount; i++) {
            String key = "q-" + i;
            expectedKeys.add(key);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, key, owner));
        }

        publisher.destroy();

        assertThat(sawInterrupt.get())
                .as("destroy() must wait for healthy in-flight and queued signals without interrupting worker")
                .isFalse();
        assertThat(deliveredKeys).containsExactlyElementsOf(expectedKeys);
    }

    @Test
    void destroyInterruptsHungTransportAfterTimeoutAndWorkerExitsImmediately() throws Exception {
        CountDownLatch enteredHung = new CountDownLatch(1);
        CountDownLatch blockForever = new CountDownLatch(1);
        AtomicBoolean workerInterrupted = new AtomicBoolean(false);
        AtomicInteger transportCalls = new AtomicInteger();

        SignalTransport transport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                transportCalls.incrementAndGet();
                enteredHung.countDown();
                try {
                    blockForever.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    workerInterrupted.set(true);
                    Thread.currentThread().interrupt();
                }
            }

            @Override
            public void publishResync() {}
        };

        AfterCommitPublisher publisher = newPublisher(transport, 100);
        try {
            Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "hung-1", owner));
            assertThat(enteredHung.await(5, TimeUnit.SECONDS)).isTrue();

            publisher.afterCommit(new Signal(Topic.ATTEMPT, "hung-2", owner));
            publisher.afterCommit(new Signal(Topic.ATTEMPT, "hung-3", owner));

            long startNanos = System.nanoTime();
            publisher.destroy();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            assertThat(workerInterrupted.get())
                    .as("destroy() must interrupt a hung transport after the 2s wait")
                    .isTrue();
            assertThat(elapsedMs)
                    .as("destroy() must return around the 2s join bound")
                    .isLessThan(3_500L);
            assertThat(transportCalls.get())
                    .as("worker must exit immediately after interrupt instead of calling transport for remaining items")
                    .isEqualTo(1);
        } finally {
            blockForever.countDown();
        }
    }

    private static AfterCommitPublisher newPublisher(SignalTransport transport, int queueCapacity) {
        RealtimeProperties props = new RealtimeProperties(
                null, null, 0, null, queueCapacity, null, new RealtimeProperties.PerfMarks(false));
        PerfMarkSink markSink = new PerfMarkSink(mock(StringRedisTemplate.class), props, new ObjectMapper());
        return new AfterCommitPublisher(transport, markSink, props, FIXED_CLOCK, null);
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
