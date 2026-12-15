package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.AppBuildCounter;
import vn.unicom.thi360.shared.appversion.AppBuild;

class AppBuildStatsScriptIT extends AbstractIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(AppBuildStatsScriptIT.class);

    @Autowired
    private StringRedisTemplate redisTemplate;

    @Autowired
    private AppBuildCounter.Store appBuildStore;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<String> touchedDays = new ArrayList<>();

    @AfterEach
    void cleanupKeys() {
        for (String day : touchedDays) {
            Set<String> keys = redisTemplate.keys(AppBuildCounter.KEY_PREFIX + day + "*");
            if (keys != null && !keys.isEmpty()) {
                redisTemplate.delete(keys);
            }
        }
        Set<String> tmpKeys = redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*");
        if (tmpKeys != null && !tmpKeys.isEmpty()) {
            redisTemplate.delete(tmpKeys);
        }
        touchedDays.clear();
    }

    @Test
    void computesDistinctTotalsUnknownUnionSelectedBuildsAndMissingDays() throws Exception {
        LocalDate d1 = LocalDate.of(2031, 6, 1);
        LocalDate d3 = LocalDate.of(2031, 6, 3);
        touchedDays.addAll(List.of("2031-06-01", "2031-06-02", "2031-06-03"));

        UUID userTwoBuilds = UUID.randomUUID();
        UUID userOldAndUnknown = UUID.randomUUID();
        UUID userNewIosOnly = UUID.randomUUID();
        UUID userUnknownOnly = UUID.randomUUID();
        UUID userMax64Build = UUID.randomUUID();

        long oldAndroid = 26121410L;
        long newAndroid = 26121501L;
        long oldIos = 202612141332L;
        long max64Ios = Long.MAX_VALUE;

        record(d1, AppBuild.Platform.ANDROID, OptionalLong.of(oldAndroid), userTwoBuilds);
        record(d1, AppBuild.Platform.ANDROID, OptionalLong.of(newAndroid), userTwoBuilds);
        record(d1, AppBuild.Platform.IOS, OptionalLong.of(oldIos), userOldAndUnknown);

        record(d3, AppBuild.Platform.UNKNOWN, OptionalLong.empty(), userOldAndUnknown);
        record(d3, AppBuild.Platform.ANDROID, OptionalLong.empty(), userUnknownOnly);
        record(d3, AppBuild.Platform.UNKNOWN, OptionalLong.empty(), userUnknownOnly);
        record(d3, AppBuild.Platform.IOS, OptionalLong.of(max64Ios), userNewIosOnly);
        record(d3, AppBuild.Platform.IOS, OptionalLong.of(max64Ios), userMax64Build);

        JsonNode stats = runStatsScript("2031-06-01", "2031-06-03", "ANDROID:" + oldAndroid, "ios:" + oldIos);

        assertThat(stats.path("fromDate").asText()).isEqualTo("2031-06-01");
        assertThat(stats.path("toDate").asText()).isEqualTo("2031-06-03");
        assertThat(stats.path("requestedDays").asInt()).isEqualTo(3);
        assertThat(stats.path("daysWithData").asInt()).isEqualTo(2);

        assertThat(stats.path("totalDistinct").asLong()).isEqualTo(5L);
        assertThat(stats.path("unknownDistinct").asLong()).isEqualTo(2L);
        assertThat(stats.path("selectedWithUnknownDistinct").asLong()).isEqualTo(3L);
        assertThat(stats.path("selectedBuilds"))
                .extracting(JsonNode::asText)
                .containsExactly("ANDROID:" + oldAndroid, "IOS:" + oldIos);

        JsonNode builds = stats.path("builds");
        assertThat(builds).hasSize(4);
        assertThat(findBuildCount(builds, "ANDROID", oldAndroid)).isEqualTo(1L);
        assertThat(findBuildCount(builds, "ANDROID", newAndroid)).isEqualTo(1L);
        assertThat(findBuildCount(builds, "IOS", oldIos)).isEqualTo(1L);
        assertThat(findBuildCount(builds, "IOS", max64Ios)).isEqualTo(2L);
    }

    @Test
    void returnsZerosForRangeWithNoDataAndRejectsInvalidArguments() throws Exception {
        JsonNode empty = runStatsScript("2031-06-10", "2031-06-12");
        assertThat(empty.path("requestedDays").asInt()).isEqualTo(3);
        assertThat(empty.path("daysWithData").asInt()).isZero();
        assertThat(empty.path("totalDistinct").asLong()).isZero();
        assertThat(empty.path("unknownDistinct").asLong()).isZero();
        assertThat(empty.path("selectedWithUnknownDistinct").asLong()).isZero();
        assertThat(empty.path("builds").isArray()).isTrue();
        assertThat(empty.path("builds")).isEmpty();
        assertThat(empty.path("selectedBuilds").isArray()).isTrue();
        assertThat(empty.path("selectedBuilds")).isEmpty();

        assertThatThrownBy(() -> runStatsScript("2031-06-15", "2031-06-10"))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("ERR fromDate must be <= toDate");
        assertThatThrownBy(() -> runStatsScript("2031-02-30", "2031-03-01"))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("ERR invalid date format, expected YYYY-MM-DD");
        assertThatThrownBy(() -> runStatsScript("2031-06-10", "2031-06-10", "web:123"))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("ERR invalid platform in build selector: web:123");
        assertThatThrownBy(() -> runStatsScript("2031-01-01", "2031-04-02"))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("ERR date range exceeds 90 days");
    }

    @Test
    void cleansUpTempKeyWhenPfmergeFailsMidUnion() {
        List<String> days = List.of(
                "2031-07-01", "2031-07-02", "2031-07-03", "2031-07-04", "2031-07-05", "2031-07-06");
        touchedDays.addAll(days);

        UUID userId = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            seedBuildsForDay(days.get(i), "android", 1, 200, userId.toString());
        }
        String corruptDayKey = AppBuildCounter.KEY_PREFIX + "2031-07-06";
        String corruptHllKey = corruptDayKey + ":android:9999";
        redisTemplate.opsForSet().add(corruptDayKey, "android:9999");
        redisTemplate.opsForValue().set(corruptHllKey, "not-a-valid-hll");

        assertThatThrownBy(() -> runStatsScript("2031-07-01", "2031-07-06"))
                .isInstanceOf(RuntimeException.class);

        Set<String> leftoverTmpKeys = redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*");
        assertThat(leftoverTmpKeys)
                .as("temporary union key must be deleted even when PFMERGE fails mid-union")
                .isEmpty();
    }

    @Test
    void computesUnionAcrossMoreThanThousandKeysWithoutLeavingTempKeys() throws Exception {
        List<String> days = List.of(
                "2031-07-10", "2031-07-11", "2031-07-12", "2031-07-13", "2031-07-14", "2031-07-15");
        touchedDays.addAll(days);

        String userKnownA = UUID.randomUUID().toString();
        String userKnownB = UUID.randomUUID().toString();
        String userSharedWithUnknown = UUID.randomUUID().toString();
        String userUnknownOnly = UUID.randomUUID().toString();

        for (int dayIdx = 0; dayIdx < days.size(); dayIdx++) {
            String day = days.get(dayIdx);
            String dayUser = (dayIdx % 3 == 0) ? userKnownA : (dayIdx % 3 == 1 ? userKnownB : userSharedWithUnknown);
            seedBuildsForDay(day, "android", 1, 180, dayUser);
            record(LocalDate.parse(day), AppBuild.Platform.UNKNOWN, OptionalLong.empty(), UUID.fromString(userSharedWithUnknown));
            record(LocalDate.parse(day), AppBuild.Platform.UNKNOWN, OptionalLong.empty(), UUID.fromString(userUnknownOnly));
        }

        JsonNode statsNoSelected = runStatsScript("2031-07-10", "2031-07-15");
        assertThat(statsNoSelected.path("requestedDays").asInt()).isEqualTo(6);
        assertThat(statsNoSelected.path("daysWithData").asInt()).isEqualTo(6);
        assertThat(statsNoSelected.path("totalDistinct").asLong()).isEqualTo(4L);
        assertThat(statsNoSelected.path("unknownDistinct").asLong()).isEqualTo(2L);
        assertThat(statsNoSelected.path("selectedWithUnknownDistinct").asLong()).isEqualTo(2L);
        assertThat(statsNoSelected.path("builds")).hasSize(180);
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();

        JsonNode statsSelected = runStatsScript("2031-07-10", "2031-07-15", "android:1", "android:180");
        assertThat(statsSelected.path("totalDistinct").asLong()).isEqualTo(4L);
        assertThat(statsSelected.path("unknownDistinct").asLong()).isEqualTo(2L);
        assertThat(statsSelected.path("selectedWithUnknownDistinct").asLong()).isEqualTo(4L);
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();
    }

    @Test
    void benchmarks30DaysBy400BuildsOnRedis7() throws Exception {
        LocalDate startShared = LocalDate.of(2031, 8, 1);
        List<String> sharedDays = new ArrayList<>();
        String userA = UUID.randomUUID().toString();
        String userB = UUID.randomUUID().toString();
        for (int i = 0; i < 30; i++) {
            String day = startShared.plusDays(i).toString();
            sharedDays.add(day);
            touchedDays.add(day);
            seedBuildsForDay(day, "android", 1, 200, userA);
            seedBuildsForDay(day, "ios", 1, 200, userB);
            record(startShared.plusDays(i), AppBuild.Platform.UNKNOWN, OptionalLong.empty(), UUID.fromString(userA));
        }

        long t0 = System.nanoTime();
        JsonNode sharedStats = runStatsScript(sharedDays.getFirst(), sharedDays.getLast());
        long sharedColdMs = (System.nanoTime() - t0) / 1_000_000L;

        long t1 = System.nanoTime();
        JsonNode sharedStatsWarm = runStatsScript(sharedDays.getFirst(), sharedDays.getLast(), "android:1", "ios:1");
        long sharedWarmSelectedMs = (System.nanoTime() - t1) / 1_000_000L;

        assertThat(sharedStats.path("daysWithData").asInt()).isEqualTo(30);
        assertThat(sharedStats.path("builds")).hasSize(400);
        assertThat(sharedStats.path("totalDistinct").asLong()).isEqualTo(2L);
        assertThat(sharedStatsWarm.path("selectedWithUnknownDistinct").asLong()).isEqualTo(2L);
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();

        for (int i = 1; i <= 3; i++) {
            String extraDay = startShared.minusDays(i).toString();
            touchedDays.add(extraDay);
            seedBuildsForDay(extraDay, "android", 1, 200, userA);
            seedBuildsForDay(extraDay, "ios", 1, 200, userB);
        }
        assertThatThrownBy(() -> runStatsScript(startShared.minusDays(3).toString(), sharedDays.getLast()))
                .isInstanceOf(RuntimeException.class)
                .hasStackTraceContaining("ERR total HLL keys exceed 13000; query a shorter date range");
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();

        LocalDate startSpam = LocalDate.of(2031, 9, 1);
        List<String> spamDays = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            String day = startSpam.plusDays(i).toString();
            spamDays.add(day);
            touchedDays.add(day);
            seedBuildsForDay(day, "android", i * 200 + 1, 200, userA);
            seedBuildsForDay(day, "ios", i * 200 + 1, 200, userB);
            record(startSpam.plusDays(i), AppBuild.Platform.UNKNOWN, OptionalLong.empty(), UUID.fromString(userA));
        }

        long t2 = System.nanoTime();
        JsonNode spamStats = runStatsScript(spamDays.getFirst(), spamDays.getLast());
        long spamColdMs = (System.nanoTime() - t2) / 1_000_000L;

        long t3 = System.nanoTime();
        runStatsScript(spamDays.getFirst(), spamDays.getLast(), "android:1", "ios:1");
        long spamWarmSelectedMs = (System.nanoTime() - t3) / 1_000_000L;

        assertThat(spamStats.path("daysWithData").asInt()).isEqualTo(30);
        assertThat(spamStats.path("builds")).hasSize(12000);
        assertThat(spamStats.path("totalDistinct").asLong()).isEqualTo(2L);
        assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();

        log.info(
                "R1-2 BENCHMARK SPARSE (30d x 400 builds = 12,030 HLL keys): shared400_cold={}ms, shared400_warm_selected={}ms, spam12000_cold={}ms, spam12000_warm_selected={}ms",
                sharedColdMs,
                sharedWarmSelectedMs,
                spamColdMs,
                spamWarmSelectedMs);

        cleanupKeys();

        String templateDenseKey = AppBuildCounter.KEY_PREFIX + "_bench_dense_template";
        seedDenseHllTemplate(templateDenseKey, 2500);
        Long templateBytes = redisTemplate.opsForValue().size(templateDenseKey);
        try {
            LocalDate startDense = LocalDate.of(2031, 10, 1);
            List<String> denseDays = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                String day = startDense.plusDays(i).toString();
                denseDays.add(day);
                touchedDays.add(day);
                seedDenseBuildsForDay(day, "android", 1, 200, templateDenseKey);
                seedDenseBuildsForDay(day, "ios", 1, 200, templateDenseKey);
                record(startDense.plusDays(i), AppBuild.Platform.UNKNOWN, OptionalLong.empty(), UUID.fromString(userA));
            }
            long t4 = System.nanoTime();
            JsonNode denseStats = runStatsScript(denseDays.getFirst(), denseDays.getLast());
            long dense400ColdMs = (System.nanoTime() - t4) / 1_000_000L;

            long t5 = System.nanoTime();
            runStatsScript(denseDays.getFirst(), denseDays.getLast(), "android:1", "ios:1");
            long dense400SelectedMs = (System.nanoTime() - t5) / 1_000_000L;

            assertThat(denseStats.path("daysWithData").asInt()).isEqualTo(30);
            assertThat(denseStats.path("builds")).hasSize(400);
            assertThat(denseStats.path("totalDistinct").asLong()).isGreaterThanOrEqualTo(2400L);
            assertThat(redisTemplate.keys(AppBuildCounter.KEY_PREFIX + "_tmp_stats*")).isEmpty();

            log.info(
                    "R1-2 BENCHMARK DENSE (30d x 400 dense HLL {}B = 12,030 keys): dense400_cold={}ms, dense400_warm_selected={}ms",
                    templateBytes,
                    dense400ColdMs,
                    dense400SelectedMs);
        } finally {
            redisTemplate.delete(templateDenseKey);
        }
    }

    private void seedDenseHllTemplate(String key, int distinctUsers) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptText("""
                local key = KEYS[1]
                local n = tonumber(ARGV[1])
                redis.call('DEL', key)
                for i = 1, n do
                  redis.call('PFADD', key, 'bench-user-' .. tostring(i))
                end
                return redis.call('PFCOUNT', key)
                """);
        script.setResultType(Long.class);
        redisTemplate.execute(script, List.of(key), Integer.toString(distinctUsers));
    }

    private void seedDenseBuildsForDay(String day, String platform, int startBuild, int count, String templateKey) {
        DefaultRedisScript<Long> seedScript = new DefaultRedisScript<>();
        seedScript.setScriptText("""
                local dayKey = KEYS[1]
                local templateKey = KEYS[2]
                local platform = ARGV[1]
                local startBuild = tonumber(ARGV[2])
                local count = tonumber(ARGV[3])
                local ttl = tonumber(ARGV[4])
                for i = 0, count - 1 do
                  local member = platform .. ':' .. tostring(startBuild + i)
                  local hllKey = dayKey .. ':' .. member
                  redis.call('SADD', dayKey, member)
                  redis.call('COPY', templateKey, hllKey, 'REPLACE')
                  redis.call('EXPIRE', hllKey, ttl)
                end
                redis.call('EXPIRE', dayKey, ttl)
                return count
                """);
        seedScript.setResultType(Long.class);
        redisTemplate.execute(
                seedScript,
                List.of(AppBuildCounter.KEY_PREFIX + day, templateKey),
                platform,
                Integer.toString(startBuild),
                Integer.toString(count),
                Long.toString(AppBuildCounter.RETENTION_SECONDS));
    }

    private void seedBuildsForDay(String day, String platform, int startBuild, int count, String userId) {
        DefaultRedisScript<Long> seedScript = new DefaultRedisScript<>();
        seedScript.setScriptText("""
                local dayKey = KEYS[1]
                local platform = ARGV[1]
                local startBuild = tonumber(ARGV[2])
                local count = tonumber(ARGV[3])
                local userId = ARGV[4]
                local ttl = tonumber(ARGV[5])
                for i = 0, count - 1 do
                  local member = platform .. ':' .. tostring(startBuild + i)
                  local hllKey = dayKey .. ':' .. member
                  redis.call('SADD', dayKey, member)
                  redis.call('PFADD', hllKey, userId)
                  redis.call('EXPIRE', hllKey, ttl)
                end
                redis.call('EXPIRE', dayKey, ttl)
                return count
                """);
        seedScript.setResultType(Long.class);
        redisTemplate.execute(
                seedScript,
                List.of(AppBuildCounter.KEY_PREFIX + day),
                platform,
                Integer.toString(startBuild),
                Integer.toString(count),
                userId,
                Long.toString(AppBuildCounter.RETENTION_SECONDS));
    }

    private void record(LocalDate day, AppBuild.Platform platform, OptionalLong build, UUID userId) {
        appBuildStore.record(day, platform, build, userId, AppBuildCounter.RETENTION_SECONDS);
    }

    private JsonNode runStatsScript(String... args) throws IOException {
        DefaultRedisScript<String> script = new DefaultRedisScript<>();
        script.setScriptText(loadRepoLuaScript());
        script.setResultType(String.class);
        String rawJson = redisTemplate.execute(script, List.of(), (Object[]) args);
        assertThat(rawJson).isNotBlank();
        return objectMapper.readTree(rawJson);
    }

    private static String loadRepoLuaScript() throws IOException {
        Path fromBackend = Path.of("..", "scripts", "app-build-stats.lua").normalize();
        if (Files.isRegularFile(fromBackend)) {
            return Files.readString(fromBackend, StandardCharsets.UTF_8);
        }
        Path fromRoot = Path.of("scripts", "app-build-stats.lua").normalize();
        if (Files.isRegularFile(fromRoot)) {
            return Files.readString(fromRoot, StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("Could not locate scripts/app-build-stats.lua");
    }

    private static long findBuildCount(JsonNode builds, String platform, long build) {
        for (JsonNode entry : builds) {
            if (platform.equals(entry.path("platform").asText())
                    && entry.path("build").asLong() == build) {
                return entry.path("distinctUsers").asLong();
            }
        }
        throw new AssertionError("Missing build entry " + platform + ":" + build + " in " + builds);
    }
}
