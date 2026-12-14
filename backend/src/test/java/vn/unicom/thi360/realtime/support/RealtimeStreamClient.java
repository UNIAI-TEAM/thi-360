package vn.unicom.thi360.realtime.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class RealtimeStreamClient {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient httpClient;
    private final String baseUrl;

    public RealtimeStreamClient(int port) {
        this.baseUrl = "http://localhost:" + port;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .build();
    }

    public record SseFrame(String event, String rawData, String key, String id) {
        public JsonNode dataJson() {
            try {
                return MAPPER.readTree(rawData);
            } catch (IOException ex) {
                throw new IllegalStateException("Non-JSON SSE data: " + rawData, ex);
            }
        }
    }

    public record HttpProbe(int status, HttpHeaders headers, String body) {}

    public HttpProbe probe(String path, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "text/event-stream")
                .GET();
        if (headers != null) {
            headers.forEach(builder::header);
        }
        HttpResponse<String> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        return new HttpProbe(response.statusCode(), response.headers(), response.body());
    }

    public StreamConnection open(String path, Map<String, String> headers) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "text/event-stream")
                .GET();
        if (headers != null) {
            headers.forEach(builder::header);
        }
        HttpResponse<InputStream> response = httpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() != 200) {
            String errBody = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            throw new StreamOpenException(response.statusCode(), response.headers(), errBody);
        }
        return new StreamConnection(response.statusCode(), response.headers(), response.body());
    }

    public static final class StreamOpenException extends IOException {
        private final int status;
        private final HttpHeaders headers;
        private final String body;

        StreamOpenException(int status, HttpHeaders headers, String body) {
            super("Expected 200 SSE stream but got HTTP " + status + ": " + body);
            this.status = status;
            this.headers = headers;
            this.body = body;
        }

        public int status() {
            return status;
        }

        public HttpHeaders headers() {
            return headers;
        }

        public String body() {
            return body;
        }
    }

    public static final class StreamReadTimeoutException extends RuntimeException {
        StreamReadTimeoutException(String message) {
            super(message);
        }
    }

    public static final class StreamConnection implements AutoCloseable {
        private static final Object EOF_MARKER = new Object();

        private final int status;
        private final HttpHeaders headers;
        private final InputStream inputStream;
        private final BlockingQueue<Object> events = new LinkedBlockingQueue<>();
        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final CountDownLatch eofLatch = new CountDownLatch(1);
        private final Thread readerThread;

        StreamConnection(int status, HttpHeaders headers, InputStream inputStream) {
            this.status = status;
            this.headers = headers;
            this.inputStream = Objects.requireNonNull(inputStream, "inputStream must not be null");
            this.readerThread = new Thread(this::readLoop, "sse-test-reader");
            this.readerThread.setDaemon(true);
            this.readerThread.start();
        }

        public int status() {
            return status;
        }

        public HttpHeaders headers() {
            return headers;
        }

        public SseFrame nextFrame(Duration limit) throws InterruptedException {
            Object item = events.poll(limit.toMillis(), TimeUnit.MILLISECONDS);
            if (item == null) {
                throw new StreamReadTimeoutException("No SSE frame received within " + limit);
            }
            if (item == EOF_MARKER) {
                return null;
            }
            return (SseFrame) item;
        }

        public SseFrame nextNonPingFrame(Duration limit) throws InterruptedException {
            long deadline = System.nanoTime() + limit.toNanos();
            while (true) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) {
                    throw new StreamReadTimeoutException("No non-ping SSE frame received within " + limit);
                }
                SseFrame frame = nextFrame(Duration.ofMillis(remainingMs));
                if (frame == null) {
                    return null;
                }
                if (!"ping".equals(frame.event())) {
                    return frame;
                }
            }
        }

        public SseFrame pollNonPingFrame(Duration window) throws InterruptedException {
            long deadline = System.nanoTime() + window.toNanos();
            while (true) {
                long remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remainingMs <= 0) {
                    return null;
                }
                Object item = events.poll(remainingMs, TimeUnit.MILLISECONDS);
                if (item == null || item == EOF_MARKER) {
                    return null;
                }
                SseFrame frame = (SseFrame) item;
                if (!"ping".equals(frame.event())) {
                    return frame;
                }
            }
        }

        public boolean awaitClosed(Duration limit) throws InterruptedException {
            return eofLatch.await(limit.toMillis(), TimeUnit.MILLISECONDS);
        }

        private void readLoop() {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
                String event = null;
                String id = null;
                StringBuilder data = new StringBuilder();
                boolean hasData = false;

                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        if (event != null || hasData) {
                            String rawData = data.toString();
                            String key = parseKey(rawData);
                            events.offer(new SseFrame(event != null ? event : "message", rawData, key, id));
                            event = null;
                            id = null;
                            data.setLength(0);
                            hasData = false;
                        }
                        continue;
                    }
                    if (line.startsWith(":")) {
                        continue;
                    }
                    int colon = line.indexOf(':');
                    String field = colon >= 0 ? line.substring(0, colon) : line;
                    String value = colon >= 0 ? line.substring(colon + 1) : "";
                    if (value.startsWith(" ")) {
                        value = value.substring(1);
                    }
                    switch (field) {
                        case "event" -> event = value;
                        case "id" -> id = value;
                        case "data" -> {
                            if (hasData) {
                                data.append('\n');
                            }
                            data.append(value);
                            hasData = true;
                        }
                        default -> {}
                    }
                }
            } catch (IOException ignored) {
            } finally {
                events.offer(EOF_MARKER);
                eofLatch.countDown();
            }
        }

        private static String parseKey(String rawData) {
            if (rawData == null || rawData.isBlank()) {
                return null;
            }
            try {
                JsonNode node = MAPPER.readTree(rawData);
                return node.hasNonNull("key") ? node.get("key").asText() : null;
            } catch (IOException ex) {
                return null;
            }
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    inputStream.close();
                } catch (IOException ignored) {
                }
                readerThread.interrupt();
            }
        }
    }
}
