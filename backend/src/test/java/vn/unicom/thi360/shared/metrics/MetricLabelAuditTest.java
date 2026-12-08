package vn.unicom.thi360.shared.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;

class MetricLabelAuditTest {

    /** Dòng thật của runner GitHub (Temurin 21.0.13.1) làm MetricsListenerIT đỏ trên CI. */
    private static final String JVM_INFO_FOUR_PART_VERSION =
            "jvm_info{runtime=\"OpenJDK Runtime Environment\",vendor=\"Eclipse Adoptium\",version=\"21.0.13.1+2-LTS\"} 1";

    @Test
    void tomcatConnectorNamesHideBoundAddressesAndKeepDistinctPorts() {
        var meters = new SimpleMeterRegistry();
        try {
            meters.config().meterFilter(new MeterFilters().redactTomcatConnectorAddress());
            String metric = "tomcat.threads.busy";
            var first = meters.counter(metric, "name", "http-nio-127.0.0.1-auto-2");
            var second = meters.counter(metric, "name", "http-nio-127.0.0.1-8080");
            var unbound = meters.counter(metric, "name", "http-nio-auto-3");
            assertThat(first.getId().getTag("name")).isEqualTo("http-nio-auto-2");
            assertThat(second.getId().getTag("name")).isEqualTo("http-nio-8080");
            assertThat(unbound.getId().getTag("name")).isEqualTo("http-nio-auto-3");
            assertThat(meters.get(metric).counters()).hasSize(3);
        } finally {
            meters.close();
        }
    }

    @Test
    void jvmBuildVersionThatLooksLikeIpv4IsNotAnAddress() {
        assertThat(MetricLabelAudit.violations(JVM_INFO_FOUR_PART_VERSION, List.of(), List.of())).isEmpty();
    }

    @Test
    void applicationAndLibraryLabelsWithIpv4AreStillRejected() {
        String scrape = String.join("\n",
                "thi360_attempt_closed_total{source=\"10.0.0.7\"} 1",
                "http_server_requests_seconds_count{method=\"GET\",uri=\"/api/v1/me\",client=\"192.168.1.20\"} 3",
                "lettuce_command_completion_seconds_count{command=\"GET\",remote=\"172.17.0.2:6379\"} 2",
                "jvm_info_extra{version=\"21.0.13.1\"} 1",
                "jvm_info{runtime=\"OpenJDK\",vendor=\"x\",version=\"21\",host=\"10.1.2.3\"} 1");

        assertThat(MetricLabelAudit.violations(scrape, List.of(), List.of()))
                .containsExactly(
                        "IPv4 in thi360_attempt_closed_total{source=\"10.0.0.7\"} 1",
                        "IPv4 in http_server_requests_seconds_count{method=\"GET\",uri=\"/api/v1/me\",client=\"192.168.1.20\"} 3",
                        "IPv4 in lettuce_command_completion_seconds_count{command=\"GET\",remote=\"172.17.0.2:6379\"} 2",
                        "IPv4 in jvm_info_extra{version=\"21.0.13.1\"} 1",
                        "IPv4 in jvm_info{runtime=\"OpenJDK\",vendor=\"x\",version=\"21\",host=\"10.1.2.3\"} 1");
    }

    @Test
    void uuidIdentifierAndForbiddenSubstringsAreRejectedEverywhereIncludingJvmInfo() {
        String attemptId = "0193a1b2-c3d4-7e5f-8a9b-0c1d2e3f4a5b";
        String scrape = String.join("\n",
                "jvm_info{runtime=\"r\",vendor=\"v\",version=\"" + attemptId + "\"} 1",
                "thi360_outbox_pending{topic=\"learner-42\"} 0",
                "hikaricp_connections_active{pool=\"localhost:54321\"} 1");

        assertThat(MetricLabelAudit.violations(scrape, List.of("learner-42"), List.of("localhost:", "54321")))
                .containsExactly(
                        "UUID in jvm_info{runtime=\"r\",vendor=\"v\",version=\"" + attemptId + "\"} 1",
                        "identifier in thi360_outbox_pending{topic=\"learner-42\"} 0",
                        "'localhost:' in hikaricp_connections_active{pool=\"localhost:54321\"} 1",
                        "'54321' in hikaricp_connections_active{pool=\"localhost:54321\"} 1");
    }
}
