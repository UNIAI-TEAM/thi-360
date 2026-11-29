package vn.unicom.thi360.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.shared.api.ExternalServiceException;

class S3ObjectStorageStreamTests {

    private static final byte[] BODY = "0123456789".getBytes(StandardCharsets.US_ASCII);

    private HttpServer store;

    /** A non-conforming store: answers every GET with the whole object and 200, ignoring Range. */
    @BeforeEach
    void startStoreIgnoringRange() throws Exception {
        store = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        store.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, BODY.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(BODY);
            }
        });
        store.start();
    }

    @AfterEach
    void stopStore() {
        store.stop(0);
    }

    @Test
    void rangedReadWithoutContentRangeFailsAndReleasesTheConnection() throws Exception {
        S3ObjectStorage storage = new S3ObjectStorage(new S3Properties(
                "s3", "http://127.0.0.1:" + store.getAddress().getPort(), "bucket", "access", "secret",
                "us-east-1", false, 1, Duration.ofSeconds(1)), null);
        try {
            assertThatThrownBy(() -> storage.openRange("key", 2, 4)).isInstanceOf(ExternalServiceException.class);

            try (StoredObject whole = storage.open("key").orElseThrow()) {
                assertThat(whole.content().readAllBytes()).isEqualTo(BODY);
            }
        } finally {
            storage.close();
        }
    }

    @Test
    void acquireTimeoutMustStayBelowTheCallAttemptTimeout() {
        assertThatThrownBy(() -> new S3Properties(
                        "s3", "http://localhost", "b", "a", "s", "us-east-1", false, 10, Duration.ofSeconds(15)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new S3Properties(
                        "s3", "http://localhost", "b", "a", "s", "us-east-1", false, 0, Duration.ofSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new S3Properties(
                        "s3", "http://localhost", "b", "a", "s", "us-east-1", false, 10, Duration.ofNanos(500_000)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
