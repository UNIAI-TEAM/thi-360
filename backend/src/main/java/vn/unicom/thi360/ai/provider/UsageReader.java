package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Objects;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.Usage;

public final class UsageReader {

    private UsageReader() {
    }

    public static Usage read(CalledApi api, JsonNode root) {
        Objects.requireNonNull(api, "api must not be null");
        if (root == null || root.isMissingNode() || root.isNull()) {
            return null;
        }
        JsonNode usage = root.path("usage");
        if (usage.isMissingNode() || !usage.isObject()) {
            return null;
        }
        return switch (api) {
            case CHAT_COMPLETIONS -> readPair(usage, "prompt_tokens", "completion_tokens");
            case RESPONSES, ANTHROPIC_MESSAGES -> readPair(usage, "input_tokens", "output_tokens");
            case AUDIO_TRANSCRIPTIONS -> readAudioTranscriptionUsage(usage);
            case ELEVENLABS_STT -> null;
        };
    }

    public static String modelReturned(JsonNode root, String modelSent) {
        if (root != null && root.isObject()) {
            String model = textOrNull(root.get("model"));
            if (model != null) {
                return model;
            }
            String modelId = textOrNull(root.get("model_id"));
            if (modelId != null) {
                return modelId;
            }
        }
        return modelSent;
    }

    private static Usage readAudioTranscriptionUsage(JsonNode usage) {
        String type = textOrNull(usage.get("type"));
        if (!"tokens".equals(type)) {
            return null;
        }
        return readPair(usage, "input_tokens", "output_tokens");
    }

    private static Usage readPair(JsonNode usage, String inputField, String outputField) {
        Long input = nonNegativeLong(usage.get(inputField));
        Long output = nonNegativeLong(usage.get(outputField));
        if (input == null || output == null) {
            return null;
        }
        return new Usage(input, output);
    }

    private static Long nonNegativeLong(JsonNode node) {
        if (node == null || !node.isIntegralNumber()) {
            return null;
        }
        long val = node.asLong();
        return val >= 0L ? val : null;
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
