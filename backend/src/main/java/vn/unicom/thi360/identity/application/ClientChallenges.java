package vn.unicom.thi360.identity.application;

import java.time.Duration;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Nonces are handed to an authenticated issuer adapter; this service has no public HTTP endpoint. */
@Component
public final class ClientChallenges {
    private static final String PREFIX = "ops-client-nonce:";
    private final StringRedisTemplate redis;

    public ClientChallenges(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public UUID issue() {
        UUID nonce = UUID.randomUUID();
        redis.opsForValue().set(PREFIX + nonce, "1", Duration.ofMinutes(1));
        return nonce;
    }

    boolean consume(UUID nonce) {
        return "1".equals(redis.opsForValue().getAndDelete(PREFIX + nonce));
    }
}
