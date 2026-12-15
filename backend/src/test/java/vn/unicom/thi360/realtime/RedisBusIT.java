package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.RedisClient;
import io.lettuce.core.RedisURI;
import io.lettuce.core.pubsub.RedisPubSubAdapter;
import io.lettuce.core.pubsub.StatefulRedisPubSubConnection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.Container;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalBus;
import vn.unicom.thi360.realtime.bus.SignalCodec;
import vn.unicom.thi360.realtime.channel.Channel;
import vn.unicom.thi360.realtime.channel.ChannelRegistry;
import vn.unicom.thi360.realtime.channel.CloseReason;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.realtime.support.AbstractRealtimeStreamIT;
import vn.unicom.thi360.realtime.support.RealtimeStreamClient;
import vn.unicom.thi360.shared.security.Realm;

class RedisBusIT extends AbstractRealtimeStreamIT {

    @Autowired
    private SignalBus signalBus;

    @Autowired
    private SignalCodec signalCodec;

    @Autowired
    private RedisSignalTransport redisSignalTransport;

    @Autowired
    private ChannelRegistry channelRegistry;

    @AfterEach
    void ensureBusRestored() throws InterruptedException {
        if (!signalBus.isRunning()) {
            signalBus.start();
        }
        signalBus.awaitReady(5, TimeUnit.SECONDS);
    }

    @Test
    void signalPublishedFromSeparateRedisConnectionReachesOpenChannel() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.bus.sep");

