package vn.unicom.thi360.shared.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricCollector;

class S3PoolMetricsTest {

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final S3PoolMetrics metrics = new S3PoolMetrics(registry);

    @Test
    void gaugesStartAtZeroBeforeAnyStorageCall() {
        assertThat(leased()).isZero();
        assertThat(pending()).isZero();
    }

    @Test
    void gaugesFollowTheHttpClientMetricsOfTheLatestAttempt() {
        metrics.publish(apiCall(new int[] {7, 2}, new int[] {9, 4}));

        assertThat(leased()).isEqualTo(9);
        assertThat(pending()).isEqualTo(4);
    }

    @Test
    void callWithoutHttpClientMetricsKeepsThePreviousValues() {
        metrics.publish(apiCall(new int[] {5, 1}));
        metrics.publish(MetricCollector.create("ApiCall").collect());

        assertThat(leased()).isEqualTo(5);
        assertThat(pending()).isEqualTo(1);
    }

    /** Mỗi phần tử là một lần thử: {leased, pending} ghi ở collection {@code HttpClient} như SDK làm. */
    private static MetricCollection apiCall(int[]... attempts) {
        MetricCollector call = MetricCollector.create("ApiCall");
        for (int[] attempt : attempts) {
            MetricCollector http = call.createChild("ApiCallAttempt").createChild("HttpClient");
            http.reportMetric(HttpMetric.LEASED_CONCURRENCY, attempt[0]);
            http.reportMetric(HttpMetric.PENDING_CONCURRENCY_ACQUIRES, attempt[1]);
        }
        return call.collect();
    }

    private double leased() {
        return registry.get("thi360.s3.pool.leased").gauge().value();
    }

    private double pending() {
        return registry.get("thi360.s3.pool.pending").gauge().value();
    }
}
