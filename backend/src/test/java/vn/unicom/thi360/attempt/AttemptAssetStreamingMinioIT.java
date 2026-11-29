package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.net.http.HttpResponse;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;

/** PERF-3A AC-23, AC-24, AC-25, AC-27, AC-29: attempt assets streamed from MinIO over a real port. */
class AttemptAssetStreamingMinioIT extends AbstractAttemptAssetMinioIT {

    private static final int MB = 1024 * 1024;

    /** One pooled connection: a request after an aborted download succeeds only if the abort released it. */
    @DynamicPropertySource
    static void singleConnectionPool(DynamicPropertyRegistry registry) {
        registry.add("thi360.s3.pool-max", () -> "1");
        registry.add("thi360.s3.pool-acquire-timeout", () -> "5s");
    }

    @Test
    void wholeAssetIsStreamedByteForByte() throws Exception {
        byte[] content = bytes(3 * MB, 1);
        ServedAsset asset = serveAsset("whole", QuestionAssetKind.IMAGE, "whole.png", "image/png", content);

        HttpResponse<byte[]> res = fetch(asset, Map.of());

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).isEqualTo(content);
        assertThat(res.headers().firstValue(HttpHeaders.CONTENT_LENGTH)).hasValue(String.valueOf(content.length));
        assertThat(res.headers().firstValue(HttpHeaders.ACCEPT_RANGES)).hasValue("bytes");
        assertThat(res.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue("image/png");
        assertThat(res.headers().firstValue(HttpHeaders.CACHE_CONTROL)).hasValueSatisfying(v -> assertThat(v).matches("private, max-age=\\d+"));
        assertThat(res.headers().firstValue(HttpHeaders.CONTENT_DISPOSITION)).hasValueSatisfying(v -> assertThat(v).startsWith("inline;"));
        assertThat(storage.bytesRead()).isEqualTo(content.length);
        awaitOpenStreams(0, Duration.ofSeconds(5));
    }

    @Test
    void singleRangeReadsOnlyThatSegmentFromStorage() throws Exception {
        byte[] content = bytes(8 * MB, 2);
        ServedAsset asset = serveAsset("range", QuestionAssetKind.IMAGE, "range.png", "image/png", content);

        HttpResponse<byte[]> middle = fetch(asset, Map.of(HttpHeaders.RANGE, "bytes=1000-1999"));

        assertThat(middle.statusCode()).isEqualTo(206);
        assertThat(middle.headers().firstValue(HttpHeaders.CONTENT_RANGE)).hasValue("bytes 1000-1999/" + content.length);
        assertThat(middle.headers().firstValue(HttpHeaders.CONTENT_LENGTH)).hasValue("1000");
        assertThat(middle.body()).isEqualTo(Arrays.copyOfRange(content, 1000, 2000));
        assertThat(storage.bytesRead()).isEqualTo(1000);

        storage.reset();
        HttpResponse<byte[]> tail = fetch(asset, Map.of(HttpHeaders.RANGE, "bytes=-500"));

        assertThat(tail.statusCode()).isEqualTo(206);
        assertThat(tail.headers().firstValue(HttpHeaders.CONTENT_RANGE))
                .hasValue("bytes " + (content.length - 500) + "-" + (content.length - 1) + "/" + content.length);
        assertThat(tail.body()).isEqualTo(Arrays.copyOfRange(content, content.length - 500, content.length));
        assertThat(storage.bytesRead()).isEqualTo(500);
    }

