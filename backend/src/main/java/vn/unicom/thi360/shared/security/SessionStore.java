package vn.unicom.thi360.shared.security;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.connection.ReturnType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

@Component
public class SessionStore {

    private static final String SESSION_KEY_PREFIX = "sess:";
    private static final String USER_SESSIONS_PREFIX = "user-sess:";
    private static final String USER_SESSION_SEQ_PREFIX = "user-sess-seq:";
    private static final String USER_REVOCATION_GEN_PREFIX = "user-rev-gen:";
    private static final String FIELD_USER_ID = "userId";
    private static final String FIELD_REALM = "realm";
    private static final String FIELD_CREATED_AT = "createdAt";
    private static final String FIELD_CHANNEL = "channel";
    private static final DefaultRedisScript<List> CREATE_SESSION_SCRIPT = createScript(
            """
            local sessKey = KEYS[1]
            local userSessKey = KEYS[2]
            local seqKey = KEYS[3]
            local genKey = KEYS[4]
            local sid = ARGV[1]
            local userId = ARGV[2]
            local realm = ARGV[3]
            local createdAt = ARGV[4]
            local ttlMs = tonumber(ARGV[5])
            local maxPerUser = tonumber(ARGV[6])
            local sessPrefix = ARGV[7]
            local expectedGen = tonumber(ARGV[8])
            local channel = ARGV[9]

            local currentGen = tonumber(redis.call('GET', genKey) or '0')
            if currentGen ~= expectedGen then
              return {0}
            end

            local seq = redis.call('INCR', seqKey)
            redis.call('PEXPIRE', seqKey, ttlMs)

            redis.call('HSET', sessKey, 'userId', userId, 'realm', realm, 'createdAt', createdAt, 'channel', channel)
            redis.call('PEXPIRE', sessKey, ttlMs)
            redis.call('ZADD', userSessKey, seq, sid)
            redis.call('PEXPIRE', userSessKey, ttlMs)

            local members = redis.call('ZRANGE', userSessKey, 0, -1)
            local liveCount = 0
            local live = {}
            for _, m in ipairs(members) do
              if redis.call('EXISTS', sessPrefix .. m) == 1 then
                liveCount = liveCount + 1
                live[liveCount] = m
              else
                redis.call('ZREM', userSessKey, m)
              end
            end

            local result = {1}
            if liveCount > maxPerUser then
              local excess = liveCount - maxPerUser
              for i = 1, excess do
                local oldSid = live[i]
                redis.call('ZREM', userSessKey, oldSid)
                redis.call('DEL', sessPrefix .. oldSid)
                table.insert(result, oldSid)
              end
            end
            return result
            """,
            List.class);

    private static final DefaultRedisScript<List> FIND_SESSION_SCRIPT = createScript(
            """
            local vals = redis.call('HMGET', KEYS[1], 'userId', 'realm', 'createdAt', 'channel')
            if not vals[1] or not vals[2] or not vals[3] then
              return {}
            end
            if not redis.call('ZSCORE', ARGV[2] .. vals[1], ARGV[1]) then
              return {}
            end
            return {vals[1], vals[2], vals[3], vals[4] or 'WEB'}
            """,
            List.class);
    private static final DefaultRedisScript<List> FIND_SESSION_WITH_AUTHZ_SCRIPT = createScript(
            """
            local vals = redis.call('HMGET', KEYS[1], 'userId', 'realm', 'createdAt', 'channel')
            if not vals[1] or not vals[2] or not vals[3] then
              return {}
            end
            if not redis.call('ZSCORE', ARGV[2] .. vals[1], ARGV[1]) then
              return {}
            end
            local authz = redis.call('GET', KEYS[2])
            return {vals[1], vals[2], vals[3], authz or '', vals[4] or 'WEB'}
            """,
            List.class);

    private static final DefaultRedisScript<Long> DELETE_SESSION_SCRIPT = createScript(
            """
            local userId = redis.call('HGET', KEYS[1], 'userId')
            redis.call('DEL', KEYS[1])
            if userId then
              redis.call('ZREM', ARGV[2] .. userId, ARGV[1])
              return 1
            end
            return 0
            """,
            Long.class);

