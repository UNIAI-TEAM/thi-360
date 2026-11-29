package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;

/**
 * PERF-3A AC-26: 50 concurrent downloads of one 20 MB asset complete in a JVM capped at 256 MB heap.
 * Runs only in the {@code asset-memory-it} Failsafe profile ({@code -Xmx256m}); server and client
 * share that heap, and the client discards what it reads.
 */
class AttemptAssetMemoryIT extends AbstractAttemptAssetMinioIT {

    private static final int SIZE = 20 * 1024 * 1024;
    private static final int CONCURRENT = 50;

    @Test
    void fiftyConcurrentTwentyMegabyteDownloadsFitIn256MbHeap() throws Exception {
        assertThat(Runtime.getRuntime().maxMemory()).as("heap cap of this JVM").isLessThanOrEqualTo(256L * 1024 * 1024);
        ServedAsset asset = serveAsset("mem", QuestionAssetKind.ATTACHMENT, "mem.pdf", "application/pdf", bytes(SIZE, 8));

        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> downloads = new ArrayList<>();
        try {
            for (int i = 0; i < CONCURRENT; i++) {
                downloads.add(pool.submit(() -> {
                    start.await();
                    HttpResponse<InputStream> res = open(asset, null);
                    assertThat(res.statusCode()).isEqualTo(200);
                    return drain(res.body());
                }));
            }
            start.countDown();
            for (Future<Long> download : downloads) {
                assertThat(download.get(5, TimeUnit.MINUTES)).isEqualTo(SIZE);
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
