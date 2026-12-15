package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.realtime.bus.SignalTransport;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.channel.CloseReason;
import vn.unicom.thi360.realtime.channel.FrameTransport;
import vn.unicom.thi360.realtime.channel.FrameTransportFactory;
import vn.unicom.thi360.realtime.channel.SseFrameTransport;
import vn.unicom.thi360.realtime.perf.PerfMarkSink;
import vn.unicom.thi360.realtime.publish.AfterCommitPublisher;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RealtimePublisher;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;

@Import(SlowChannelIT.LatchedTransportConfig.class)
@TestPropertySource(properties = {
    "thi360.realtime.write-stall=800ms",
    "thi360.realtime.windows.default=50ms"
})
class SlowChannelIT extends AbstractRealtimeStreamIT {

    private static final long WRITE_STALL_NANOS = TimeUnit.MILLISECONDS.toNanos(800);

    @TestConfiguration
    static class LatchedTransportConfig {
        @Bean
        @Primary
        LatchedFrameTransportFactory latchedFrameTransportFactory() {
            return new LatchedFrameTransportFactory();
        }
    }

    static class LockHoldingSseEmitter extends SseEmitter {
        private volatile StallHook hook;
        private final AtomicInteger sendCount = new AtomicInteger();

        LockHoldingSseEmitter() {
            super(0L);
        }

        void bindHook(StallHook hook) {
            this.hook = hook;
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            int n = sendCount.incrementAndGet();
            StallHook current = this.hook;
            if (n > 1 && current != null && current.armed.compareAndSet(false, true)) {
                this.writeLock.lock();
                try {
                    current.entered.countDown();
                    try {
                        current.release.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        current.interruptedAtNanos.compareAndSet(0L, System.nanoTime());
                        current.interrupted.set(true);
                        Thread.currentThread().interrupt();
                        throw new IOException("Interrupted while holding writeLock", ex);
                    } finally {
                        current.exitedStall.set(true);
                    }
                } finally {
                    this.writeLock.unlock();
                }
                return;
            }
            super.send(builder);
        }
    }

    static class LatchedFrameTransportFactory implements FrameTransportFactory {
        private final ConcurrentHashMap<UUID, StallHook> hooksByUser = new ConcurrentHashMap<>();

        StallHook armStall(UUID userId, CountDownLatch entered, CountDownLatch release) {
            StallHook hook = new StallHook(
                    entered,
                    release,
                    new AtomicBoolean(false),
                    new AtomicBoolean(false),
                    new AtomicBoolean(false),
                    new AtomicLong(0L));
            hooksByUser.put(userId, hook);
            return hook;
        }

        void clear() {
            hooksByUser.clear();
        }

        @Override
        public SseEmitter createEmitter() {
            return new LockHoldingSseEmitter();
        }

        @Override
        public FrameTransport create(Channel channel, SseEmitter emitter) {
            if (emitter instanceof LockHoldingSseEmitter lockEmitter) {
                lockEmitter.bindHook(hooksByUser.get(channel.accountId()));
            }
            return new SseFrameTransport(emitter);
        }
    }

    record StallHook(
            CountDownLatch entered,
            CountDownLatch release,
            AtomicBoolean armed,
            AtomicBoolean interrupted,
            AtomicBoolean exitedStall,
            AtomicLong interruptedAtNanos) {}

    @Autowired
    private LatchedFrameTransportFactory transportFactory;

    @Autowired
    private ChannelRegistry channelRegistry;

    @Autowired
    private SlotStore slotStore;

    @Autowired
    private RealtimePublisher realtimePublisher;

    @Autowired
    private PerfMarkSink perfMarkSink;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private Clock clock;

    @BeforeEach
    void resetHooks() {
        transportFactory.clear();
    }

