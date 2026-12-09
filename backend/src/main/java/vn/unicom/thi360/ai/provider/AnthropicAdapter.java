package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.Usage;

public final class AnthropicAdapter implements ProviderAdapter {

    public static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final int DEFAULT_MAX_TOKENS = 4096;

    @Override
    public CalledApi calledApi() {
        return CalledApi.ANTHROPIC_MESSAGES;
    }

    @Override
    public CallOutcome execute(
            RestClient restClient,
            ObjectMapper objectMapper,
            ResolvedTarget target,
            ModelRequest request) {
        Map<String, Object> payload = buildPayload(target.model(), request);
        URI endpoint = ProviderHttpSupport.resolveVersionedPath(target.baseUrl(), "/messages");
        ProviderHttpSupport.RawHttpResponse response = ProviderHttpSupport.exchange(
                restClient.post()
                        .uri(endpoint)
                        .header("x-api-key", target.key().expose())
                        .header("anthropic-version", ANTHROPIC_VERSION)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(payload));
        if (response.status() < 200 || response.status() >= 300) {
            return ProviderHttpSupport.classifyHttpError(
                    response.status(), response.body(), objectMapper, target.key());
        }
        return parseResponse(response.status(), response.body(), objectMapper, target.model());
    }

    private static Map<String, Object> buildPayload(String model, ModelRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("max_tokens", DEFAULT_MAX_TOKENS);
        if (request instanceof ModelRequest.TextPrompt text) {
            if (text.systemPrompt() != null && !text.systemPrompt().isBlank()) {
                payload.put("system", text.systemPrompt());
            }
            payload.put("messages", List.of(Map.of("role", "user", "content", text.userPrompt())));
        } else if (request instanceof ModelRequest.ImagePrompt image) {
            if (image.systemPrompt() != null && !image.systemPrompt().isBlank()) {
                payload.put("system", image.systemPrompt());
            }
            String mime = (image.mimeType() == null || image.mimeType().isBlank())
                    ? "image/png"
                    : image.mimeType();
            String base64 = Base64.getEncoder().encodeToString(image.imageBytes());
            Map<String, Object> imageBlock = Map.of(
                    "type", "image",
                    "source", Map.of(
                            "type", "base64",
                            "media_type", mime,
                            "data", base64));
            Map<String, Object> textBlock = Map.of("type", "text", "text", image.userPrompt());
            payload.put("messages", List.of(Map.of("role", "user", "content", List.of(imageBlock, textBlock))));
        } else {
            throw new IllegalArgumentException(
                    "AnthropicAdapter does not accept " + request.getClass().getSimpleName());
        }
        return payload;
    }

    private static CallOutcome parseResponse(
            int status, String body, ObjectMapper objectMapper, String modelSent) {
        try {
            JsonNode root = objectMapper.readTree(body);
            String text = extractText(root);
            if (text == null || text.isBlank()) {
                return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Empty Anthropic response");
            }
            String modelReturned = UsageReader.modelReturned(root, modelSent);
            Usage usage = UsageReader.read(CalledApi.ANTHROPIC_MESSAGES, root);
            return new CallOutcome.Ok(text, modelReturned, usage);
        } catch (Exception ex) {
            return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Malformed Anthropic response");
        }
    }

    private static String extractText(JsonNode root) {
        JsonNode content = root.get("content");
        if (content != null && content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode block : content) {
                if ("text".equals(block.path("type").asText()) && block.path("text").isTextual()) {
                    sb.append(block.path("text").asText());
                }
            }
            return sb.toString();
        }
        return null;
    }
}