    private static final DefaultRedisScript<Long> DELETE_SESSION_IF_OWNER_SCRIPT = createScript(
            """
            local userId = redis.call('HGET', KEYS[1], 'userId')
            local realm = redis.call('HGET', KEYS[1], 'realm')
            if userId == ARGV[2] and realm == ARGV[3] then
              redis.call('DEL', KEYS[1])
              redis.call('ZREM', KEYS[2], ARGV[1])
              return 1
            end
            return 0
            """,
            Long.class);

    private static final DefaultRedisScript<Long> DELETE_ALL_SESSIONS_SCRIPT = createScript(
            """
            local userSessKey = KEYS[1]
            local genKey = KEYS[2]
            local sessPrefix = ARGV[1]
            local ttlMs = tonumber(ARGV[2])

            redis.call('INCR', genKey)
            redis.call('PEXPIRE', genKey, ttlMs)

            local members = redis.call('ZRANGE', userSessKey, 0, -1)
            for _, sid in ipairs(members) do
              redis.call('DEL', sessPrefix .. sid)
            end
            redis.call('DEL', userSessKey)
            return #members
            """,
            Long.class);

    private static final DefaultRedisScript<Long> CONFIRM_SESSION_ACTIVE_SCRIPT = createScript(
            """
            local sessKey = KEYS[1]
            local userSessKey = KEYS[2]
            local genKey = KEYS[3]
            local sid = ARGV[1]
            local expectedUserId = ARGV[2]
            local expectedRealm = ARGV[3]
            local expectedGen = tonumber(ARGV[4])

            local userId = redis.call('HGET', sessKey, 'userId')
            local realm = redis.call('HGET', sessKey, 'realm')
            if userId ~= expectedUserId or realm ~= expectedRealm then
              return 0
            end
            if not redis.call('ZSCORE', userSessKey, sid) then
              return 0
            end
            local currentGen = tonumber(redis.call('GET', genKey) or '0')
            if currentGen ~= expectedGen then
              return 0
            end
            return 1
            """,
            Long.class);

    private static final DefaultRedisScript<Long> ROTATE_SESSION_SCRIPT = createScript(
            """
            local oldSessKey = KEYS[1]
            local newSessKey = KEYS[2]
            local userSessKey = KEYS[3]
            local seqKey = KEYS[4]
            local genKey = KEYS[5]
            local oldSid = ARGV[1]
            local newSid = ARGV[2]
            local expectedUserId = ARGV[3]
            local expectedRealm = ARGV[4]
            local createdAt = ARGV[5]
            local ttlMs = tonumber(ARGV[6])
            local maxPerUser = tonumber(ARGV[7])
            local sessPrefix = ARGV[8]
            local expectedGen = tonumber(ARGV[9])

            local oldVals = redis.call('HMGET', oldSessKey, 'userId', 'realm', 'createdAt', 'channel')
            local userId = oldVals[1]
            local realm = oldVals[2]
            if userId ~= expectedUserId or realm ~= expectedRealm then
              return 0
            end
            if not redis.call('ZSCORE', userSessKey, oldSid) then
              return 0
            end
            local currentGen = tonumber(redis.call('GET', genKey) or '0')
            if currentGen ~= expectedGen then
              return 0
            end
            local remainingTtlMs = redis.call('PTTL', oldSessKey)
            if remainingTtlMs == -2 or remainingTtlMs == 0 then
              return 0
            end
            local effectiveTtlMs = (remainingTtlMs > 0 and remainingTtlMs < ttlMs) and remainingTtlMs or ttlMs
            local preservedCreatedAt = oldVals[3] or createdAt
            local preservedChannel = oldVals[4] or 'WEB'
            redis.call('DEL', oldSessKey)
            redis.call('ZREM', userSessKey, oldSid)

            local seq = redis.call('INCR', seqKey)
            redis.call('PEXPIRE', seqKey, ttlMs)

            redis.call('HSET', newSessKey, 'userId', expectedUserId, 'realm', expectedRealm,
                'createdAt', preservedCreatedAt, 'channel', preservedChannel)
            redis.call('PEXPIRE', newSessKey, effectiveTtlMs)

            redis.call('ZADD', userSessKey, seq, newSid)
            redis.call('PEXPIRE', userSessKey, ttlMs)

            local members = redis.call('ZRANGE', userSessKey, 0, -1)
            local liveCount = 0
            local live = {}
            for _, m in ipairs(members) do
              if redis.call('EXISTS', sessPrefix .. m) == 1 then
                liveCount = liveCount + 1
                live[liveCount] = m
              else
                redis.call('ZREM', userSessKey, m)
              end
            end
            if liveCount > maxPerUser then
              local excess = liveCount - maxPerUser
              for i = 1, excess do
                local evictSid = live[i]
                redis.call('ZREM', userSessKey, evictSid)
                redis.call('DEL', sessPrefix .. evictSid)
              end
            end
            return 1
            """,
            Long.class);

