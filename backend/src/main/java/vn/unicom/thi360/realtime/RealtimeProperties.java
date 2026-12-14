package vn.unicom.thi360.realtime;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import vn.unicom.thi360.realtime.spi.Topic;

@ConfigurationProperties("thi360.realtime")
public record RealtimeProperties(
        Duration ping,
        Duration maxAge,
        int slotsPerAccount,
        Map<String, Duration> windows,
        int publishQueue,
        Duration writeStall,
        PerfMarks perfMarks) {

    public static final Duration DEFAULT_PING = Duration.ofSeconds(25);
    public static final Duration DEFAULT_MAX_AGE = Duration.ofMinutes(30);
    public static final int DEFAULT_SLOTS_PER_ACCOUNT = 10;
    public static final int DEFAULT_PUBLISH_QUEUE = 10_000;
    public static final Duration DEFAULT_WRITE_STALL = Duration.ofSeconds(5);
    public static final Duration DEFAULT_WINDOW = Duration.ofSeconds(1);

    private static final Map<String, Duration> DEFAULT_WINDOWS = Map.of(
            "default", DEFAULT_WINDOW,
            Topic.DESK_TICKETS.wireName(), Duration.ofSeconds(5),
            Topic.OPS_QUEUES.wireName(), Duration.ofSeconds(15),
            Topic.AUDIT_FEED.wireName(), Duration.ofSeconds(15));

    public RealtimeProperties {
        ping = (ping == null || ping.isZero() || ping.isNegative()) ? DEFAULT_PING : ping;
        maxAge = (maxAge == null || maxAge.isZero() || maxAge.isNegative()) ? DEFAULT_MAX_AGE : maxAge;
        slotsPerAccount = slotsPerAccount <= 0 ? DEFAULT_SLOTS_PER_ACCOUNT : slotsPerAccount;
        Map<String, Duration> merged = new LinkedHashMap<>(DEFAULT_WINDOWS);
        if (windows != null) {
            windows.forEach((key, value) -> {
                if (key != null && !key.isBlank() && value != null && !value.isNegative()) {
                    merged.put(key.trim(), value);
                }
            });
        }
        windows = Map.copyOf(merged);
        publishQueue = publishQueue <= 0 ? DEFAULT_PUBLISH_QUEUE : publishQueue;
        writeStall = (writeStall == null || writeStall.isZero() || writeStall.isNegative())
                ? DEFAULT_WRITE_STALL
                : writeStall;
        perfMarks = perfMarks == null ? new PerfMarks(false) : perfMarks;
    }

    public static RealtimeProperties defaults() {
        return new RealtimeProperties(null, null, 0, null, 0, null, null);
    }

    public Duration windowFor(Topic topic) {
        if (topic == null) {
            return windows.getOrDefault("default", DEFAULT_WINDOW);
        }
        Duration exact = windows.get(topic.wireName());
        if (exact != null) {
            return exact;
        }
        String dashed = topic.wireName().replace('.', '-');
        Duration byDash = windows.get(dashed);
        if (byDash != null) {
            return byDash;
        }
        return windows.getOrDefault("default", DEFAULT_WINDOW);
    }

    public record PerfMarks(boolean enabled) {}
}
