package vn.unicom.thi360.ai.provider;

import java.util.List;
import java.util.Objects;
import vn.unicom.thi360.ai.domain.AiConfigValidator;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.shared.api.FieldError;
import vn.unicom.thi360.shared.api.ValidationException;

public final class AdapterRegistry {

    private static final OpenAiChatAdapter OPENAI_CHAT = new OpenAiChatAdapter();
    private static final OpenAiResponsesAdapter OPENAI_RESPONSES = new OpenAiResponsesAdapter();
    private static final AnthropicAdapter ANTHROPIC = new AnthropicAdapter();
    private static final OpenAiTranscriptionAdapter OPENAI_TRANSCRIPTION = new OpenAiTranscriptionAdapter();
    private static final ElevenLabsTranscriptionAdapter ELEVENLABS_TRANSCRIPTION = new ElevenLabsTranscriptionAdapter();

    private AdapterRegistry() {
    }

    public static ProviderAdapter of(ResolvedTarget target, ModelRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        return of(target, request.getClass());
    }

    public static ProviderAdapter of(
            ResolvedTarget target, Class<? extends ModelRequest> requestType) {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(requestType, "requestType must not be null");
        ProviderKind kind = Objects.requireNonNull(target.kind(), "target.kind must not be null");

        if (ModelRequest.AudioTranscription.class.isAssignableFrom(requestType)) {
            return switch (kind) {
                case ELEVENLABS -> ELEVENLABS_TRANSCRIPTION;
                case OPENAI, CUSTOM -> OPENAI_TRANSCRIPTION;
                case ANTHROPIC -> throw new ValidationException(
                        AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                        "Khối chuyển giọng nói không hỗ trợ nhà cung cấp Anthropic",
                        List.of(new FieldError(
                                "connections.STT",
                                AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED,
                                "Khối chuyển giọng nói không hỗ trợ nhà cung cấp Anthropic")));
            };
        }

        return switch (kind) {
            case ANTHROPIC -> ANTHROPIC;
            case OPENAI, CUSTOM -> target.style() == ApiStyle.RESPONSES
                    ? OPENAI_RESPONSES
                    : OPENAI_CHAT;
            case ELEVENLABS -> throw new IllegalArgumentException(
                    "ElevenLabs only supports AudioTranscription requests");
        };
    }
}
