package vn.unicom.thi360.realtime.bus;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class SlotStore {

    private final StringRedisTemplate redisTemplate;
    private final RealtimeProperties properties;
    private final Clock clock;

    public SlotStore(StringRedisTemplate redisTemplate, RealtimeProperties properties, Clock clock) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public List<String> acquire(Realm realm, UUID accountId, String channelId, Instant closeAt) {
        return List.of();
    }

    public boolean isMember(Realm realm, UUID accountId, String channelId) {
        return false;
    }

    public void release(Realm realm, UUID accountId, String channelId) {
    }
}
