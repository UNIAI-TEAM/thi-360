package vn.unicom.thi360.realtime.bus;

import java.util.List;
import java.util.Objects;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.spi.Signal;

@Component
public class RedisSignalTransport implements SignalTransport {

    private final StringRedisTemplate redisTemplate;
    private final SignalCodec codec;

    public RedisSignalTransport(StringRedisTemplate redisTemplate, SignalCodec codec) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.codec = Objects.requireNonNull(codec, "codec must not be null");
    }

    @Override
    public void publishSignals(List<Signal> signals) {
        for (Signal signal : signals) {
            redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, codec.encodeSignal(signal));
        }
    }

    @Override
    public void publishResync() {
        redisTemplate.convertAndSend(SignalBus.SIGNAL_CHANNEL, codec.encodeResync());
    }
}