    private final StringRedisTemplate redisTemplate;
    private final SecurityProperties securityProperties;
    private final Clock clock;

    public SessionStore(
            StringRedisTemplate redisTemplate,
            SecurityProperties securityProperties,
            Clock clock) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        this.securityProperties = Objects.requireNonNull(securityProperties, "securityProperties must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public long currentRevocationGeneration(UUID userId) {
        if (userId == null) {
            return 0L;
        }
        String raw = redisTemplate.opsForValue().get(userRevocationGenKey(userId));
        if (raw == null || raw.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    public List<String> createSession(String sessionId, UUID userId, Realm realm) {
        return createSession(sessionId, userId, realm, LoginChannel.WEB);
    }

    public List<String> createSession(String sessionId, UUID userId, Realm realm, LoginChannel channel) {
        long gen = currentRevocationGeneration(Objects.requireNonNull(userId, "userId must not be null"));
        return createSessionIfNotRevoked(sessionId, userId, realm, gen, channel).evictedSessionIds();
    }

    public SessionCreateResult createSessionIfNotRevoked(String sessionId, UUID userId, Realm realm,
            long expectedGeneration, LoginChannel channel) {
        Objects.requireNonNull(sessionId, "sessionId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        Objects.requireNonNull(realm, "realm must not be null");
        Objects.requireNonNull(channel, "channel must not be null");

        long ttlMs = Math.max(1L, securityProperties.session().ttl().toMillis());
        int maxPerUser = Math.max(1, securityProperties.session().maxPerUser());
        Instant now = Instant.now(clock);

        List<?> rawResult = redisTemplate.execute(
                CREATE_SESSION_SCRIPT,
                List.of(
                        sessionKey(sessionId),
                        userSessionsKey(userId),
                        userSessionSeqKey(userId),
                        userRevocationGenKey(userId)),
                sessionId,
                userId.toString(),
                realm.name(),
                Long.toString(now.toEpochMilli()),
                Long.toString(ttlMs),
                Integer.toString(maxPerUser),
                SESSION_KEY_PREFIX,
                Long.toString(expectedGeneration),
                channel.name());

        if (rawResult == null || rawResult.isEmpty()) {
            return new SessionCreateResult(false, List.of());
        }
        long acceptedFlag = Long.parseLong(String.valueOf(rawResult.get(0)));
        if (acceptedFlag <= 0L) {
            return new SessionCreateResult(false, List.of());
        }
        if (rawResult.size() == 1) {
            return new SessionCreateResult(true, List.of());
        }
        List<String> evicted = new ArrayList<>(rawResult.size() - 1);
        for (int i = 1; i < rawResult.size(); i++) {
            Object item = rawResult.get(i);
            if (item != null) {
                evicted.add(String.valueOf(item));
            }
        }
        return new SessionCreateResult(true, List.copyOf(evicted));
    }

    public Optional<SessionData> findSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        List<?> values = redisTemplate.execute(
                FIND_SESSION_SCRIPT,
                List.of(sessionKey(sessionId)),
                sessionId,
                USER_SESSIONS_PREFIX);
        return parseSessionValues(sessionId, values);
    }

    public Optional<SessionWithAuthz> findSessionWithAuthz(String sessionId, String authzKey) {
        if (sessionId == null || sessionId.isBlank()) {
            return Optional.empty();
        }
        if (authzKey == null || authzKey.isBlank()) {
            return findSession(sessionId).map(session -> new SessionWithAuthz(session, null));
        }
        List<?> values = redisTemplate.execute(
                FIND_SESSION_WITH_AUTHZ_SCRIPT,
                List.of(sessionKey(sessionId), authzKey),
                sessionId,
                USER_SESSIONS_PREFIX);
        if (values == null || values.size() < 4
                || values.get(0) == null || values.get(1) == null || values.get(2) == null) {
            return Optional.empty();
        }
        try {
            LoginChannel channel = values.size() >= 5 ? parseChannel(values.get(4)) : LoginChannel.WEB;
            SessionData session = new SessionData(
                    sessionId,
                    UUID.fromString(String.valueOf(values.get(0))),
                    Realm.valueOf(String.valueOf(values.get(1))),
                    Instant.ofEpochMilli(Long.parseLong(String.valueOf(values.get(2)))),
                    channel);
            Object rawAuthzObj = values.get(3);
            String rawAuthz = rawAuthzObj == null ? null : String.valueOf(rawAuthzObj);
            if (rawAuthz != null && rawAuthz.isBlank()) {
                rawAuthz = null;
            }
            return Optional.of(new SessionWithAuthz(session, rawAuthz));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static LoginChannel parseChannel(Object raw) {
        if (raw == null) {
            return LoginChannel.WEB;
        }
        String text = String.valueOf(raw).trim();
        return text.isEmpty() ? LoginChannel.WEB : LoginChannel.valueOf(text);
    }

    public boolean exists(String sessionId) {
        return findSession(sessionId).isPresent();
    }

    public boolean existsForUser(String sessionId, UUID userId, Realm realm) {
        if (sessionId == null || sessionId.isBlank() || userId == null || realm == null) {
            return false;
        }
        return findSession(sessionId)
                .filter(data -> userId.equals(data.userId()) && realm == data.realm())
                .isPresent();
    }

    public Set<SessionRef> liveSessions(Collection<SessionRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return Set.of();
        }
        List<SessionRef> distinct = new ArrayList<>();
        Set<SessionRef> seen = new LinkedHashSet<>();
        for (SessionRef ref : refs) {
            if (ref != null && ref.sessionId() != null && !ref.sessionId().isBlank() && seen.add(ref)) {
                distinct.add(ref);
            }
        }
        if (distinct.isEmpty()) {
            return Set.of();
        }
        byte[] scriptBytes = FIND_SESSION_SCRIPT.getScriptAsString().getBytes(StandardCharsets.UTF_8);
        byte[] userSessionsPrefixBytes = USER_SESSIONS_PREFIX.getBytes(StandardCharsets.UTF_8);
        List<Object> rawResults = redisTemplate.executePipelined((RedisCallback<Object>) connection -> {
            for (SessionRef ref : distinct) {
                connection.scriptingCommands().eval(
                        scriptBytes,
                        ReturnType.MULTI,
                        1,
                        sessionKey(ref.sessionId()).getBytes(StandardCharsets.UTF_8),
                        ref.sessionId().getBytes(StandardCharsets.UTF_8),
                        userSessionsPrefixBytes);
            }
            return null;
        });
        if (rawResults == null || rawResults.isEmpty()) {
            return Set.of();
        }
        Set<SessionRef> live = new LinkedHashSet<>();
        int count = Math.min(distinct.size(), rawResults.size());
        for (int i = 0; i < count; i++) {
            SessionRef ref = distinct.get(i);
            Object item = rawResults.get(i);
            if (item instanceof List<?> values) {
                parseSessionValues(ref.sessionId(), values)
                        .filter(data -> ref.userId().equals(data.userId()) && ref.realm() == data.realm())
                        .ifPresent(data -> live.add(ref));
            }
        }
        return Set.copyOf(live);
    }

    private static Optional<SessionData> parseSessionValues(String sessionId, List<?> values) {
        if (values == null || values.size() < 3
                || values.get(0) == null || values.get(1) == null || values.get(2) == null) {
            return Optional.empty();
        }
        try {
            String userIdRaw = asUtf8String(values.get(0));
            String realmRaw = asUtf8String(values.get(1));
            String createdAtRaw = asUtf8String(values.get(2));
            if (userIdRaw == null || realmRaw == null || createdAtRaw == null) {
                return Optional.empty();
            }
            LoginChannel channel = values.size() >= 4 ? parseChannel(asUtf8String(values.get(3))) : LoginChannel.WEB;
            return Optional.of(new SessionData(
                    sessionId,
                    UUID.fromString(userIdRaw),
                    Realm.valueOf(realmRaw),
                    Instant.ofEpochMilli(Long.parseLong(createdAtRaw)),
                    channel));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    private static String asUtf8String(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] bytes) {
            return new String(bytes, StandardCharsets.UTF_8);
        }
        return String.valueOf(value);
    }

    public void deleteSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        redisTemplate.execute(
                DELETE_SESSION_SCRIPT,
                List.of(sessionKey(sessionId)),
                sessionId,
                USER_SESSIONS_PREFIX);
    }

    public boolean deleteSessionIfOwner(String sessionId, UUID expectedUserId, Realm expectedRealm) {
        if (sessionId == null || sessionId.isBlank() || expectedUserId == null || expectedRealm == null) {
            return false;
        }
        Long deleted = redisTemplate.execute(
                DELETE_SESSION_IF_OWNER_SCRIPT,
                List.of(sessionKey(sessionId), userSessionsKey(expectedUserId)),
                sessionId,
                expectedUserId.toString(),
                expectedRealm.name());
        return deleted != null && deleted > 0L;
    }

    private boolean rotateSession(String oldSid, String newSid, UUID userId, Realm realm,
            long expectedGeneration) {
        if (oldSid == null || oldSid.isBlank() || newSid == null || newSid.isBlank()
                || userId == null || realm == null) {
            return false;
        }
        long ttlMs = Math.max(1L, securityProperties.session().ttl().toMillis());
        int maxPerUser = Math.max(1, securityProperties.session().maxPerUser());
        Instant now = Instant.now(clock);
        Long rotated = redisTemplate.execute(
                ROTATE_SESSION_SCRIPT,
                List.of(
                        sessionKey(oldSid),
                        sessionKey(newSid),
                        userSessionsKey(userId),
                        userSessionSeqKey(userId),
                        userRevocationGenKey(userId)),
                oldSid,
                newSid,
                userId.toString(),
                realm.name(),
                Long.toString(now.toEpochMilli()),
                Long.toString(ttlMs),
                Integer.toString(maxPerUser),
                SESSION_KEY_PREFIX,
                Long.toString(expectedGeneration));
        return rotated != null && rotated > 0L;
    }

    public boolean refreshSession(SessionData session, String newSid, long generation) {
        if (!session.sessionId().equals(newSid)) {
            return rotateSession(session.sessionId(), newSid, session.userId(), session.realm(), generation);
        }
        return confirmActive(session.sessionId(), session.userId(), session.realm(), generation);
    }

    private boolean confirmActive(String sessionId, UUID expectedUserId, Realm expectedRealm, long expectedGeneration) {
        if (sessionId == null || sessionId.isBlank()
                || expectedUserId == null || expectedRealm == null) {
            return false;
        }
        Long active = redisTemplate.execute(
                CONFIRM_SESSION_ACTIVE_SCRIPT,
                List.of(sessionKey(sessionId), userSessionsKey(expectedUserId), userRevocationGenKey(expectedUserId)),
                sessionId, expectedUserId.toString(), expectedRealm.name(), Long.toString(expectedGeneration));
        return active != null && active > 0L;
    }

    public void deleteAllSessions(UUID userId) {
        if (userId == null) {
            return;
        }
        long ttlMs = Math.max(1L, securityProperties.session().ttl().toMillis());
        redisTemplate.execute(
                DELETE_ALL_SESSIONS_SCRIPT,
                List.of(userSessionsKey(userId), userRevocationGenKey(userId)),
                SESSION_KEY_PREFIX,
                Long.toString(ttlMs));
    }

    private static <T> DefaultRedisScript<T> createScript(String lua, Class<T> resultType) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setScriptText(lua);
        script.setResultType(resultType);
        return script;
    }

    private static String sessionKey(String sessionId) {
        return SESSION_KEY_PREFIX + sessionId;
    }

    private static String userSessionsKey(UUID userId) {
        return USER_SESSIONS_PREFIX + userId;
    }

    private static String userSessionSeqKey(UUID userId) {
        return USER_SESSION_SEQ_PREFIX + userId;
    }
    private static String userRevocationGenKey(UUID userId) {
        return USER_REVOCATION_GEN_PREFIX + userId;
    }

    public record SessionRef(
            String sessionId,
            UUID userId,
            Realm realm
    ) {
        public SessionRef {
            Objects.requireNonNull(userId, "userId must not be null");
            Objects.requireNonNull(realm, "realm must not be null");
        }
    }

    public record SessionCreateResult(
            boolean accepted,
            List<String> evictedSessionIds
    ) {
    }

    public record SessionData(
            String sessionId,
            UUID userId,
            Realm realm,
            Instant createdAt,
            LoginChannel channel
    ) {
    }

    public record SessionWithAuthz(
            SessionData session,
            String rawAuthzSnapshot
    ) {
    }
}
