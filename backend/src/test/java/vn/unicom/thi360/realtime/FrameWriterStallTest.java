package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import vn.unicom.thi360.realtime.bus.SlotStore;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelKind;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.channel.ChannelTimers;
import vn.unicom.thi360.realtime.channel.CloseReason;
import vn.unicom.thi360.realtime.channel.Coalescer;
import vn.unicom.thi360.realtime.channel.FrameTransport;
import vn.unicom.thi360.realtime.channel.FrameWriter;
import vn.unicom.thi360.realtime.channel.RecipientPolicy;
import vn.unicom.thi360.realtime.channel.SseFrameTransport;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

class FrameWriterStallTest {

    private static final Instant NOW = Instant.parse("2026-12-15T10:00:00Z");

    private static final class UninterruptibleLockHoldingEmitter extends SseEmitter {
        final CountDownLatch stallEntered = new CountDownLatch(1);
        final CountDownLatch releaseLock = new CountDownLatch(1);
        final AtomicBoolean sawInterrupt = new AtomicBoolean(false);
        final AtomicBoolean armed = new AtomicBoolean(false);
        final CountDownLatch completedLatch = new CountDownLatch(1);
        final AtomicBoolean completedWithError = new AtomicBoolean(false);
        final CountDownLatch readySent = new CountDownLatch(1);
        private boolean readyDone;

        UninterruptibleLockHoldingEmitter() {
            super(0L);
        }

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (!readyDone) {
                readyDone = true;
                readySent.countDown();
                return;
            }
            if (armed.compareAndSet(false, true)) {
                this.writeLock.lock();
                try {
                    stallEntered.countDown();
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                    while (releaseLock.getCount() > 0 && System.nanoTime() < deadline) {
                        try {
                            releaseLock.await(50, TimeUnit.MILLISECONDS);
                        } catch (InterruptedException ex) {
                            sawInterrupt.set(true);
                        }
                    }
                } finally {
                    this.writeLock.unlock();
                }
                throw new IOException("stalled write aborted");
            }
        }

        @Override
        public void complete() {
            super.complete();
            completedLatch.countDown();
        }

