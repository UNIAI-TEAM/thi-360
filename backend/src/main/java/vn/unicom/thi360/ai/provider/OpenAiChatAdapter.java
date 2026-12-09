package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.Usage;

public final class OpenAiChatAdapter implements ProviderAdapter {

    @Override
    public CalledApi calledApi() {
        return CalledApi.CHAT_COMPLETIONS;
    }

    @Override
    public CallOutcome execute(
            RestClient restClient,
            ObjectMapper objectMapper,
            ResolvedTarget target,
            ModelRequest request) {
        Map<String, Object> payload = buildPayload(target.model(), request);
        URI endpoint = ProviderHttpSupport.resolvePath(target.baseUrl(), "/chat/completions");
        ProviderHttpSupport.RawHttpResponse response = ProviderHttpSupport.exchange(
                restClient.post()
                        .uri(endpoint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + target.key().expose())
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
        List<Map<String, Object>> messages = new ArrayList<>();
        if (request instanceof ModelRequest.TextPrompt text) {
            if (text.systemPrompt() != null && !text.systemPrompt().isBlank()) {
                messages.add(Map.of("role", "system", "content", text.systemPrompt()));
            }
            messages.add(Map.of("role", "user", "content", text.userPrompt()));
        } else if (request instanceof ModelRequest.ImagePrompt image) {
            if (image.systemPrompt() != null && !image.systemPrompt().isBlank()) {
                messages.add(Map.of("role", "system", "content", image.systemPrompt()));
            }
            String mime = (image.mimeType() == null || image.mimeType().isBlank())
                    ? "image/png"
                    : image.mimeType();
            String dataUrl = "data:" + mime + ";base64,"
                    + Base64.getEncoder().encodeToString(image.imageBytes());
            List<Map<String, Object>> content = List.of(
                    Map.of("type", "text", "text", image.userPrompt()),
                    Map.of("type", "image_url", "image_url", Map.of("url", dataUrl)));
            messages.add(Map.of("role", "user", "content", content));
        } else {
            throw new IllegalArgumentException(
                    "OpenAiChatAdapter does not accept " + request.getClass().getSimpleName());
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        payload.put("messages", messages);
        return payload;
    }

    private static CallOutcome parseResponse(
            int status, String body, ObjectMapper objectMapper, String modelSent) {
        try {
            JsonNode root = objectMapper.readTree(body);
            String text = extractText(root);
            if (text == null || text.isBlank()) {
                return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Empty chat response");
            }
            String modelReturned = UsageReader.modelReturned(root, modelSent);
            Usage usage = UsageReader.read(CalledApi.CHAT_COMPLETIONS, root);
            return new CallOutcome.Ok(text, modelReturned, usage);
        } catch (Exception ex) {
            return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Malformed chat response");
        }
    }

    private static String extractText(JsonNode root) {
        JsonNode content = root.path("choices").path(0).path("message").path("content");
        if (content.isTextual()) {
            return content.asText();
        }
        if (content.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode part : content) {
                if ("text".equals(part.path("type").asText()) && part.path("text").isTextual()) {
                    sb.append(part.path("text").asText());
                }
            }
            return sb.toString();
        }
        return null;
    }
}
