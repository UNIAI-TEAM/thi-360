package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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

    @TestConfiguration
    static class LatchedTransportConfig {
        @Bean
        @Primary
        LatchedFrameTransportFactory latchedFrameTransportFactory() {
            return new LatchedFrameTransportFactory();
        }
    }

    static class LatchedFrameTransportFactory implements FrameTransportFactory {
        private final ConcurrentHashMap<UUID, StallHook> hooksByUser = new ConcurrentHashMap<>();

        void armStall(UUID userId, CountDownLatch entered, CountDownLatch release) {
            hooksByUser.put(userId, new StallHook(entered, release, new AtomicBoolean(false)));
        }

        void clear() {
            hooksByUser.clear();
        }

        @Override
        public FrameTransport create(Channel channel, SseEmitter emitter) {
            SseFrameTransport delegate = new SseFrameTransport(emitter);
            return new FrameTransport() {
                @Override
                public void send(String eventName, String jsonData) throws IOException {
                    StallHook hook = hooksByUser.get(channel.accountId());
                    if (hook != null && !"ready".equals(eventName) && hook.armed.compareAndSet(false, true)) {
                        hook.entered.countDown();
                        try {
                            hook.release.await(10, TimeUnit.SECONDS);
                        } catch (InterruptedException ex) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Interrupted while stalled", ex);
                        }
                    }
                    delegate.send(eventName, jsonData);
                }

                @Override
                public void complete() {
                    delegate.complete();
                }

                @Override
                public void completeWithError(Throwable ex) {
                    delegate.completeWithError(ex);
                }
            };
        }

        private record StallHook(CountDownLatch entered, CountDownLatch release, AtomicBoolean armed) {}
    }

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
        LiveSession learnerA = provisionLearnerAndLogin("rt.slow.a");
        LiveSession learnerB = provisionLearnerAndLogin("rt.slow.b");

        CountDownLatch stallEntered = new CountDownLatch(1);
        CountDownLatch releaseStall = new CountDownLatch(1);
        transportFactory.armStall(learnerA.userId(), stallEntered, releaseStall);

        try (var connA = openAndAwaitReady("/api/v1/me/events", learnerA.cookieHeader());
                var connB = openAndAwaitReady("/api/v1/me/events", learnerB.cookieHeader())) {

            String channelAId = channelRegistry.activeChannels().stream()
                    .filter(ch -> ch.accountId().equals(learnerA.userId()))
                    .map(Channel::id)
                    .findFirst()
                    .orElseThrow();

            realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "slow-a", new Audience.Owner(learnerA.userId(), Realm.APP, null)));
            assertThat(stallEntered.await(5, TimeUnit.SECONDS)).isTrue();

            TransactionTemplate tx = new TransactionTemplate(transactionManager);
            tx.executeWithoutResult(status -> realtimePublisher.afterCommit(new Signal(
                    Topic.ATTEMPT, "fast-b", new Audience.Owner(learnerB.userId(), Realm.APP, null))));

            RealtimeStreamClient.SseFrame frameB = connB.nextNonPingFrame(Duration.ofSeconds(3));
            assertThat(frameB).isNotNull();
            assertThat(frameB.event()).isEqualTo("attempt");
            assertThat(frameB.key()).isEqualTo("fast-b");

            assertThat(connA.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(channelRegistry.lastCloseReason(channelAId)).contains(CloseReason.WRITE_STALLED);
            assertThat(slotStore.isMember(Realm.APP, learnerA.userId(), channelAId)).isFalse();
        } finally {
            releaseStall.countDown();
        }
    }

    @Test
    void slowOrFailingRedisPublishDoesNotBlockTransactionCommitAndOverflowSetsResync() throws Exception {
        CountDownLatch enteredPublish = new CountDownLatch(1);
        CountDownLatch releasePublish = new CountDownLatch(1);
        AtomicInteger resyncCalls = new AtomicInteger();
        CountDownLatch resyncCalled = new CountDownLatch(1);
        AtomicBoolean failNext = new AtomicBoolean(false);

        SignalTransport flakyTransport = new SignalTransport() {
            @Override
            public void publishSignal(Signal signal) {
                enteredPublish.countDown();
                try {
                    releasePublish.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                if (failNext.get()) {
                    throw new RuntimeException("Simulated Redis publish failure");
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
            assertThat(publisher.droppedCount()).isGreaterThanOrEqualTo(1);

            failNext.set(true);
            releasePublish.countDown();
            assertThat(resyncCalled.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(resyncCalls.get()).isGreaterThanOrEqualTo(1);
        } finally {
            releasePublish.countDown();
            publisher.destroy();
        }
    }
}