        @Override
        public void completeWithError(Throwable ex) {
            super.completeWithError(ex);
            completedWithError.set(true);
            completedLatch.countDown();
        }
    }

    @Test
    void watchdogDoesNotDeadlockOnEmitterWriteLockAndClosesBothStalledChannelsIndependently() throws Exception {
        SlotStore slotStore = mock(SlotStore.class);
        when(slotStore.acquire(any(), any(), anyString(), any())).thenReturn(List.of());
        when(slotStore.isMember(any(), any(), anyString())).thenReturn(true);

        List<String> releasedSlots = new CopyOnWriteArrayList<>();
        CountDownLatch twoSlotsReleased = new CountDownLatch(2);
        doAnswer(inv -> {
                    releasedSlots.add(inv.getArgument(2));
                    twoSlotsReleased.countDown();
                    return null;
                })
                .when(slotStore)
                .release(any(), any(), anyString());

        RecipientAccess access = mock(RecipientAccess.class);
        when(access.learnerActive(any(), anyString())).thenReturn(true);
        SessionStore sessionStore = mock(SessionStore.class);

        RealtimeProperties props = new RealtimeProperties(
                Duration.ofSeconds(25),
                Duration.ofMinutes(30),
                10,
                java.util.Map.of("default", Duration.ofMillis(20)),
                100,
                Duration.ofMillis(150),
                null);
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        ChannelTimers timers = new ChannelTimers(sessionStore, access, slotStore, props, clock);
        FrameWriter writer = new FrameWriter(slotStore, policy, props, new ObjectMapper());
        Coalescer coalescer = new Coalescer(policy, props, timers, writer);
        ChannelRegistry registry = new ChannelRegistry(
                slotStore, writer, coalescer, timers, new SseFrameTransport.DefaultFactory(), props, clock);

        UninterruptibleLockHoldingEmitter emitter1 = new UninterruptibleLockHoldingEmitter();
        UninterruptibleLockHoldingEmitter emitter2 = new UninterruptibleLockHoldingEmitter();
        CountDownLatch healthyReceived = new CountDownLatch(1);
        CountDownLatch healthyReady = new CountDownLatch(1);
        FrameTransport healthyTransport = new FrameTransport() {
            @Override
            public void send(String eventName, String jsonData) {
                if ("ready".equals(eventName)) {
                    healthyReady.countDown();
                } else if ("attempt".equals(eventName)) {
                    healthyReceived.countDown();
                }
            }

            @Override
            public void complete() {}

            @Override
            public void completeWithError(Throwable ex) {}
        };

        try {
            UUID user1 = UUID.randomUUID();
            UUID user2 = UUID.randomUUID();
            UUID user3 = UUID.randomUUID();
            Instant exp = NOW.plusSeconds(300);

            Channel ch1 = registry.openWithTransport(
                    ChannelKind.LEARNER, Realm.APP, user1, "sid-1", exp, new SseFrameTransport(emitter1));
            Channel ch2 = registry.openWithTransport(
                    ChannelKind.LEARNER, Realm.APP, user2, "sid-2", exp, new SseFrameTransport(emitter2));
            Channel ch3 = registry.openWithTransport(
                    ChannelKind.LEARNER, Realm.APP, user3, "sid-3", exp, healthyTransport);

            assertThat(emitter1.readySent.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(emitter2.readySent.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(healthyReady.await(5, TimeUnit.SECONDS)).isTrue();

            long waitReadyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while ((!ch1.isReady() || !ch2.isReady() || !ch3.isReady())
                    && System.nanoTime() < waitReadyDeadline) {
                Thread.sleep(10);
            }

            registry.dispatchSignal(new Signal(Topic.ATTEMPT, "stall-1", new Audience.Owner(user1, Realm.APP, null)));
            registry.dispatchSignal(new Signal(Topic.ATTEMPT, "stall-2", new Audience.Owner(user2, Realm.APP, null)));

            assertThat(emitter1.stallEntered.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(emitter2.stallEntered.await(5, TimeUnit.SECONDS)).isTrue();

            registry.dispatchSignal(new Signal(Topic.ATTEMPT, "ok-3", new Audience.Owner(user3, Realm.APP, null)));
            assertThat(healthyReceived.await(1, TimeUnit.SECONDS)).isTrue();

            // Even while BOTH writers are still holding emitter.writeLock uninterruptibly,
            // watchdog must close BOTH channels, interrupt BOTH writers, and release BOTH slots.
            assertThat(twoSlotsReleased.await(2, TimeUnit.SECONDS))
                    .as("both stalled channel slots must be released while writeLock is held")
                    .isTrue();
            assertThat(releasedSlots).containsExactlyInAnyOrder(ch1.id(), ch2.id());
            assertThat(ch1.closeReason()).contains(CloseReason.WRITE_STALLED);
            assertThat(ch2.closeReason()).contains(CloseReason.WRITE_STALLED);
            assertThat(emitter1.sawInterrupt.get()).as("writer 1 must be interrupted").isTrue();
            assertThat(emitter2.sawInterrupt.get()).as("writer 2 must be interrupted").isTrue();
            assertThat(emitter1.completedLatch.getCount())
                    .as("emitter 1 completion must stay deferred while writeLock is held")
                    .isEqualTo(1L);
            assertThat(emitter2.completedLatch.getCount())
                    .as("emitter 2 completion must stay deferred while writeLock is held")
                    .isEqualTo(1L);
            assertThat(registry.activeChannels()).containsExactly(ch3);

            emitter1.releaseLock.countDown();
            emitter2.releaseLock.countDown();
            assertThat(emitter1.completedLatch.await(2, TimeUnit.SECONDS))
                    .as("emitter 1 must complete after writeLock is released")
                    .isTrue();
            assertThat(emitter2.completedLatch.await(2, TimeUnit.SECONDS))
                    .as("emitter 2 must complete after writeLock is released")
                    .isTrue();
            assertThat(emitter1.completedWithError.get()).isTrue();
            assertThat(emitter2.completedWithError.get()).isTrue();
        } finally {
            emitter1.releaseLock.countDown();
            emitter2.releaseLock.countDown();
            registry.destroy();
            writer.destroy();
            timers.destroy();
        }
    }
}