    @Test
    void unsatisfiableMalformedAndMultiRangeRequests() throws Exception {
        byte[] content = bytes(MB, 3);
        ServedAsset asset = serveAsset("edge", QuestionAssetKind.IMAGE, "edge.png", "image/png", content);

        HttpResponse<byte[]> beyond = fetch(asset, Map.of(HttpHeaders.RANGE, "bytes=" + content.length + "-"));
        assertThat(beyond.statusCode()).isEqualTo(416);
        assertThat(beyond.headers().firstValue(HttpHeaders.CONTENT_RANGE)).hasValue("bytes */" + content.length);
        assertThat(beyond.body()).isEmpty();
        assertThat(beyond.headers().firstValue(HttpHeaders.CONTENT_TYPE)).hasValue("image/png");
        assertThat(beyond.headers().firstValue(HttpHeaders.CACHE_CONTROL)).hasValue("private, no-store");
        assertThat(beyond.headers().firstValue(HttpHeaders.CONTENT_DISPOSITION)).hasValueSatisfying(v -> assertThat(v).startsWith("inline;"));

        HttpResponse<byte[]> malformed = fetch(asset, Map.of(HttpHeaders.RANGE, "bytes=abc-def"));
        assertThat(malformed.statusCode()).isEqualTo(416);
        assertThat(malformed.headers().firstValue(HttpHeaders.CONTENT_RANGE)).hasValue("bytes */" + content.length);
        assertThat(malformed.body()).isEmpty();
        assertThat(storage.bytesRead()).isZero();

        String eightRanges = "bytes=0-9,100-199,1000-1999,5000-5099,9000-9999,20000-20009,40000-40999,90000-90099";
        HttpResponse<byte[]> multi = fetch(asset, Map.of(HttpHeaders.RANGE, eightRanges));
        assertThat(multi.statusCode()).isEqualTo(200);
        assertThat(multi.body()).isEqualTo(content);
        assertThat(storage.bytesRead()).isEqualTo(content.length);
    }

    @Test
    void clientDisconnectClosesStorageStreamAndReleasesConnection() throws Exception {
        byte[] content = bytes(20 * MB, 4);
        ServedAsset asset = serveAsset("abort", QuestionAssetKind.IMAGE, "abort.png", "image/png", content);

        HttpResponse<InputStream> res = open(asset, null);
        assertThat(res.statusCode()).isEqualTo(200);
        try (InputStream body = res.body()) {
            assertThat(body.readNBytes(64 * 1024)).hasSize(64 * 1024);
        }

        awaitOpenStreams(0, Duration.ofSeconds(30));
        HttpResponse<byte[]> next = fetch(asset, Map.of());
        assertThat(next.statusCode()).isEqualTo(200);
        assertThat(next.body()).isEqualTo(content);
    }

    @Test
    void slowClientReceivesWholeTwentyMegabyteAudio() throws Exception {
        byte[] audio = bytes(20 * MB, 5);
        ServedAsset asset = serveAsset("slow", QuestionAssetKind.ATTACHMENT, "slow.mp3", "audio/mpeg", audio);
        UUID playId = startAudioPlay(asset);

        HttpResponse<InputStream> res = open(asset, playId);
        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.headers().firstValue(HttpHeaders.CONTENT_LENGTH)).hasValue(String.valueOf(audio.length));

        long bytesPerSecond = 200L * 1024;
        MessageDigest received = MessageDigest.getInstance("SHA-256");
        long total = 0;
        long startNanos = System.nanoTime();
        try (InputStream body = res.body()) {
            byte[] chunk = new byte[16 * 1024];
            for (int n; (n = body.read(chunk)) > 0; ) {
                received.update(chunk, 0, n);
                total += n;
                long dueMillis = total * 1000 / bytesPerSecond - (System.nanoTime() - startNanos) / 1_000_000;
                if (dueMillis > 0) {
                    Thread.sleep(dueMillis);
                }
            }
        }

        assertThat(total).isEqualTo(audio.length);
        assertThat(received.digest()).isEqualTo(MessageDigest.getInstance("SHA-256").digest(audio));
    }

    @Test
    void refusedRequestsNeverReadStorage() throws Exception {
        ServedAsset image = serveAsset("deny", QuestionAssetKind.IMAGE, "deny.png", "image/png", bytes(MB, 6));
        ServedAsset audio = serveAsset("deny-audio", QuestionAssetKind.ATTACHMENT, "deny.mp3", "audio/mpeg", bytes(MB, 7));
        ServedAsset otherLearnersAttempt =
                new ServedAsset(image.token(), audio.attemptId(), audio.assetId(), audio.partId());

        assertThat(fetch(otherLearnersAttempt, Map.of()).statusCode()).isEqualTo(404);
        assertThat(fetch(audio, Map.of()).statusCode()).as("audio without a play").isEqualTo(404);
        assertThat(fetch(audio, Map.of(HttpHeaders.RANGE, "bytes=0-99")).statusCode()).isEqualTo(404);
        assertThat(storage.bytesRead()).isZero();
        assertThat(storage.openStreams()).isZero();
    }
}
