package vn.unicom.thi360.attempt.application;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.connection.StringRedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/** Redis set per part under {@code attempt:{attemptId}:part:{partId}:assets}. */
@Component
public class AttemptAssetSetRedisStore implements AttemptAssetSetStore {

    // One script so a reader never sees members without the expiry or a half-written set.
    private static final DefaultRedisScript<Long> ADD_WITH_TTL =
            new DefaultRedisScript<>(
                    """
                    redis.call('SADD', KEYS[1], unpack(ARGV, 2))
                    redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1]))
                    return 1
                    """,
                    Long.class);

    private final StringRedisTemplate redis;

    public AttemptAssetSetRedisStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public static String key(UUID attemptId, UUID partId) {
        return "attempt:" + attemptId + ":part:" + partId + ":assets";
    }

    @Override
    public Map<UUID, Set<String>> read(UUID attemptId, List<UUID> partIds) {
        List<Object> replies =
                redis.executePipelined(
                        (RedisCallback<Object>)
                                connection -> {
                                    StringRedisConnection strings = (StringRedisConnection) connection;
                                    for (UUID partId : partIds) {
                                        strings.sMembers(key(attemptId, partId));
                                    }
                                    return null;
                                });
        Map<UUID, Set<String>> found = new HashMap<>();
        for (int i = 0; i < partIds.size(); i++) {
            @SuppressWarnings("unchecked")
            Set<String> members = (Set<String>) replies.get(i);
            if (members != null && !members.isEmpty()) {
                found.put(partIds.get(i), members);
            }
        }
        return found;
    }

    @Override
    public void write(UUID attemptId, UUID partId, Set<String> members, Duration ttl) {
        List<String> args = new ArrayList<>(members.size() + 1);
        args.add(Long.toString(ttl.toMillis()));
        args.addAll(members);
        redis.execute(ADD_WITH_TTL, List.of(key(attemptId, partId)), args.toArray());
    }
}
