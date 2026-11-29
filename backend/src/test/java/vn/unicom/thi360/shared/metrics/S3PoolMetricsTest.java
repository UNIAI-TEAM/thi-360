package vn.unicom.thi360.shared.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.http.HttpMetric;
import software.amazon.awssdk.metrics.MetricCollection;
import software.amazon.awssdk.metrics.MetricCollector;
import vn.unicom.thi360.shared.storage.S3ObjectStorage;
import vn.unicom.thi360.shared.storage.S3Properties;
import vn.unicom.thi360.shared.storage.StoredObject;
import vn.unicom.thi360.shared.testapi.MutableClock;

class S3PoolMetricsTest {

    private static final int OBJECT_SIZE = 64;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final MutableClock clock = new MutableClock(
            Clock.fixed(Instant.parse("2026-11-29T10:00:00Z"), ZoneOffset.UTC));
    private final S3PoolMetrics metrics = new S3PoolMetrics(registry, clock);

    private HttpServer store;
    private ExecutorService storeThreads;
    private final CountDownLatch releaseBodies = new CountDownLatch(1);

    @AfterEach
    void stopStore() {
        releaseBodies.countDown();
        if (store != null) {
            store.stop(0);
            storeThreads.shutdownNow();
        }
    }

    @Test
    void gaugesStartAtZeroBeforeAnyStorageCall() {
        assertThat(leased()).isZero();
        assertThat(pending()).isZero();
    }

    @Test
    void gaugesKeepTheHighestSampleOfTheWindowThenFallBackToZeroWhenIdle() {
        metrics.publish(apiCall(new int[] {7, 2}, new int[] {9, 4}));
        metrics.publish(apiCall(new int[] {3, 0}));
        metrics.publish(MetricCollector.create("ApiCall").collect());

        assertThat(leased()).isEqualTo(9);
        assertThat(pending()).isEqualTo(4);

        clock.advance(S3PoolMetrics.WINDOW.plusSeconds(1));
        assertThat(leased()).isZero();
        assertThat(pending()).isZero();
    }

    /**
     * Qua {@link S3ObjectStorage} thật với pool 2 kết nối, tới một kho giả giữ thân đối tượng: hai luồng đang đọc
     * giữ cả hai kết nối, hai lời gọi nữa phải chờ, nên số đo phải thấy pool đầy và có request chờ.
     */
    @Test
    void storageClientReportsLeasedAndPendingConnectionsOfItsPool() throws Exception {
        startStoreHoldingBodies();
        S3ObjectStorage storage = new S3ObjectStorage(new S3Properties(
                "s3", "http://127.0.0.1:" + store.getAddress().getPort(), "bucket", "access", "secret",
                "us-east-1", false, 2, Duration.ofSeconds(10)), metrics);
        try {
            StoredObject first = storage.open("a").orElseThrow();
            StoredObject second = storage.open("b").orElseThrow();
            assertThat(leased()).isEqualTo(2);
            assertThat(pending()).isZero();

            CompletableFuture<StoredObject> third = CompletableFuture.supplyAsync(() -> storage.open("c").orElseThrow());
            CompletableFuture<StoredObject> fourth = CompletableFuture.supplyAsync(() -> storage.open("d").orElseThrow());
            Thread.sleep(500);
            assertThat(third).isNotDone();
            assertThat(fourth).isNotDone();

            first.close();
            CompletableFuture.anyOf(third, fourth).get(10, TimeUnit.SECONDS);
            assertThat(pending()).as("lời gọi còn lại vẫn chờ khi lời gọi kia lấy được kết nối").isEqualTo(1);
            assertThat(leased()).isEqualTo(2);
            second.close();
            for (CompletableFuture<StoredObject> waiting : java.util.List.of(third, fourth)) {
                waiting.get(10, TimeUnit.SECONDS).close();
            }
        } finally {
            storage.close();
        }

        clock.advance(S3PoolMetrics.WINDOW.plusSeconds(1));
        assertThat(leased()).isZero();
        assertThat(pending()).isZero();
    }

    /** Mỗi GET: gửi header và một byte rồi giữ phần còn lại tới khi test kết thúc, nên kết nối bị mượn suốt lúc đó. */
    private void startStoreHoldingBodies() throws Exception {
        store = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        storeThreads = Executors.newCachedThreadPool();
        store.setExecutor(storeThreads);
        store.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, OBJECT_SIZE);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(0);
                out.flush();
                releaseBodies.await(30, TimeUnit.SECONDS);
                out.write(new byte[OBJECT_SIZE - 1]);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (java.io.IOException ignored) {
                // Client aborted the stream (StoredObject closed before the end): expected.
            }
        });
        store.start();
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