        LettuceConnectionFactory externalFactory =
                new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        externalFactory.afterPropertiesSet();
        StringRedisTemplate externalTemplate = new StringRedisTemplate(externalFactory);
        externalTemplate.afterPropertiesSet();

        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            String encoded = signalCodec.encodeSignal(new Signal(
                    Topic.ORDER_STATUS, "ORD-42", new Audience.Owner(learner.userId(), Realm.APP, null)));
            externalTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, encoded);

            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(frame).isNotNull();
            assertThat(frame.event()).isEqualTo("order.status");
            assertThat(frame.key()).isEqualTo("ORD-42");
        } finally {
            externalFactory.destroy();
        }
    }

    @Test
    void pubsubClientKillClosesExistingChannelsAndBlocksReadyUntilResubscribed() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.bus.kill");

        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            Channel channel = channelRegistry.activeChannels().stream()
                    .filter(ch -> ch.accountId().equals(learner.userId()))
                    .findFirst()
                    .orElseThrow();

            Container.ExecResult killed = REDIS.execInContainer("redis-cli", "CLIENT", "KILL", "TYPE", "pubsub");
            assertThat(killed.getExitCode()).isZero();
            assertThat(Integer.parseInt(killed.getStdout().trim())).isGreaterThanOrEqualTo(1);

            assertThat(conn.awaitClosed(Duration.ofSeconds(5))).isTrue();
            assertThat(channel.closeReason()).contains(CloseReason.BUS_LOST);
        }

        assertThat(signalBus.awaitReady(5, TimeUnit.SECONDS)).isTrue();

        signalBus.stop();
        assertThat(signalBus.isBusReady()).isFalse();

        try (var pendingConn = streamClient().open("/api/v1/me/events", learner.cookieHeader())) {
            assertThat(pendingConn.pollNonPingFrame(Duration.ofMillis(400))).isNull();

            signalBus.start();
            assertThat(signalBus.awaitReady(5, TimeUnit.SECONDS)).isTrue();

            RealtimeStreamClient.SseFrame ready = pendingConn.nextFrame(Duration.ofSeconds(5));
            assertThat(ready).isNotNull();
            assertThat(ready.event()).isEqualTo("ready");

            String encoded = signalCodec.encodeSignal(new Signal(
                    Topic.ATTEMPT, "after-resub", new Audience.Owner(learner.userId(), Realm.APP, null)));
            redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, encoded);

            RealtimeStreamClient.SseFrame delivered = pendingConn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(delivered).isNotNull();
            assertThat(delivered.event()).isEqualTo("attempt");
            assertThat(delivered.key()).isEqualTo("after-resub");
        }
    }

    @Test
    void killingNonPubSubRedisConnectionDoesNotCloseHealthySseChannels() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.bus.nonpubsub");

        try (var conn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            Channel channel = channelRegistry.activeChannels().stream()
                    .filter(ch -> ch.accountId().equals(learner.userId()))
                    .findFirst()
                    .orElseThrow();

            // Ensure a normal command connection on the shared Lettuce client is active.
            redisTemplate.opsForValue().get("rt:nonpubsub:probe");

            Container.ExecResult killed = REDIS.execInContainer("redis-cli", "CLIENT", "KILL", "TYPE", "normal");
            assertThat(killed.getExitCode()).isZero();
            assertThat(Integer.parseInt(killed.getStdout().trim())).isGreaterThanOrEqualTo(1);

            assertThat(conn.awaitClosed(Duration.ofMillis(600)))
                    .as("disconnecting a normal Redis connection must not close healthy SSE channels")
                    .isFalse();
            assertThat(signalBus.isBusReady()).isTrue();
            assertThat(channel.isReady()).isTrue();
            assertThat(channel.closeReason()).isEmpty();

            String encoded = signalCodec.encodeSignal(new Signal(
                    Topic.ORDER_STATUS, "ORD-STILL-ALIVE", new Audience.Owner(learner.userId(), Realm.APP, null)));
            redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, encoded);

            RealtimeStreamClient.SseFrame frame = conn.nextNonPingFrame(Duration.ofSeconds(5));
            assertThat(frame).isNotNull();
            assertThat(frame.event()).isEqualTo("order.status");
            assertThat(frame.key()).isEqualTo("ORD-STILL-ALIVE");
        }
    }

    @Test
    void publishSignalsBatchViaRealRedisPipelineDeliversAllInFifoOrder() throws Exception {
        LiveSession learner = provisionLearnerAndLogin("rt.bus.pipe");
        Audience owner = new Audience.Owner(learner.userId(), Realm.APP, null);

        List<Signal> batch = List.of(
                new Signal(Topic.ATTEMPT, "pipe-1", owner),
                new Signal(Topic.ATTEMPT, "pipe-2", owner),
                new Signal(Topic.ATTEMPT, "pipe-3", owner),
                new Signal(Topic.ATTEMPT, "pipe-4", owner),
                new Signal(Topic.ATTEMPT, "pipe-5", owner));

        RedisClient rawClient = RedisClient.create(RedisURI.create(REDIS.getHost(), REDIS.getMappedPort(6379)));
        BlockingQueue<String> wirePayloads = new LinkedBlockingQueue<>();
        try (StatefulRedisPubSubConnection<String, String> subConn = rawClient.connectPubSub();
                var sseConn = openAndAwaitReady("/api/v1/me/events", learner.cookieHeader())) {
            subConn.addListener(new RedisPubSubAdapter<>() {
                @Override
                public void message(String channel, String message) {
                    if (SignalBus.SIGNAL_CHANNEL.equals(channel)) {
                        wirePayloads.offer(message);
                    }
                }
            });
            subConn.sync().subscribe(SignalBus.SIGNAL_CHANNEL);

            redisSignalTransport.publishSignals(batch);

            List<String> expectedPayloads = batch.stream().map(signalCodec::encodeSignal).toList();
            List<String> receivedPayloads = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                String payload = wirePayloads.poll(5, TimeUnit.SECONDS);
                assertThat(payload).isNotNull();
                receivedPayloads.add(payload);
            }
            assertThat(receivedPayloads).containsExactlyElementsOf(expectedPayloads);

            List<String> sseKeys = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) {
                RealtimeStreamClient.SseFrame frame = sseConn.nextNonPingFrame(Duration.ofSeconds(5));
                assertThat(frame).isNotNull();
                assertThat(frame.event()).isEqualTo("attempt");
                sseKeys.add(frame.key());
            }
            assertThat(sseKeys).containsExactlyInAnyOrder("pipe-1", "pipe-2", "pipe-3", "pipe-4", "pipe-5");
        } finally {
            rawClient.shutdown();
        }
    }
}
