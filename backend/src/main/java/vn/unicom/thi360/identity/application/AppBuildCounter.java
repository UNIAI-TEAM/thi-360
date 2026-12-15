package vn.unicom.thi360.identity.application;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.shared.appversion.AppBuild;

@Service
public class AppBuildCounter {

    private static final Logger log = LoggerFactory.getLogger(AppBuildCounter.class);

    public static final String KEY_PREFIX = "thi360:app-build:";
    public static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final int RETENTION_DAYS = 90;
    public static final long RETENTION_SECONDS = Duration.ofDays(RETENTION_DAYS).toSeconds();
    public static final int MAX_BUILDS_PER_PLATFORM_PER_DAY = 200;
    public static final int QUEUE_CAPACITY = 1024;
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

        private static final DefaultRedisScript<String> RECORD_SCRIPT = createScript();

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
            String platformKey = platform.wireValue();
            String buildSegment = build.isPresent() ? Long.toString(build.getAsLong()) : "unknown";
            String targetHllKey = dayKey + ":" + platformKey + ":" + buildSegment;
            String unknownHllKey = dayKey + ":" + platformKey + ":unknown";

            redisTemplate.execute(
                    RECORD_SCRIPT,
                    List.of(dayKey, targetHllKey, unknownHllKey),
                    platformKey,
                    buildSegment,
                    userId.toString(),
                    Long.toString(ttlSeconds),
                    Integer.toString(MAX_BUILDS_PER_PLATFORM_PER_DAY));
        }

        private static DefaultRedisScript<String> createScript() {
            DefaultRedisScript<String> script = new DefaultRedisScript<>();
            script.setScriptText("""
                    local dayKey = KEYS[1]
                    local targetHllKey = KEYS[2]
                    local unknownHllKey = KEYS[3]
                    local platform = ARGV[1]
                    local build = ARGV[2]
                    local userId = ARGV[3]
                    local ttl = tonumber(ARGV[4])
                    local maxBuilds = tonumber(ARGV[5])

                    local member = platform .. ':' .. build
                    local hllKey = targetHllKey

                    if build ~= 'unknown' then
                      if redis.call('SISMEMBER', dayKey, member) == 0 then
                        local prefix = platform .. ':'
                        local unknownMember = prefix .. 'unknown'
                        local count = 0
                        local members = redis.call('SMEMBERS', dayKey)
                        for _, m in ipairs(members) do
                          if string.sub(m, 1, #prefix) == prefix and m ~= unknownMember then
                            count = count + 1
                          end
                        end
                        if count >= maxBuilds then
                          member = unknownMember
                          hllKey = unknownHllKey
                        end
                      end
                    end

                    redis.call('SADD', dayKey, member)
                    if redis.call('TTL', dayKey) < 0 then
                      redis.call('EXPIRE', dayKey, ttl)
                    end

                    redis.call('PFADD', hllKey, userId)
                    if redis.call('TTL', hllKey) < 0 then
                      redis.call('EXPIRE', hllKey, ttl)
                    end
                    return member
                    """);
            script.setResultType(String.class);
            return script;
        }
    }

    private final Store store;
    private final Clock clock;
    private final ExecutorService executor;
    private final boolean ownsExecutor;

    @Autowired
    public AppBuildCounter(Store store, Clock clock) {
        this(store, clock, createDefaultExecutor(), true);
    }

    public AppBuildCounter(Store store, Clock clock, ExecutorService executor) {
        this(store, clock, executor, false);
    }

    private AppBuildCounter(Store store, Clock clock, ExecutorService executor, boolean ownsExecutor) {
        this.store = Objects.requireNonNull(store, "store must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
        this.executor = Objects.requireNonNull(executor, "executor must not be null");
        this.ownsExecutor = ownsExecutor;
    }

    public void record(UUID userId, AppBuild appBuild) {
        if (userId == null) {
            return;
        }
        AppBuild effective = appBuild == null ? AppBuild.unknown() : appBuild;
        try {
            Instant now = Instant.now(clock);
            LocalDate day = now.atZone(VIETNAM_ZONE).toLocalDate();
            long ttlSeconds = computeTtlSeconds(day, now);
            executor.execute(() -> {
                try {
                    store.record(day, effective.platform(), effective.build(), userId, ttlSeconds);
                } catch (Throwable ex) {
                    log.atWarn()
                            .addKeyValue("event", "app_build_counter.record_failed")
                            .addKeyValue("platform", effective.platform().wireValue())
                            .addKeyValue("error", ex.getClass().getSimpleName())
                            .log("Failed to record app build count");
                }
            });
        } catch (RejectedExecutionException ex) {
            log.atWarn()
                    .addKeyValue("event", "app_build_counter.queue_full")
                    .addKeyValue("platform", effective.platform().wireValue())
                    .log("Dropped app build count because counter queue is full");
        } catch (RuntimeException ex) {
            log.atWarn()
                    .addKeyValue("event", "app_build_counter.schedule_failed")
                    .addKeyValue("platform", effective.platform().wireValue())
                    .addKeyValue("error", ex.getClass().getSimpleName())
                    .log("Failed to schedule app build count");
        }
    }

    @PreDestroy
    public void shutdown() {
        if (ownsExecutor) {
            executor.shutdownNow();
        }
    }

    static long computeTtlSeconds(LocalDate day, Instant now) {
        Instant expireAt = day.plusDays(RETENTION_DAYS).atStartOfDay(VIETNAM_ZONE).toInstant();
        long seconds = Duration.between(now, expireAt).getSeconds();
        return Math.max(1L, Math.min(RETENTION_SECONDS, seconds));
    }

    private static ExecutorService createDefaultExecutor() {
        AtomicInteger threadId = new AtomicInteger(1);
        ThreadFactory factory = runnable -> {
            Thread thread = new Thread(runnable, "app-build-counter-" + threadId.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                1,
                2,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                factory,
                new ThreadPoolExecutor.AbortPolicy());
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }
}
