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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.application.AppBuildCounter;
import vn.unicom.thi360.shared.appversion.AppBuild;

class AppBuildStatsScriptIT extends AbstractIntegrationTest {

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
        touchedDays.clear();
    }

    @Test
    void computesDistinctTotalsUnknownUnionSelectedBuildsAndMissingDays() throws Exception {
        LocalDate d1 = LocalDate.of(2031, 6, 1);
        LocalDate d2 = LocalDate.of(2031, 6, 2); // intentionally no data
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

        // Day 1: userTwoBuilds uses oldAndroid and newAndroid; userOldAndUnknown uses oldIos
        record(d1, AppBuild.Platform.ANDROID, OptionalLong.of(oldAndroid), userTwoBuilds);
        record(d1, AppBuild.Platform.ANDROID, OptionalLong.of(newAndroid), userTwoBuilds);
        record(d1, AppBuild.Platform.IOS, OptionalLong.of(oldIos), userOldAndUnknown);

        // Day 3: userOldAndUnknown also hits unknown; userUnknownOnly hits android:unknown & unknown:unknown
        // userNewIosOnly uses max64Ios; userMax64Build also uses max64Ios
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

        // 5 distinct users across all builds + unknown (userTwoBuilds & userOldAndUnknown deduplicated)
        assertThat(stats.path("totalDistinct").asLong()).isEqualTo(5L);
        // unknown group: userOldAndUnknown + userUnknownOnly = 2 (deduplicated across android:unknown & unknown:unknown)
        assertThat(stats.path("unknownDistinct").asLong()).isEqualTo(2L);
        // selected (oldAndroid, oldIos) union unknown: userTwoBuilds, userOldAndUnknown, userUnknownOnly = 3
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
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> runStatsScript("2031-02-30", "2031-03-01"))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> runStatsScript("2031-06-10", "2031-06-10", "web:123"))
                .isInstanceOf(RuntimeException.class);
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
