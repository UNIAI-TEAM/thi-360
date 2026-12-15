package vn.unicom.thi360.identity.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.shared.appversion.AppBuild;

@Service
public class AppBuildCounter {

    public static final String KEY_PREFIX = "thi360:app-build:";
    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final int RETENTION_DAYS = 90;
    public static final long RETENTION_SECONDS = Duration.ofDays(RETENTION_DAYS).toSeconds();
    public static final int MAX_BUILDS_PER_PLATFORM_PER_DAY = 200;
    static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ISO_LOCAL_DATE;

    public interface Store {
        void record(
                LocalDate day,
                AppBuild.Platform platform,
                OptionalLong build,
                UUID userId,
                long ttlSeconds);
    }

    @Component
    public static class RedisStore implements Store {

        private final StringRedisTemplate redisTemplate;

        public RedisStore(StringRedisTemplate redisTemplate) {
            this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
        }

        @Override
        public void record(
                LocalDate day,
                AppBuild.Platform platform,
                OptionalLong build,
                UUID userId,
                long ttlSeconds) {
            String dayStr = DAY_FORMAT.format(day);
            String dayKey = KEY_PREFIX + dayStr;
            String buildSegment = build.isPresent() ? Long.toString(build.getAsLong()) : "unknown";
            String member = platform.wireValue() + ":" + buildSegment;
            String hllKey = dayKey + ":" + member;
            Duration ttl = Duration.ofSeconds(ttlSeconds);
            redisTemplate.opsForSet().add(dayKey, member);
            redisTemplate.expire(dayKey, ttl);
            redisTemplate.opsForHyperLogLog().add(hllKey, userId.toString());
            redisTemplate.expire(hllKey, ttl);
        }
    }

    private final Store store;
    private final Clock clock;

    @Autowired
    public AppBuildCounter(Store store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public void record(UUID userId, AppBuild appBuild) {
        if (userId == null) {
            return;
        }
        AppBuild effective = appBuild == null ? AppBuild.unknown() : appBuild;
        Instant now = Instant.now(clock);
        LocalDate day = now.atZone(VIETNAM_ZONE).toLocalDate();
        store.record(day, effective.platform(), effective.build(), userId, RETENTION_SECONDS);
    }
}
