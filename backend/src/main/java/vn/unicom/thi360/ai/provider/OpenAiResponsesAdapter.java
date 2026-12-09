package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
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

public final class OpenAiResponsesAdapter implements ProviderAdapter {

    @Override
    public CalledApi calledApi() {
        return CalledApi.RESPONSES;
    }

    @Override
    public CallOutcome execute(
            RestClient restClient,
            ObjectMapper objectMapper,
            ResolvedTarget target,
            ModelRequest request) {
        Map<String, Object> payload = buildPayload(target.model(), request);
        URI endpoint = ProviderHttpSupport.resolvePath(target.baseUrl(), "/responses");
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
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("model", model);
        if (request instanceof ModelRequest.TextPrompt text) {
            if (text.systemPrompt() != null && !text.systemPrompt().isBlank()) {
                payload.put("instructions", text.systemPrompt());
            }
            payload.put("input", text.userPrompt());
        } else if (request instanceof ModelRequest.ImagePrompt image) {
            if (image.systemPrompt() != null && !image.systemPrompt().isBlank()) {
                payload.put("instructions", image.systemPrompt());
            }
            String mime = (image.mimeType() == null || image.mimeType().isBlank())
                    ? "image/png"
                    : image.mimeType();
            String dataUrl = "data:" + mime + ";base64,"
                    + Base64.getEncoder().encodeToString(image.imageBytes());
            List<Map<String, Object>> content = List.of(
                    Map.of("type", "input_text", "text", image.userPrompt()),
                    Map.of("type", "input_image", "image_url", dataUrl));
            payload.put("input", List.of(Map.of("role", "user", "content", content)));
        } else {
            throw new IllegalArgumentException(
                    "OpenAiResponsesAdapter does not accept " + request.getClass().getSimpleName());
        }
        return payload;
    }

    private static CallOutcome parseResponse(
            int status, String body, ObjectMapper objectMapper, String modelSent) {
        try {
            JsonNode root = objectMapper.readTree(body);
            String text = extractText(root);
            if (text == null || text.isBlank()) {
                return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Empty responses output");
            }
            String modelReturned = UsageReader.modelReturned(root, modelSent);
            Usage usage = UsageReader.read(CalledApi.RESPONSES, root);
            return new CallOutcome.Ok(text, modelReturned, usage);
        } catch (Exception ex) {
            return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Malformed responses output");
        }
    }

    private static String extractText(JsonNode root) {
        JsonNode direct = root.get("output_text");
        if (direct != null && direct.isTextual() && !direct.asText().isBlank()) {
            return direct.asText();
        }
        JsonNode output = root.get("output");
        if (output != null && output.isArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonNode item : output) {
                JsonNode content = item.get("content");
                if (content != null && content.isArray()) {
                    for (JsonNode part : content) {
                        String type = part.path("type").asText();
                        if (("output_text".equals(type) || "text".equals(type))
                                && part.path("text").isTextual()) {
                            sb.append(part.path("text").asText());
                        }
                    }
                }
            }
            return sb.toString();
        }
        return null;
    }
}
