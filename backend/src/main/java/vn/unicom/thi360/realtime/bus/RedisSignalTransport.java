package vn.unicom.thi360.realtime.bus;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Signal;

@Component
public class RedisSignalTransport implements SignalTransport {

    private static final Logger log = LoggerFactory.getLogger(RedisSignalTransport.class);
    private static final long WARN_LOG_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(5);

    private final StringRedisTemplate redisTemplate;
    private final SignalCodec codec;
    private final AtomicLong lastWarnLogNanos = new AtomicLong(System.nanoTime() - WARN_LOG_INTERVAL_NANOS);

    public RedisSignalTransport(StringRedisTemplate redisTemplate, SignalCodec codec) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
    }

    @Override
    public void publishSignals(List<Signal> signals) {
        if (signals == null || signals.isEmpty()) {
            return;
        }
        List<String> payloads = encodeBatch(signals);
        if (payloads.isEmpty()) {
            return;
        }
        if (payloads.size() == 1) {
            redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, payloads.getFirst());
            return;
        }
        RedisSerializer<String> serializer = Objects.requireNonNullElse(
                redisTemplate.getStringSerializer(), RedisSerializer.string());
        byte[] channelBytes = serializer.serialize(SignalBus.SIGNAL_CHANNEL);
        List<byte[]> bodyBytes = new ArrayList<>(payloads.size());
        for (String payload : payloads) {
            bodyBytes.add(serializer.serialize(payload));
        }
        redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (byte[] body : bodyBytes) {
                connection.publish(channelBytes, body);
            }
            return null;
        });
    }

    @Override
    public void publishResync() {
        redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, codec.encodeResync());
    }

    private List<String> encodeBatch(List<Signal> signals) {
        List<String> payloads = new ArrayList<>(signals.size());
        for (Signal signal : signals) {
            if (signal == null) {
                warnRateLimited("Skipping null realtime signal in batch", null);
                continue;
            }
            try {
                String encoded = codec.encodeSignal(signal);
                if (encoded == null) {
                    warnRateLimited("Signal codec returned null payload; skipping item in batch", null);
                    continue;
                }
                payloads.add(encoded);
            } catch (RuntimeException ex) {
                warnRateLimited("Failed to encode realtime signal; skipping item in batch", ex);
            }
        }
        return payloads;
    }

    private void warnRateLimited(String message, Throwable cause) {
        long now = System.nanoTime();
        long prev = lastWarnLogNanos.get();
        if (now - prev >= WARN_LOG_INTERVAL_NANOS && lastWarnLogNanos.compareAndSet(prev, now)) {
            if (cause != null) {
                log.atWarn().setCause(cause).log(message);
            } else {
                log.atWarn().log(message);
            }
        }
    }
}
