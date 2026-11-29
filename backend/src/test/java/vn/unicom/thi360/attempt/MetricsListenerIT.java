package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.io.IOException;
import java.net.ConnectException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.actuate.observability.AutoConfigureObservability;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.web.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.WorkerContexts;
import vn.unicom.thi360.attempt.api.AnswerChange;
import vn.unicom.thi360.attempt.api.SaveAnswersRequest;
import vn.unicom.thi360.attempt.application.AttemptDeadlineWorker;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptItem;
import vn.unicom.thi360.attempt.domain.AttemptPart;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

/**
 * Cổng số đo {@code THI360_METRICS_PORT} (R-7: AC-41..AC-45). Chỉ dùng HTTP và tên bean, không tham chiếu
 * kiểu của gói số đo, để test biên dịch được trên mã gốc khi chứng minh đỏ trước (AC-42, AC-43).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureObservability(tracing = false)
class MetricsListenerIT extends AbstractAttemptDsIT {

    private static final int METRICS_PORT = freePort();
    private static final Pattern SAMPLE = Pattern.compile("^([a-zA-Z_:][a-zA-Z0-9_:]*)(\\{(.*)})? (\\S+)$");
    private static final Pattern LABEL = Pattern.compile("([a-zA-Z_][a-zA-Z0-9_]*)=\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final Pattern UUID_LIKE =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern IPV4 = Pattern.compile("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @LocalServerPort private int apiPort;
    @Autowired private AttemptDeadlineWorker deadlineWorker;
    @Autowired private OutboxRelay outboxRelay;

    @DynamicPropertySource
    static void metricsPort(DynamicPropertyRegistry registry) {
        registry.add("thi360.metrics.port", () -> METRICS_PORT);
        registry.add("thi360.metrics.outbox-poll-interval", () -> "PT0.2S");
    }

    @Test
    void apiContextServesPrometheusTextOnMetricsPort() throws Exception {
        HttpResponse<String> response = send("GET", METRICS_PORT, "/metrics");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("text/plain"));
        assertThat(response.body()).contains("jvm_memory_used_bytes");
    }

    @Test
    void metricsPortAnswersOnlyGetMetrics() throws Exception {
        for (String path : List.of("/api/v1/me", "/actuator/health", "/metrics/x", "/metricsx", "/", "/actuator/prometheus")) {
            assertThat(status("GET", METRICS_PORT, path)).as("GET %s", path).isEqualTo(404);
        }
        for (String method : List.of("POST", "PUT", "DELETE", "HEAD")) {
            assertThat(status(method, METRICS_PORT, "/metrics")).as("%s /metrics", method).isEqualTo(405);
        }
    }

    @Test
    void apiPortNeverServesPrometheusAndKeepsHealth() throws Exception {
        assertThat(status("GET", apiPort, "/actuator/prometheus")).isEqualTo(401);
        assertThat(status("GET", apiPort, "/actuator/health")).isEqualTo(200);

        assertThat(mockMvc.perform(get("/actuator/prometheus").with(asStudent())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
        assertThat(mockMvc.perform(get("/actuator/prometheus").with(asPlatformAdmin())).andReturn().getResponse().getStatus())
                .isEqualTo(404);
    }

    @Test
    void sampleExamExportsEveryMetricGroupWithoutIdentifyingLabels() throws Exception {
        UUID userId = createStudent("metrics");
        GrantOrderResult.Line line = grant(userId, "DS-HSA-PART-MATH-MINI", 3, List.of());

        Attempt submitted = startAndAwaitOpen(userId, "metrics-submit", line.entitlementId(), null);
        UUID sid = claimSession(userId, submitted.getId());
        AttemptPart part = attemptPartRepository.findByAttemptIdOrderByOrdAsc(submitted.getId()).getFirst();
        AttemptItem item = singleChoiceItems(part.getId()).getFirst();
        assertThat(performPutAnswers(userId, submitted.getId(), sid, new SaveAnswersRequest(
                        List.of(new AnswerChange(item.getId(), 1L,
                                new AnswerValue.SingleChoice(item.getOptionOrder().getFirst()))),
                        null,
                        null))
                .getResponse().getStatus()).isEqualTo(200);
        assertThat(performHeartbeat(userId, submitted.getId(), sid).getResponse().getStatus()).isEqualTo(200);
        mockMvc.perform(get("/api/v1/me/attempts/{attemptId}/assets/{assetId}", submitted.getId(), UUID.randomUUID())
                .with(AttemptTestFixtures.asExamUser(userId, "learner")));
        assertThat(performSubmit(userId, submitted.getId(), "metrics-submit-1", sid, null).getResponse().getStatus())
                .isEqualTo(200);
        mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"));

        UUID workerUserId = createStudent("metrics-worker");
        Attempt byWorker = startAndAwaitOpen(workerUserId, "metrics-worker",
                grant(workerUserId, "DS-HSA-PART-MATH-MINI", 1, List.of()).entitlementId(), null);
        UUID requestUserId = createStudent("metrics-request");
        Attempt byRequest = startAndAwaitOpen(requestUserId, "metrics-request",
                grant(requestUserId, "DS-HSA-PART-MATH-MINI", 1, List.of()).entitlementId(), null);
        mutableClock.setAt(java.util.stream.Stream.of(byWorker, byRequest)
                .map(a -> attemptPartRepository.findByAttemptIdOrderByOrdAsc(a.getId()).getFirst().getDeadlineAt())
                .max(java.time.Instant::compareTo)
                .orElseThrow()
                .plus(Duration.ofSeconds(30)));
        assertThat(performGetState(requestUserId, byRequest.getId()).getResponse().getStatus()).isEqualTo(200);
        assertThat(deadlineWorker.sweepOverdue()).isGreaterThanOrEqualTo(1);

        awaitSample("thi360_outbox_pending", Map.of("topic", "attempt.finished"), 3);
        while (outboxRelay.relayBatch() > 0) {
            // Sự kiện còn lại của test khác trong cùng cơ sở dữ liệu đi trước theo created_at.
        }

        String scrape = send("GET", METRICS_PORT, "/metrics").body();

        assertThat(scrape).contains(
                "hikaricp_connections_active",
                "hikaricp_connections_pending",
                "hikaricp_connections_acquire_seconds_count",
                "thi360_s3_pool_leased",
                "thi360_s3_pool_pending",
                "tomcat_threads_busy_threads",
                "lettuce_command_completion_seconds_count",
                "thi360_generation_queue_size",
                "thi360_generation_active",
                "thi360_generation_rejected_total",
                "thi360_outbox_oldest_age_seconds{topic=\"attempt.finished\"}",
                "jvm_memory_used_bytes",
                "jvm_threads_live_threads");
        assertThat(sampleValue(scrape, "thi360_generation_duration_seconds_count", Map.of())).isGreaterThanOrEqualTo(3);
        assertThat(sampleValue(scrape, "thi360_attempt_closed_total", Map.of("source", "request"))).isEqualTo(1);
        assertThat(sampleValue(scrape, "thi360_attempt_closed_total", Map.of("source", "worker")))
                .isGreaterThanOrEqualTo(1);
        assertThat(sampleValue(scrape, "thi360_attempt_close_lag_seconds_count", Map.of())).isGreaterThanOrEqualTo(2);
        assertThat(sampleValue(scrape, "thi360_grading_duration_seconds_count", Map.of())).isGreaterThanOrEqualTo(3);
        for (String uri : List.of(
                "/api/v1/me/attempts",
                "/api/v1/me/attempts/{attemptId}",
                "/api/v1/me/attempts/{attemptId}/answers",
                "/api/v1/me/attempts/{attemptId}/heartbeat",
                "/api/v1/me/attempts/{attemptId}/assets/{assetId}",
                "/api/v1/me/attempts/{attemptId}/submit",
                "/api/v1/auth/login")) {
            assertThat(scrape.lines().anyMatch(sample -> sample.startsWith("http_server_requests_seconds_bucket{")
                            && sample.contains("uri=\"" + uri + "\"")
                            && sample.contains("le=\"0.5\"")))
                    .as("histogram for %s", uri)
                    .isTrue();
        }

        List<String> identifiers = List.of(
                userId.toString(), workerUserId.toString(), requestUserId.toString(),
                submitted.getId().toString(), byWorker.getId().toString(), byRequest.getId().toString());
        for (String sample : scrape.lines().filter(l -> !l.startsWith("#") && !l.isBlank()).toList()) {
            Matcher matcher = SAMPLE.matcher(sample);
            assertThat(matcher.matches()).as("sample line %s", sample).isTrue();
            String labels = matcher.group(3) == null ? "" : matcher.group(3);
            Matcher label = LABEL.matcher(labels);
            while (label.find()) {
                String value = label.group(2);
                assertThat(UUID_LIKE.matcher(value).find()).as("UUID in %s", sample).isFalse();
                assertThat(IPV4.matcher(value).find()).as("IPv4 in %s", sample).isFalse();
                assertThat(value).as("Redis host in %s", sample)
                        .doesNotContain(REDIS.getHost() + ":")
                        .doesNotContain(String.valueOf(REDIS.getMappedPort(6379)));
                assertThat(identifiers).as("identifier in %s", sample).doesNotContain(value);
            }
        }
    }

    @Test
    void workerContextServesMetricsWithoutWebServerOnlyWhenPortIsSet() throws Exception {
        int workerPort = freePort();
        try (ConfigurableApplicationContext worker = WorkerContexts.start(Map.of("thi360.metrics.port", workerPort))) {
            assertThat(worker).isNotInstanceOf(WebServerApplicationContext.class);
            assertThat(worker.containsBean("metricsListener")).isTrue();

            HttpResponse<String> response = send("GET", workerPort, "/metrics");
            assertThat(response.statusCode()).isEqualTo(200);
            assertThat(response.body()).contains("thi360_generation_active", "hikaricp_connections_active");
            assertThat(status("GET", workerPort, "/actuator/health")).isEqualTo(404);
        }

        try (ConfigurableApplicationContext worker = WorkerContexts.start(Map.of())) {
            assertThat(worker.containsBean("metricsListener")).isFalse();
        }
    }

    @Test
    void workerRefusesToStartWhenMetricsPortIsTaken() throws Exception {
        try (ServerSocket taken = new ServerSocket(0)) {
            assertThatThrownBy(() -> WorkerContexts.start(Map.of("thi360.metrics.port", taken.getLocalPort())).close())
                    .hasStackTraceContaining("THI360_METRICS_PORT=" + taken.getLocalPort());
        }
    }

    private void awaitSample(String name, Map<String, String> labels, double atLeast) throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
        while (System.nanoTime() < deadline) {
            String body = send("GET", METRICS_PORT, "/metrics").body();
            if (findSample(body, name, labels).filter(value -> value >= atLeast).isPresent()) {
                return;
            }
            Thread.sleep(200);
        }
        throw new AssertionError("Metric " + name + labels + " did not reach " + atLeast + " within 15s");
    }

    private static double sampleValue(String scrape, String name, Map<String, String> labels) {
        return findSample(scrape, name, labels)
                .orElseThrow(() -> new AssertionError("Missing sample " + name + labels));
    }

    private static java.util.Optional<Double> findSample(String scrape, String name, Map<String, String> labels) {
        return scrape.lines()
                .map(SAMPLE::matcher)
                .filter(m -> m.matches() && m.group(1).equals(name))
                .filter(m -> labels.entrySet().stream().allMatch(e ->
                        m.group(3) != null && m.group(3).contains(e.getKey() + "=\"" + e.getValue() + "\"")))
                .map(m -> Double.parseDouble(m.group(4)))
                .findFirst();
    }

    private int status(String method, int port, String path) throws Exception {
        try {
            return send(method, port, path).statusCode();
        } catch (ConnectException ex) {
            return -1;
        }
    }

    private HttpResponse<String> send(String method, int port, String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(10))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
