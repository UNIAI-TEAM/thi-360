package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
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

    private record Opened(Channel channel, RecordingTransport transport) {}

    @Test
    void twoRegistriesOnSameRedisEnforceTenSlotsEvictOldestAcrossNodesAndKeepSession() throws Exception {
        RealtimeProperties props = new RealtimeProperties(
                Duration.ofMillis(200), Duration.ofMinutes(30), 10, null, 100, Duration.ofSeconds(5), null);
        RecipientAccess access = alwaysEligibleAccess();

        UUID accountId = UUID.randomUUID();
        String sid = "sid-" + UUID.randomUUID();
        sessionStore.createSession(sid, accountId, Realm.APP, LoginChannel.WEB);
        Instant exp = clock.instant().plusSeconds(1800);

        ExecutorService callers = Executors.newFixedThreadPool(11);
        try (Node nodeA = createNode(props, access);
                Node nodeB = createNode(props, access)) {

            CyclicBarrier barrier = new CyclicBarrier(11);
            List<Future<Opened>> futures = new ArrayList<>();
            for (int i = 0; i < 11; i++) {
                Node target = i < 5 ? nodeA : nodeB;
                futures.add(callers.submit(() -> {
                    RecordingTransport transport = new RecordingTransport();
                    barrier.await(5, TimeUnit.SECONDS);
                    Channel ch = target.registry()
                            .openWithTransport(ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, transport);
                    return new Opened(ch, transport);
                }));
            }

            List<Opened> opened = new ArrayList<>(11);
            for (Future<Opened> future : futures) {
                opened.add(future.get(10, TimeUnit.SECONDS));
            }

            String slotsKey = SlotStore.slotsKey(Realm.APP, accountId);
            String expKey = SlotStore.expKey(Realm.APP, accountId);
            Set<ZSetOperations.TypedTuple<String>> tuples = redisTemplate.opsForZSet().rangeWithScores(slotsKey, 0, -1);
            assertThat(tuples).hasSize(10);

            List<Double> scores = tuples.stream()
                    .map(ZSetOperations.TypedTuple::getScore)
                    .sorted()
                    .toList();
            assertThat(scores)
                    .as("Redis ZSET must keep sequences 2..11 and evict sequence 1 (oldest)")
                    .containsExactly(2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0, 9.0, 10.0, 11.0);

            Set<String> survivingIds = tuples.stream()
                    .map(ZSetOperations.TypedTuple::getValue)
                    .collect(Collectors.toSet());
            String newestId = tuples.stream()
                    .filter(t -> Double.valueOf(11.0).equals(t.getScore()))
                    .map(ZSetOperations.TypedTuple::getValue)
                    .findFirst()
                    .orElseThrow();

            Map<String, Opened> byId = opened.stream().collect(Collectors.toMap(o -> o.channel().id(), o -> o));
            List<Opened> evictedList = opened.stream()
                    .filter(o -> !survivingIds.contains(o.channel().id()))
                    .toList();
            assertThat(evictedList).hasSize(1);
            Opened evicted = evictedList.getFirst();
            Opened newest = byId.get(newestId);

            assertThat(evicted.transport().awaitCompleted(Duration.ofSeconds(5))).isTrue();
            assertThat(evicted.channel().closeReason()).contains(CloseReason.EVICTED);
            List<SentFrame> drained = new ArrayList<>();
            evicted.transport().frames.drainTo(drained);
            assertThat(drained)
                    .as("evicted channel must either close silently before ready or emit ready then evicted with {}")
                    .isIn(List.of(), List.of(new SentFrame("ready", "{}"), new SentFrame("evicted", "{}")));

            for (String survivingId : survivingIds) {
                Opened survivor = byId.get(survivingId);
                assertThat(survivor.transport().awaitFrame(Duration.ofSeconds(5)))
                        .isEqualTo(new SentFrame("ready", "{}"));
                assertThat(survivor.channel().isClosed()).isFalse();
            }
            assertThat(newest.channel().isReady()).isTrue();

            Set<Object> hashFields = redisTemplate.opsForHash().keys(expKey);
            assertThat(hashFields).map(Object::toString).containsExactlyInAnyOrderElementsOf(survivingIds);
            assertThat(sessionStore.existsForUser(sid, accountId, Realm.APP)).isTrue();
        } finally {
            callers.shutdownNow();
            sessionStore.deleteSession(sid);
        }
    }

    @Test
    void readyOldestChannelOnNodeAReceivesEvictedPayloadWhenEleventhOpensOnNodeB() throws Exception {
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
                Channel ch = target.registry()
                        .openWithTransport(ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, t);
                assertThat(t.awaitFrame(Duration.ofSeconds(5))).isEqualTo(new SentFrame("ready", "{}"));
                long readyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                while (!ch.isReady() && System.nanoTime() < readyDeadline) {
                    Thread.sleep(10);
                }
                assertThat(ch.isReady()).isTrue();
                opened.add(ch);
                transports.add(t);
            }

            RecordingTransport eleventhTransport = new RecordingTransport();
            Channel eleventh = nodeB.registry()
                    .openWithTransport(ChannelKind.LEARNER, Realm.APP, accountId, sid, exp, eleventhTransport);
            assertThat(eleventhTransport.awaitFrame(Duration.ofSeconds(5)))
                    .isEqualTo(new SentFrame("ready", "{}"));
            long eleventhReadyDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!eleventh.isReady() && System.nanoTime() < eleventhReadyDeadline) {
                Thread.sleep(10);
            }

            SentFrame evictedFrame = transports.getFirst().awaitFrame(Duration.ofSeconds(5));
            assertThat(evictedFrame)
                    .as("READY oldest channel on node A must receive evicted frame with {} payload when evicted from node B")
                    .isEqualTo(new SentFrame("evicted", "{}"));
            assertThat(transports.getFirst().awaitCompleted(Duration.ofSeconds(5))).isTrue();
            assertThat(opened.getFirst().closeReason()).contains(CloseReason.EVICTED);
            assertThat(eleventh.isReady()).isTrue();

            String slotsKey = SlotStore.slotsKey(Realm.APP, accountId);
            String expKey = SlotStore.expKey(Realm.APP, accountId);
            Set<String> members = redisTemplate.opsForZSet().range(slotsKey, 0, -1);
            assertThat(members).hasSize(10).contains(eleventh.id()).doesNotContain(opened.getFirst().id());
            Set<Object> hashFields = redisTemplate.opsForHash().keys(expKey);
            assertThat(hashFields).map(Object::toString).containsExactlyInAnyOrderElementsOf(members);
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
