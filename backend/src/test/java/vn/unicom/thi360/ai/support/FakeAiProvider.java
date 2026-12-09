package vn.unicom.thi360.ai.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class FakeAiProvider implements AutoCloseable {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public enum TranscriptionUsageMode {
        NONE,
        TOKENS,
        DURATION
    }

    public record RecordedRequest(
            String method,
            String path,
            Map<String, List<String>> headers,
            byte[] rawBody) {

        public String header(String name) {
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (entry.getKey() != null
                        && entry.getKey().equalsIgnoreCase(name)
                        && entry.getValue() != null
                        && !entry.getValue().isEmpty()) {
                    return entry.getValue().getFirst();
                }
            }
            return null;
        }

        public String authorization() {
            return header("Authorization");
        }

        public String anthropicKey() {
            return header("x-api-key");
        }

        public String elevenLabsKey() {
            return header("xi-api-key");
        }

        public String contentType() {
            return header("Content-Type");
        }

        public String bodyAsText() {
            return new String(rawBody, StandardCharsets.UTF_8);
        }
    }

    private record ScriptedResponse(int status, String body) {
    }

    private final HttpServer server;
    private final ExecutorService executor;
    private final List<RecordedRequest> recorded = new CopyOnWriteArrayList<>();
    private final Queue<ScriptedResponse> scriptedResponses = new ConcurrentLinkedQueue<>();

    private volatile String expectedKey;
    private volatile boolean echoAuthHeaderOnError;
    private volatile Duration responseDelay = Duration.ZERO;
    private volatile CountDownLatch releaseLatch;

    private volatile List<String> models = List.of("gpt-6.1-terra", "gpt-4o", "claude-sonnet-4-5");
    private volatile Integer modelsFailStatus;
    private volatile String modelsFailCode;

    private volatile String chatText;
    private volatile String chatModelReturned;
    private volatile boolean chatOmitModel;
    private volatile Integer chatPromptTokens = 10;
    private volatile Integer chatCompletionTokens = 2;

    private volatile String responsesText;
    private volatile String responsesModelReturned;
    private volatile boolean responsesOmitModel;
    private volatile Integer responsesInputTokens = 10;
    private volatile Integer responsesOutputTokens = 2;

    private volatile String anthropicText;
    private volatile String anthropicModelReturned;
    private volatile boolean anthropicOmitModel;
    private volatile Integer anthropicInputTokens = 10;
    private volatile Integer anthropicOutputTokens = 2;

    private volatile String transcriptionText = "The library opens at 9:30 on Monday.";
    private volatile String transcriptionModelReturned;
    private volatile boolean transcriptionOmitModel;
    private volatile TranscriptionUsageMode transcriptionUsageMode = TranscriptionUsageMode.NONE;
    private volatile Integer transcriptionInputTokens;
    private volatile Integer transcriptionOutputTokens;
    private volatile Integer transcriptionReportedSeconds;

    private volatile String elevenLabsText = "The library opens at 9:30 on Monday.";
    private volatile String elevenLabsModelReturned;
    private volatile Integer elevenLabsReportedSeconds = 3;

    public FakeAiProvider() throws IOException {
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.executor = Executors.newCachedThreadPool();
        this.server.setExecutor(executor);
        this.server.createContext("/", this::handle);
        this.server.start();
    }

    public String rootUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public String baseUrl() {
        return rootUrl() + "/v1";
    }

    public List<RecordedRequest> requests() {
        return List.copyOf(recorded);
    }

    public int requestCount() {
        return recorded.size();
    }

    public RecordedRequest lastRequest() {
        if (recorded.isEmpty()) {
            return null;
        }
        return recorded.getLast();
    }

    public void clearRequests() {
        recorded.clear();
    }

    public FakeAiProvider expectKey(String key) {
        this.expectedKey = key;
        return this;
    }

    public FakeAiProvider echoAuthHeaderOnError(boolean echo) {
        this.echoAuthHeaderOnError = echo;
        return this;
    }

    public FakeAiProvider delay(Duration delay) {
        this.responseDelay = delay == null ? Duration.ZERO : delay;
        return this;
    }

    public FakeAiProvider holdResponsesUntil(CountDownLatch latch) {
        this.releaseLatch = latch;
        return this;
    }

    public FakeAiProvider models(List<String> modelIds) {
        this.models = List.copyOf(modelIds);
        this.modelsFailStatus = null;
        this.modelsFailCode = null;
        return this;
    }

    public FakeAiProvider failModels(int status, String providerCode) {
        this.modelsFailStatus = status;
        this.modelsFailCode = providerCode;
        return this;
    }

    public FakeAiProvider chatReply(
            String text, String modelReturned, Integer promptTokens, Integer completionTokens) {
        this.chatText = text;
        this.chatModelReturned = modelReturned;
        this.chatOmitModel = false;
        this.chatPromptTokens = promptTokens;
        this.chatCompletionTokens = completionTokens;
        return this;
    }

    public FakeAiProvider chatOmitModel(boolean omit) {
        this.chatOmitModel = omit;
        return this;
    }

    public FakeAiProvider responsesReply(
            String text, String modelReturned, Integer inputTokens, Integer outputTokens) {
        this.responsesText = text;
        this.responsesModelReturned = modelReturned;
        this.responsesOmitModel = false;
        this.responsesInputTokens = inputTokens;
        this.responsesOutputTokens = outputTokens;
        return this;
    }

    public FakeAiProvider anthropicReply(
            String text, String modelReturned, Integer inputTokens, Integer outputTokens) {
        this.anthropicText = text;
        this.anthropicModelReturned = modelReturned;
        this.anthropicOmitModel = false;
        this.anthropicInputTokens = inputTokens;
        this.anthropicOutputTokens = outputTokens;
        return this;
    }

    public FakeAiProvider transcriptionReply(
            String text,
            String modelReturned,
            TranscriptionUsageMode usageMode,
            Integer inputTokens,
            Integer outputTokens,
            Integer reportedSeconds) {
        this.transcriptionText = text;
        this.transcriptionModelReturned = modelReturned;
        this.transcriptionOmitModel = false;
        this.transcriptionUsageMode = usageMode == null ? TranscriptionUsageMode.NONE : usageMode;
        this.transcriptionInputTokens = inputTokens;
        this.transcriptionOutputTokens = outputTokens;
        this.transcriptionReportedSeconds = reportedSeconds;
        return this;
    }

    public FakeAiProvider transcriptionOmitModel(boolean omit) {
        this.transcriptionOmitModel = omit;
        return this;
    }

    public FakeAiProvider elevenLabsReply(String text, String modelReturned, Integer reportedSeconds) {
        this.elevenLabsText = text;
        this.elevenLabsModelReturned = modelReturned;
        this.elevenLabsReportedSeconds = reportedSeconds;
        return this;
    }

    public FakeAiProvider enqueueRawResponse(int status, String jsonBody) {
        scriptedResponses.add(new ScriptedResponse(status, jsonBody));
        return this;
    }

    public FakeAiProvider enqueueError(int status, String providerCode, String message) {
        Map<String, Object> error = new LinkedHashMap<>();
        if (providerCode != null) {
            error.put("code", providerCode);
            error.put("type", providerCode);
        }
        error.put("message", message == null ? "Provider error" : message);
        try {
            return enqueueRawResponse(status, MAPPER.writeValueAsString(Map.of("error", error)));
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    @Override
    public void close() {
        server.stop(0);
        executor.shutdownNow();
    }

    private void handle(HttpExchange exchange) throws IOException {
        byte[] bodyBytes = exchange.getRequestBody().readAllBytes();
        Map<String, List<String>> headersCopy = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach((k, v) -> headersCopy.put(k, List.copyOf(v)));
        String path = exchange.getRequestURI().getPath();
        RecordedRequest req = new RecordedRequest(exchange.getRequestMethod(), path, headersCopy, bodyBytes);
        recorded.add(req);

        awaitGateAndDelay();

        ScriptedResponse scripted = scriptedResponses.poll();
        if (scripted != null) {
            writeJson(exchange, scripted.status(), scripted.body());
            return;
        }

        if (expectedKey != null && !matchesExpectedKey(req)) {
            writeAuthError(exchange, req);
            return;
        }

        String lowerPath = path.toLowerCase(Locale.ROOT);
        if ("GET".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/models")) {
            handleModels(exchange, req);
            return;
        }
        if ("POST".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/chat/completions")) {
            handleChatCompletions(exchange, req);
            return;
        }
        if ("POST".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/responses")) {
            handleResponses(exchange, req);
            return;
        }
        if ("POST".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/messages")) {
            handleAnthropicMessages(exchange, req);
            return;
        }
        if ("POST".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/audio/transcriptions")) {
            handleOpenAiTranscription(exchange, req);
            return;
        }
        if ("POST".equalsIgnoreCase(req.method()) && lowerPath.endsWith("/speech-to-text")) {
            handleElevenLabsStt(exchange);
            return;
        }

        writeJson(
                exchange,
                404,
                MAPPER.writeValueAsString(
                        Map.of("error", Map.of("code", "not_found", "message", "Unknown endpoint: " + path))));
    }

    private void awaitGateAndDelay() {
        CountDownLatch latch = this.releaseLatch;
        if (latch != null) {
            try {
                latch.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        Duration delay = this.responseDelay;
        if (delay != null && !delay.isZero() && !delay.isNegative()) {
            try {
                Thread.sleep(delay.toMillis());
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private boolean matchesExpectedKey(RecordedRequest req) {
        String auth = req.authorization();
        if (auth != null && auth.equals("Bearer " + expectedKey)) {
            return true;
        }
        String anthropic = req.anthropicKey();
        if (anthropic != null && anthropic.equals(expectedKey)) {
            return true;
        }
        String eleven = req.elevenLabsKey();
        return eleven != null && eleven.equals(expectedKey);
    }

    private void writeAuthError(HttpExchange exchange, RecordedRequest req) throws IOException {
        String received = firstNonNull(req.authorization(), req.anthropicKey(), req.elevenLabsKey());
        String msg = echoAuthHeaderOnError && received != null
                ? "Invalid API key provided: " + received
                : "Incorrect API key provided";
        if (req.anthropicKey() != null || req.path().endsWith("/messages")) {
            Map<String, Object> body = Map.of(
                    "type", "error",
                    "error", Map.of("type", "authentication_error", "message", msg));
            writeJson(exchange, 401, MAPPER.writeValueAsString(body));
            return;
        }
        if (req.elevenLabsKey() != null || req.path().endsWith("/speech-to-text")) {
            Map<String, Object> body = Map.of(
                    "detail", Map.of("status", "invalid_api_key", "message", msg));
            writeJson(exchange, 401, MAPPER.writeValueAsString(body));
            return;
        }
        Map<String, Object> body = Map.of(
                "error", Map.of("code", "invalid_api_key", "type", "invalid_request_error", "message", msg));
        writeJson(exchange, 401, MAPPER.writeValueAsString(body));
    }

    private void handleModels(HttpExchange exchange, RecordedRequest req) throws IOException {
        if (modelsFailStatus != null) {
            String code = modelsFailCode == null ? "models_unavailable" : modelsFailCode;
            String received = firstNonNull(req.authorization(), req.anthropicKey(), req.elevenLabsKey());
            String msg = echoAuthHeaderOnError && received != null
                    ? "Failed to load models for " + received
                    : "Failed to load models";
            writeJson(
                    exchange,
                    modelsFailStatus,
                    MAPPER.writeValueAsString(Map.of("error", Map.of("code", code, "message", msg))));
            return;
        }
        List<Map<String, Object>> data = new ArrayList<>();
        for (String id : models) {
            data.add(Map.of("id", id, "object", "model"));
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(Map.of("object", "list", "data", data)));
    }

    private void handleChatCompletions(HttpExchange exchange, RecordedRequest req) throws IOException {
        JsonNode root = MAPPER.readTree(req.bodyAsText());
        String requestedModel = root.path("model").asText("unknown-model");
        boolean hasImage = req.bodyAsText().contains("\"image_url\"");
        String replyText = chatText != null ? chatText : (hasImage ? "x + 7 = 12, x = 5" : "ok");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "chatcmpl-fake");
        if (!chatOmitModel) {
            body.put("model", chatModelReturned != null ? chatModelReturned : requestedModel);
        }
        body.put("choices", List.of(Map.of(
                "index", 0,
                "message", Map.of("role", "assistant", "content", replyText))));
        if (chatPromptTokens != null && chatCompletionTokens != null) {
            body.put("usage", Map.of(
                    "prompt_tokens", chatPromptTokens,
                    "completion_tokens", chatCompletionTokens,
                    "total_tokens", chatPromptTokens + chatCompletionTokens));
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(body));
    }

    private void handleResponses(HttpExchange exchange, RecordedRequest req) throws IOException {
        JsonNode root = MAPPER.readTree(req.bodyAsText());
        String requestedModel = root.path("model").asText("unknown-model");
        boolean hasImage = req.bodyAsText().contains("\"input_image\"");
        String replyText = responsesText != null ? responsesText : (hasImage ? "x + 7 = 12, x = 5" : "ok");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "resp-fake");
        if (!responsesOmitModel) {
            body.put("model", responsesModelReturned != null ? responsesModelReturned : requestedModel);
        }
        body.put("output_text", replyText);
        body.put("output", List.of(Map.of(
                "type", "message",
                "role", "assistant",
                "content", List.of(Map.of("type", "output_text", "text", replyText)))));
        if (responsesInputTokens != null && responsesOutputTokens != null) {
            body.put("usage", Map.of(
                    "input_tokens", responsesInputTokens,
                    "output_tokens", responsesOutputTokens));
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(body));
    }

    private void handleAnthropicMessages(HttpExchange exchange, RecordedRequest req) throws IOException {
        JsonNode root = MAPPER.readTree(req.bodyAsText());
        String requestedModel = root.path("model").asText("claude-sonnet-4-5");
        boolean hasImage = req.bodyAsText().contains("\"type\":\"image\"");
        String replyText = anthropicText != null ? anthropicText : (hasImage ? "x + 7 = 12, x = 5" : "ok");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", "msg-fake");
        body.put("type", "message");
        if (!anthropicOmitModel) {
            body.put("model", anthropicModelReturned != null ? anthropicModelReturned : requestedModel);
        }
        body.put("content", List.of(Map.of("type", "text", "text", replyText)));
        if (anthropicInputTokens != null && anthropicOutputTokens != null) {
            body.put("usage", Map.of(
                    "input_tokens", anthropicInputTokens,
                    "output_tokens", anthropicOutputTokens));
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(body));
    }

    private void handleOpenAiTranscription(HttpExchange exchange, RecordedRequest req) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", transcriptionText == null ? "" : transcriptionText);
        if (!transcriptionOmitModel && transcriptionModelReturned != null) {
            body.put("model", transcriptionModelReturned);
        }
        if (transcriptionUsageMode == TranscriptionUsageMode.TOKENS
                && transcriptionInputTokens != null
                && transcriptionOutputTokens != null) {
            body.put("usage", Map.of(
                    "type", "tokens",
                    "input_tokens", transcriptionInputTokens,
                    "output_tokens", transcriptionOutputTokens,
                    "total_tokens", transcriptionInputTokens + transcriptionOutputTokens));
        } else if (transcriptionUsageMode == TranscriptionUsageMode.DURATION) {
            int secs = transcriptionReportedSeconds == null ? 50 : transcriptionReportedSeconds;
            body.put("usage", Map.of("type", "duration", "seconds", secs));
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(body));
    }

    private void handleElevenLabsStt(HttpExchange exchange) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", elevenLabsText == null ? "" : elevenLabsText);
        body.put("language_code", "eng");
        if (elevenLabsModelReturned != null) {
            body.put("model_id", elevenLabsModelReturned);
        }
        if (elevenLabsReportedSeconds != null) {
            body.put("audio_duration_secs", elevenLabsReportedSeconds);
        }
        writeJson(exchange, 200, MAPPER.writeValueAsString(body));
    }

    private static void writeJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static String firstNonNull(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }
}
