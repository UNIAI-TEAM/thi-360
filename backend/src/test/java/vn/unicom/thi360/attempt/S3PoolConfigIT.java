package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;

/**
 * PERF-3A AC-28: the storage pool size and acquire timeout come from configuration; with both
 * connections held by unread downloads, a third request gets 503 within the acquire timeout.
 */
class S3PoolConfigIT extends AbstractAttemptAssetMinioIT {

    private static final Duration ACQUIRE_TIMEOUT = Duration.ofSeconds(2);

    @DynamicPropertySource
    static void twoConnectionPool(DynamicPropertyRegistry registry) {
        registry.add("thi360.s3.pool-max", () -> "2");
        registry.add("thi360.s3.pool-acquire-timeout", () -> ACQUIRE_TIMEOUT.toMillis() + "ms");
    }

    @Test
    void exhaustedPoolAnswers503WithinAcquireTimeoutThenRecovers() throws Exception {
        byte[] content = bytes(20 * 1024 * 1024, 9);
        ServedAsset asset = serveAsset("pool", QuestionAssetKind.ATTACHMENT, "pool.pdf", "application/pdf", content);

        HttpResponse<InputStream> first = open(asset, null);
        HttpResponse<InputStream> second = open(asset, null);
        awaitOpenStreams(2, Duration.ofSeconds(10));

        long startNanos = System.nanoTime();
        HttpResponse<byte[]> third = fetch(asset, Map.of());
        Duration waited = Duration.ofNanos(System.nanoTime() - startNanos);

        assertThat(third.statusCode()).isEqualTo(503);
        assertThat(new String(third.body())).contains("\"code\":\"STORAGE_BUSY\"");
        assertThat(waited).isBetween(ACQUIRE_TIMEOUT.minusMillis(200), ACQUIRE_TIMEOUT.plusSeconds(3));

        first.body().close();
        second.body().close();
        awaitOpenStreams(0, Duration.ofSeconds(30));
        HttpResponse<byte[]> afterRelease = fetch(asset, Map.of());
        assertThat(afterRelease.statusCode()).isEqualTo(200);
        assertThat(afterRelease.body()).isEqualTo(content);
    }
}
