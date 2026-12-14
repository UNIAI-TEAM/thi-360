package vn.unicom.thi360.realtime.bus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.realtime.RealtimeProperties;
import vn.unicom.thi360.shared.security.Realm;

@Component
public class SlotStore {

    private static final String SLOTS_PREFIX = "thi360:rt:slots:";
    private static final String SEQ_PREFIX = "thi360:rt:slot-seq:";
    private static final String EXP_PREFIX = "thi360:rt:slot-exp:";

    private static final DefaultRedisScript<List> ACQUIRE_SCRIPT = createScript(
            """
            local slotsKey = KEYS[1]
            local seqKey = KEYS[2]
            local expKey = KEYS[3]
            local channelId = ARGV[1]
            local lifetimeMs = tonumber(ARGV[2])
            local maxSlots = tonumber(ARGV[3])
            local keyTtlMs = tonumber(ARGV[4])

            local t = redis.call('TIME')
            local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)

            local existing = redis.call('ZRANGE', slotsKey, 0, -1)
            for _, m in ipairs(existing) do
              local expStr = redis.call('HGET', expKey, m)
              local expMs = expStr and tonumber(expStr) or 0
              if expMs <= nowMs then
                redis.call('ZREM', slotsKey, m)
                redis.call('HDEL', expKey, m)
              end
            end

            local hashKeys = redis.call('HKEYS', expKey)
            for _, hk in ipairs(hashKeys) do
              if not redis.call('ZSCORE', slotsKey, hk) then
                redis.call('HDEL', expKey, hk)
              end
            end

            local seq = redis.call('INCR', seqKey)
            local newExpMs = nowMs + lifetimeMs
            redis.call('ZADD', slotsKey, seq, channelId)
            redis.call('HSET', expKey, channelId, tostring(newExpMs))

            local evicted = {}
            local members = redis.call('ZRANGE', slotsKey, 0, -1)
            local excess = #members - maxSlots
            if excess > 0 then
              for _, m in ipairs(members) do
                if excess <= 0 then
                  break
                end
                if m ~= channelId then
                  redis.call('ZREM', slotsKey, m)
                  redis.call('HDEL', expKey, m)
                  table.insert(evicted, m)
                  excess = excess - 1
                end
              end
            end

            redis.call('PEXPIRE', slotsKey, keyTtlMs)
            redis.call('PEXPIRE', expKey, keyTtlMs)
            redis.call('PEXPIRE', seqKey, keyTtlMs)

            return evicted
            """,
            List.class);

    private static final DefaultRedisScript<Long> IS_MEMBER_SCRIPT = createScript(
            """
            local slotsKey = KEYS[1]
            local expKey = KEYS[2]
            local channelId = ARGV[1]

            if not redis.call('ZSCORE', slotsKey, channelId) then
              return 0
            end
            local expStr = redis.call('HGET', expKey, channelId)
            if not expStr then
              return 0
            end
            local t = redis.call('TIME')
            local nowMs = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
            return tonumber(expStr) > nowMs and 1 or 0
            """,
            Long.class);

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = createScript(
            """
            local removed = redis.call('ZREM', KEYS[1], ARGV[1])
            redis.call('HDEL', KEYS[2], ARGV[1])
            return removed
            """,
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final RealtimeProperties properties;
    private final Clock clock;

    public SlotStore(StringRedisTemplate redisTemplate, RealtimeProperties properties, Clock clock) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public List<String> acquire(Realm realm, UUID accountId, String channelId, Instant closeAt) {
        Objects.requireNonNull(realm, "realm must not be null");
        Objects.requireNonNull(accountId, "accountId must not be null");
        Objects.requireNonNull(channelId, "channelId must not be null");
        Objects.requireNonNull(closeAt, "closeAt must not be null");

        long lifetimeMs = Duration.between(clock.instant(), closeAt).toMillis();
        long keyTtlMs = Math.max(1L, properties.maxAge().plusMinutes(1).toMillis());
        int maxSlots = Math.max(1, properties.slotsPerAccount());

        List<?> raw = redisTemplate.execute(
                ACQUIRE_SCRIPT,
                List.of(slotsKey(realm, accountId), seqKey(realm, accountId), expKey(realm, accountId)),
                channelId,
                Long.toString(lifetimeMs),
                Integer.toString(maxSlots),
                Long.toString(keyTtlMs));
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> evicted = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item != null) {
                evicted.add(String.valueOf(item));
            }
        }
        return List.copyOf(evicted);
    }

    public boolean isMember(Realm realm, UUID accountId, String channelId) {
        if (realm == null || accountId == null || channelId == null || channelId.isBlank()) {
            return false;
        }
        Long present = redisTemplate.execute(
                IS_MEMBER_SCRIPT,
                List.of(slotsKey(realm, accountId), expKey(realm, accountId)),
                channelId);
        return present != null && present > 0L;
    }

    public void release(Realm realm, UUID accountId, String channelId) {
        if (realm == null || accountId == null || channelId == null || channelId.isBlank()) {
            return;
        }
        redisTemplate.execute(
                RELEASE_SCRIPT,
                List.of(slotsKey(realm, accountId), expKey(realm, accountId)),
                channelId);
    }

    public static String slotsKey(Realm realm, UUID accountId) {
        return SLOTS_PREFIX + realm.name() + ":" + accountId;
    }

    public static String seqKey(Realm realm, UUID accountId) {
        return SEQ_PREFIX + realm.name() + ":" + accountId;
    }

    public static String expKey(Realm realm, UUID accountId) {
        return EXP_PREFIX + realm.name() + ":" + accountId;
    }

    private static <T> DefaultRedisScript<T> createScript(String lua, Class<T> resultType) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptText(lua);
        script.setResultType(resultType);
        return script;
    }
}