    @Test
    void stalledChannelADoesNotBlockChannelBOrNextCommitAndClosesWithWriteStalled() throws Exception {
        LiveSession learnerA1 = provisionLearnerAndLogin("rt.slow.a1");
        LiveSession learnerA2 = provisionLearnerAndLogin("rt.slow.a2");
        LiveSession learnerB = provisionLearnerAndLogin("rt.slow.b");

        CountDownLatch stallEntered1 = new CountDownLatch(1);
        CountDownLatch releaseStall1 = new CountDownLatch(1);
        CountDownLatch stallEntered2 = new CountDownLatch(1);
        CountDownLatch releaseStall2 = new CountDownLatch(1);
        StallHook hook1 = transportFactory.armStall(learnerA1.userId(), stallEntered1, releaseStall1);
        StallHook hook2 = transportFactory.armStall(learnerA2.userId(), stallEntered2, releaseStall2);

        try (var connA1 = openAndAwaitReady("/api/v1/me/events", learnerA1.cookieHeader());
                var connA2 = openAndAwaitReady("/api/v1/me/events", learnerA2.cookieHeader());
                var connB = openAndAwaitReady("/api/v1/me/events", learnerB.cookieHeader())) {

            Channel channelA1 = findChannel(learnerA1.userId());
            Channel channelA2 = findChannel(learnerA2.userId());

            // Earliest lower bound for when A1/A2's write-stall watchdog timers can possibly start.
            long stallTriggerNanos = System.nanoTime();
            realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "slow-a1", new Audience.Owner(learnerA1.userId(), Realm.APP, null)));
            realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "slow-a2", new Audience.Owner(learnerA2.userId(), Realm.APP, null)));
            assertThat(stallEntered1.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(stallEntered2.await(5, TimeUnit.SECONDS)).isTrue();

            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.executeWithoutResult(status -> realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "fast-b", new Audience.Owner(learnerB.userId(), Realm.APP, null))));
            long txCommittedNanos = System.nanoTime();
            assertThat(txCommittedNanos - stallTriggerNanos)
                    .as("next transaction must commit before earliest A write-stall deadline (800ms)")
                    .isLessThan(WRITE_STALL_NANOS);
            assertThat(hook1.interrupted().get()).isFalse();
            assertThat(hook2.interrupted().get()).isFalse();
            assertThat(hook1.exitedStall().get()).isFalse();
            assertThat(hook2.exitedStall().get()).isFalse();
            assertThat(channelA1.isClosed()).isFalse();
            assertThat(channelA2.isClosed()).isFalse();

            long remainingBeforeStallDeadline =
                    Math.max(TimeUnit.MILLISECONDS.toNanos(1), WRITE_STALL_NANOS - (System.nanoTime() - stallTriggerNanos));
            RealtimeStreamClient.SseFrame frameB =
                    connB.pollNonPingFrame(Duration.ofNanos(remainingBeforeStallDeadline));
            long bReceivedNanos = System.nanoTime();
            assertThat(frameB)
                    .as("healthy channel B must receive frame before A's write-stall deadline expires")
                    .isNotNull();
            assertThat(frameB.event()).isEqualTo("attempt");
            assertThat(frameB.key()).isEqualTo("fast-b");
            assertThat(bReceivedNanos - stallTriggerNanos)
                    .as("healthy channel B must receive frame strictly before earliest A write-stall deadline (800ms)")
                    .isLessThan(WRITE_STALL_NANOS);
            assertThat(hook1.interrupted().get())
                    .as("stalled channel A1 must not be interrupted by watchdog before B receives frame")
                    .isFalse();
            assertThat(hook2.interrupted().get())
                    .as("stalled channel A2 must not be interrupted by watchdog before B receives frame")
                    .isFalse();
            assertThat(hook1.exitedStall().get())
                    .as("stalled channel A1 must still be blocked inside send() when B receives frame")
                    .isFalse();
            assertThat(hook2.exitedStall().get())
                    .as("stalled channel A2 must still be blocked inside send() when B receives frame")
                    .isFalse();
            assertThat(channelA1.isClosed()).isFalse();
            assertThat(channelA2.isClosed()).isFalse();

            assertThat(connA1.awaitClosed(Duration.ofSeconds(4)))
                    .as("stalled channel A1 must close via watchdog even while holding writeLock")
                    .isTrue();
            assertThat(connA2.awaitClosed(Duration.ofSeconds(4)))
                    .as("stalled channel A2 must close via watchdog without being blocked by A1")
                    .isTrue();
            assertThat(hook1.interrupted().get()).isTrue();
            assertThat(hook2.interrupted().get()).isTrue();
            assertThat(hook1.interruptedAtNanos().get())
                    .as("watchdog interrupt of A1 must happen after B already received its frame")
                    .isGreaterThan(bReceivedNanos);
            assertThat(hook2.interruptedAtNanos().get())
                    .as("watchdog interrupt of A2 must happen after B already received its frame")
                    .isGreaterThan(bReceivedNanos);
            assertThat(channelA1.closeReason()).contains(CloseReason.WRITE_STALLED);
            assertThat(channelA2.closeReason()).contains(CloseReason.WRITE_STALLED);
            assertThat(slotStore.isMember(Realm.APP, learnerA1.userId(), channelA1.id())).isFalse();
            assertThat(slotStore.isMember(Realm.APP, learnerA2.userId(), channelA2.id())).isFalse();

            tx.executeWithoutResult(status -> realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "after-stall-b", new Audience.Owner(learnerB.userId(), Realm.APP, null))));
            RealtimeStreamClient.SseFrame afterB = connB.nextNonPingFrame(Duration.ofSeconds(3));
            assertThat(afterB).isNotNull();
            assertThat(afterB.event()).isEqualTo("attempt");
            assertThat(afterB.key()).isEqualTo("after-stall-b");
        } finally {
            releaseStall1.countDown();
            releaseStall2.countDown();
        }
    }

    @Test
    void slowOrFailingRedisPublishDoesNotBlockTransactionCommitAndOverflowSetsResync() throws Exception {
        CountDownLatch enteredPublish = new CountDownLatch(1);
        CountDownLatch releasePublish = new CountDownLatch(1);
        CountDownLatch sentinelPublished = new CountDownLatch(1);
        AtomicInteger resyncCalls = new AtomicInteger();
        CountDownLatch resyncCalled = new CountDownLatch(1);
        AtomicBoolean failNext = new AtomicBoolean(false);

        SignalTransport flakyTransport = new SignalTransport() {
            @Override
            public void publishSignals(List<Signal> signals) {
                for (Signal signal : signals) {
                    if ("k1".equals(signal.key())) {
                        enteredPublish.countDown();
                        try {
                            releasePublish.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    if ("k-sentinel".equals(signal.key())) {
                        sentinelPublished.countDown();
                        return;
                    }
                    if (failNext.get()) {
                        throw new RuntimeException("Simulated Redis publish failure");
                    }
                }
            }

            @Override
            public void publishResync() {
                resyncCalls.incrementAndGet();
                resyncCalled.countDown();
            }
        };

        RealtimeProperties props = new RealtimeProperties(null, null, 0, null, 1, null, null);
        AfterCommitPublisher publisher = new AfterCommitPublisher(flakyTransport, perfMarkSink, props, clock, null);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        Audience audience = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);

        try {
            tx.executeWithoutResult(status -> publisher.afterCommit(new Signal(Topic.ATTEMPT, "k1", audience)));
            assertThat(enteredPublish.await(5, TimeUnit.SECONDS)).isTrue();

            tx.executeWithoutResult(status -> publisher.afterCommit(new Signal(Topic.ATTEMPT, "k2", audience)));
            tx.executeWithoutResult(status -> publisher.afterCommit(new Signal(Topic.ATTEMPT, "k3", audience)));
            assertThat(releasePublish.getCount())
                    .as("subsequent transactions must commit before blocked Redis publish finishes")
                    .isEqualTo(1L);
            assertThat(publisher.droppedCount()).isEqualTo(1L);

            failNext.set(true);
            releasePublish.countDown();
            assertThat(resyncCalled.await(5, TimeUnit.SECONDS)).isTrue();

            failNext.set(false);
            tx.executeWithoutResult(status -> publisher.afterCommit(new Signal(Topic.ATTEMPT, "k-sentinel", audience)));
            assertThat(sentinelPublished.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(resyncCalls.get()).as("overflow batch must emit exactly one resync").isEqualTo(1);
        } finally {
            releasePublish.countDown();
            publisher.destroy();
        }
    }

    private Channel findChannel(UUID accountId) {
        return channelRegistry.activeChannels().stream()
                .filter(ch -> ch.accountId().equals(accountId))
                .findFirst()
                .orElseThrow();
    }
}
