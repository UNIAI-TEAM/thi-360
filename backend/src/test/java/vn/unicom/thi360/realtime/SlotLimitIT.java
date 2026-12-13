package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.realtime.bus.SignalBus;
import vn.unicom.thi360.realtime.bus.SignalCodec;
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
import vn.unicom.thi360.realtime.spi.RecipientAccess;
import vn.unicom.thi360.shared.security.LoginChannel;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

class SlotLimitIT extends AbstractIntegrationTest {

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private SessionStore sessionStore;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private Clock clock;

    private record SentFrame(String event, String data) {}

    private static final class RecordingTransport implements FrameTransport {
        final BlockingQueue<SentFrame> frames = new LinkedBlockingQueue<>();
        final CountDownLatch completed = new CountDownLatch(1);
        final AtomicBoolean closed = new AtomicBoolean(false);

        @Override
        public void send(String eventName, String jsonData) {
            frames.offer(new SentFrame(eventName, jsonData));
        }

        @Override
        public void complete() {
            closed.set(true);
            completed.countDown();
        }

        @Override
        public void completeWithError(Throwable ex) {
            closed.set(true);
            completed.countDown();
        }

        SentFrame awaitFrame(Duration timeout) throws InterruptedException {
            return frames.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }

        boolean awaitCompleted(Duration timeout) throws InterruptedException {
            return completed.await(timeout.toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    private record Node(
            ChannelRegistry registry,
            SignalBus bus,
            FrameWriter writer,
            ChannelTimers timers) implements AutoCloseable {
        @Override
        public void close() {
            bus.stop();
            registry.destroy();
            writer.destroy();
            timers.destroy();
        }
    }

    private Node createNode(RealtimeProperties props, RecipientAccess access) throws InterruptedException {
        SlotStore slotStore = new SlotStore(redisTemplate, props, clock);
        RecipientPolicy policy = new RecipientPolicy(access, List.of());
        ChannelTimers timers = new ChannelTimers(sessionStore, access, slotStore, props, clock);
        FrameWriter writer = new FrameWriter(slotStore, policy, props, objectMapper);
        Coalescer coalescer = new Coalescer(policy, props, timers, writer);
        ChannelRegistry registry = new ChannelRegistry(
                slotStore, writer, coalescer, timers, new SseFrameTransport.DefaultFactory(), props, clock);
        SignalBus bus = new SignalBus(redisConnectionFactory, redisTemplate, new SignalCodec(objectMapper), registry);
        bus.start();
        assertThat(bus.awaitReady(5, TimeUnit.SECONDS)).isTrue();
        return new Node(registry, bus, writer, timers);
    }

    private static RecipientAccess alwaysEligibleAccess() {
        return new RecipientAccess() {
            @Override
            public boolean learnerActive(UUID accountId, String sessionId) {
                return true;
            }

            @Override
            public boolean staffHas(UUID principalId, String sessionId, String permissionCode) {
                return true;
            }

            @Override
            public boolean staffChannelEligible(UUID principalId) {
                return true;
            }
        };
    }

    @Test
    void twoRegistriesOnSameRedisEnforceTenSlotsEvictOldestAcrossNodesAndKeepSession() throws Exception {
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofMillis(200), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        RecipientAccess access = alwaysEligibleAccess();

        UUID accountId = UUID.randomUUID();
        String sid = "sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, accountId, Realm.APP, LoginChannel.WEB);
        Instant exp = clock.instant().plusSeconds(1800);

        try (Node nodeA = createNode(props, access);
                Node nodeB = createNode(props, access)) {

            List<Channel> opened = new ArrayList<>();
            List<RecordingTransport> transports = new ArrayList<>();

            for (int i = 1; i <= 10; i++) {
                RecordingTransport t = new RecordingTransport();
                Node target = i <= 5 ? nodeA : nodeB;
                Channel ch = target.registry().openWithTransport(ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, t);
                SentFrame ready = t.awaitFrame(Duration.ofSeconds(5));
                assertThat(ready).isEqualTo(new SentFrame("ready", "{}"));
                opened.add(ch);
                transports.add(t);
            }

            RecordingTransport eleventhTransport = new RecordingTransport();
            Channel eleventh = nodeB.registry().openWithTransport(
                    ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, eleventhTransport);
            assertThat(eleventhTransport.awaitFrame(Duration.ofSeconds(5)))
                    .isEqualTo(new SentFrame("ready", "{}"));

            SentFrame evictedFrame = transports.get(0).awaitFrame(Duration.ofSeconds(5));
            assertThat(evictedFrame).isEqualTo(new SentFrame("evicted", "{}"));
            assertThat(transports.get(0).awaitCompleted(Duration.ofSeconds(5))).isTrue();
            assertThat(opened.get(0).closeReason()).contains(CloseReason.EVICTED);
            assertThat(eleventh.isReady()).isTrue();

            Set<String> members = redisTemplate.opsForZSet().range(SlotStore.slotsKey(Realm.APP, accountId), 0, -1);
            assertThat(members).hasSize(10).contains(eleventh.id()).doesNotContain(opened.get(0).id());
            assertThat(sessionStore.existsForUser(sid, accountId, Realm.APP)).isTrue();
        } finally {
            sessionStore.deleteSession(sid);
        }
    }

    @Test
    void channelEvictedWhileOpeningNeverReceivesReadyAndMissedEvictClosesOnNextPing() throws Exception {
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofMillis(200), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        RecipientAccess access = alwaysEligibleAccess();
        SlotStore directStore = new SlotStore(redisTemplate, props, clock);

        UUID accountId = UUID.randomUUID();
        String sid = "sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, accountId, Realm.APP, LoginChannel.WEB);
        Instant exp = clock.instant().plusSeconds(1800);

        try (Node node = createNode(props, access)) {
            RecordingTransport openingTransport = new RecordingTransport();
            Channel openingChannel = node.registry().openWithTransport(
                    ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, openingTransport, false);
            assertThat(openingChannel.isOpening()).isTrue();

            for (int i = 2; i <= 11; i++) {
                directStore.acquire(Realm.APP, accountId, "other-" + i, exp);
            }
            node.registry().triggerReady(openingChannel);

            assertThat(openingTransport.awaitCompleted(Duration.ofSeconds(5))).isTrue();
            assertThat(openingTransport.frames).isEmpty();
            assertThat(openingChannel.closeReason()).contains(CloseReason.EVICTED);

            UUID account2 = UUID.randomUUID();
            String sid2 = "sid2-" + UUID.randomUUID();
            sessionStore.createSession(sid2, account2, Realm.APP, LoginChannel.WEB);
            try {
                RecordingTransport t2 = new RecordingTransport();
                Channel ch2 = node.registry().openWithTransport(
                        ChannelKind.LEARNER, Realm.APP, account2, sid2, exp, t2);
                assertThat(t2.awaitFrame(Duration.ofSeconds(5))).isEqualTo(new SentFrame("ready", "{}"));

                directStore.release(Realm.APP, account2, ch2.id());
                assertThat(t2.awaitCompleted(Duration.ofSeconds(5))).isTrue();
                assertThat(ch2.closeReason()).contains(CloseReason.EVICTED);
                assertThat(sessionStore.existsForUser(sid2, account2, Realm.APP)).isTrue();
            } finally {
                sessionStore.deleteSession(sid2);
            }
        } finally {
            sessionStore.deleteSession(sid);
        }
    }
}
