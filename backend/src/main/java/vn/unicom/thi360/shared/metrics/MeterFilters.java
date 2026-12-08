package vn.unicom.thi360.shared.metrics;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tag;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import java.time.Duration;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Bộ lọc số đo dùng chung cho API và worker (AC-44, AC-45). */
@Configuration(proxyBeanMethods = false)
class MeterFilters {

    /**
     * Nhãn địa chỉ mà thư viện tự gắn: Lettuce ({@code local}, {@code remote}: địa chỉ và tên máy
     * Redis), client HTTP ({@code client.name}: tên máy đích), quy ước OpenTelemetry. Bỏ nhãn thì các
     * series cùng tên gộp lại, không mất số liệu.
     */
    private static final Set<String> ADDRESS_TAGS = Set.of(
            "local", "remote", "client.name", "server.address", "network.peer.address", "net.peer.name");

    /** Endpoint phòng thi (bắt đầu, trạng thái, lưu đáp án, heartbeat, tài sản, nộp bài) và đăng nhập. */
    private static final String EXAM_ROUTE_PREFIX = "/api/v1/me/attempts";
    private static final Set<String> LOGIN_ROUTES = Set.of("/api/v1/auth/login", "/api/v1/auth/mobile/login");

    /** Mốc histogram khớp ngưỡng mục 9 của đặc tả (300 ms, 500 ms, 800 ms, 2 s). */
    private static final double[] EXAM_BUCKETS_NANOS = nanos(
            0.025, 0.05, 0.1, 0.2, 0.3, 0.5, 0.8, 1, 2, 5, 10);

    /**
     * Endpoint khác vẫn phải là histogram: Prometheus không cho một tên số đo vừa là summary vừa là
     * histogram (bộ ghi văn bản ném ClassCastException khi scrape). Một mốc là đủ để giữ cùng kiểu với ít series.
     */
    private static final double[] OTHER_BUCKETS_NANOS = nanos(1);

    @Bean
    MeterFilter dropAddressTags() {
        return MeterFilter.ignoreTags(ADDRESS_TAGS.toArray(String[]::new));
    }

    // Tomcat embeds the bind address in connector names (http-nio-127.0.0.1-auto-1).
    // Keep the protocol and port/auto index so connectors still have separate counters.
    @Bean
    MeterFilter redactTomcatConnectorAddress() {
        return new MeterFilter() {
            @Override
            public Meter.Id map(Meter.Id id) {
                String name = id.getTag("name");
                if (!id.getName().startsWith("tomcat.") || name == null) return id;
                String connector = name.replaceFirst("^(.*?-(?:nio2?|apr))-(?!auto-[0-9]+$).+?-(auto-[0-9]+|[0-9]+)$", "$1-$2");
                return connector.equals(name) ? id : id.withTag(Tag.of("name", connector));
            }
        };
    }

    @Bean
    MeterFilter httpServerHistograms() {
        return new MeterFilter() {
            @Override
            public DistributionStatisticConfig configure(Meter.Id id, DistributionStatisticConfig config) {
                if (!"http.server.requests".equals(id.getName())) {
                    return config;
                }
                double[] buckets = isExamRoute(id.getTag("uri")) ? EXAM_BUCKETS_NANOS : OTHER_BUCKETS_NANOS;
                return DistributionStatisticConfig.builder()
                        .serviceLevelObjectives(buckets)
                        .build()
                        .merge(config);
            }
        };
    }

    static boolean isExamRoute(String uri) {
        return uri != null && (uri.startsWith(EXAM_ROUTE_PREFIX) || LOGIN_ROUTES.contains(uri));
    }

    private static double[] nanos(double... seconds) {
        double[] result = new double[seconds.length];
        for (int i = 0; i < seconds.length; i++) {
            result[i] = Duration.ofMillis(Math.round(seconds[i] * 1000)).toNanos();
        }
        return result;
    }
}
