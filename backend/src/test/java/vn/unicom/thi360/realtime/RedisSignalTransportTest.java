package vn.unicom.thi360.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import vn.unicom.thi360.realtime.bus.RedisSignalTransport;
import vn.unicom.thi360.realtime.bus.SignalBus;
import vn.unicom.thi360.realtime.bus.SignalCodec;
import vn.unicom.thi360.realtime.spi.Audience;
import vn.unicom.thi360.realtime.spi.Signal;
import vn.unicom.thi360.realtime.spi.StaffPermissionCodes;
import vn.unicom.thi360.realtime.spi.Topic;
import vn.unicom.thi360.shared.security.Realm;

class RedisSignalTransportTest {

    private record PublishedFrame(String channel, String payload) {}

    @Test
    void publishSignalsUsesPipelineInFifoOrderWithStringSerializer() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.getStringSerializer()).thenReturn(RedisSerializer.string());

        List<PublishedFrame> published = new ArrayList<>();
        RedisConnection connection = mock(RedisConnection.class);
        when(connection.publish(any(byte[].class), any(byte[].class))).thenAnswer(inv -> {
            byte[] ch = inv.getArgument(0);
            byte[] body = inv.getArgument(1);
            published.add(new PublishedFrame(
                    new String(ch, StandardCharsets.UTF_8),
                    new String(body, StandardCharsets.UTF_8)));
            return 1L;
        });
        when(redisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> callback = inv.getArgument(0);
            assertThat(callback.doInRedis(connection)).isNull();
            return List.of();
        });

        SignalCodec codec = new SignalCodec(new ObjectMapper());
        RedisSignalTransport transport = new RedisSignalTransport(redisTemplate, codec);

        UUID userId = UUID.randomUUID();
        Signal s1 = new Signal(Topic.LEARNER_BELL, null, new Audience.Owner(userId, Realm.APP, null));
        Signal s2 = new Signal(Topic.ATTEMPT, "att-2", new Audience.Owner(userId, Realm.APP, null));
        Signal s3 = new Signal(
                Topic.DESK_TICKETS, "tk-3", new Audience.Staff(Set.of(StaffPermissionCodes.SUPPORT_VIEW), null));

        transport.publishSignals(List.of(s1, s2, s3));

        verify(redisTemplate, times(1)).executePipelined(any(RedisCallback.class));
        verify(redisTemplate, never()).convertAndSend(anyString(), any());
        assertThat(published).containsExactly(
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, codec.encodeSignal(s1)),
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, codec.encodeSignal(s2)),
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, codec.encodeSignal(s3)));
    }

    @Test
    void brokenSignalEncodingDoesNotDropRemainingSignalsInBatch() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.getStringSerializer()).thenReturn(RedisSerializer.string());

        List<PublishedFrame> published = new ArrayList<>();
        RedisConnection connection = mock(RedisConnection.class);
        when(connection.publish(any(byte[].class), any(byte[].class))).thenAnswer(inv -> {
            byte[] ch = inv.getArgument(0);
            byte[] body = inv.getArgument(1);
            published.add(new PublishedFrame(
                    new String(ch, StandardCharsets.UTF_8),
                    new String(body, StandardCharsets.UTF_8)));
            return 1L;
        });
        when(redisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> callback = inv.getArgument(0);
            assertThat(callback.doInRedis(connection)).isNull();
            return List.of();
        });

        SignalCodec flakyCodec = new SignalCodec(new ObjectMapper()) {
            @Override
            public String encodeSignal(Signal signal) {
                if ("broken".equals(signal.key())) {
                    throw new IllegalStateException("Simulated signal encoding failure");
                }
                return super.encodeSignal(signal);
            }
        };
        RedisSignalTransport transport = new RedisSignalTransport(redisTemplate, flakyCodec);

        Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
        Signal good1 = new Signal(Topic.ATTEMPT, "good-1", owner);
        Signal broken = new Signal(Topic.ATTEMPT, "broken", owner);
        Signal good2 = new Signal(Topic.ATTEMPT, "good-2", owner);

        transport.publishSignals(List.of(good1, broken, good2));

        verify(redisTemplate, times(1)).executePipelined(any(RedisCallback.class));
        assertThat(published).containsExactly(
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, flakyCodec.encodeSignal(good1)),
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, flakyCodec.encodeSignal(good2)));
    }

    @Test
    void singleSignalPublishesExactChannelAndEncodedPayload() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        SignalCodec codec = new SignalCodec(new ObjectMapper());
        RedisSignalTransport transport = new RedisSignalTransport(redisTemplate, codec);

        Signal signal = new Signal(
                Topic.ORDER_STATUS, "ORD-1", new Audience.Owner(UUID.randomUUID(), Realm.APP, null));
        transport.publishSignals(List.of(signal));

        verify(redisTemplate, times(1)).convertAndSend(SignalBus.SIGNAL_CHANNEL, codec.encodeSignal(signal));
        verify(redisTemplate, never()).executePipelined(any(RedisCallback.class));
    }

    @Test
    void nullEncodedPayloadIsSkippedWithoutDroppingRemainingSignalsInBatch() {
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        when(redisTemplate.getStringSerializer()).thenReturn(RedisSerializer.string());

        List<PublishedFrame> published = new ArrayList<>();
        RedisConnection connection = mock(RedisConnection.class);
        when(connection.publish(any(byte[].class), nullable(byte[].class))).thenAnswer(inv -> {
            byte[] ch = inv.getArgument(0);
            byte[] body = inv.getArgument(1);
            published.add(new PublishedFrame(
                    new String(ch, StandardCharsets.UTF_8),
                    body != null ? new String(body, StandardCharsets.UTF_8) : "<null>"));
            return 1L;
        });
        when(redisTemplate.executePipelined(any(RedisCallback.class))).thenAnswer(inv -> {
            RedisCallback<?> callback = inv.getArgument(0);
            assertThat(callback.doInRedis(connection)).isNull();
            return List.of();
        });

        SignalCodec nullReturningCodec = new SignalCodec(new ObjectMapper()) {
            @Override
            public String encodeSignal(Signal signal) {
                if ("null-payload".equals(signal.key())) {
                    return null;
                }
                return super.encodeSignal(signal);
            }
        };
        RedisSignalTransport transport = new RedisSignalTransport(redisTemplate, nullReturningCodec);

        Audience owner = new Audience.Owner(UUID.randomUUID(), Realm.APP, null);
        Signal good1 = new Signal(Topic.ATTEMPT, "good-1", owner);
        Signal nullPayload = new Signal(Topic.ATTEMPT, "null-payload", owner);
        Signal good2 = new Signal(Topic.ATTEMPT, "good-2", owner);

        transport.publishSignals(List.of(good1, nullPayload, good2));

        verify(redisTemplate, times(1)).executePipelined(any(RedisCallback.class));
        assertThat(published).containsExactly(
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, nullReturningCodec.encodeSignal(good1)),
                new PublishedFrame(SignalBus.SIGNAL_CHANNEL, nullReturningCodec.encodeSignal(good2)));
    }
}
