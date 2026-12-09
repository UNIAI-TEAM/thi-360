package vn.unicom.thi360.ai.provider;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.Usage;

public final class OpenAiTranscriptionAdapter implements ProviderAdapter {

    private static final MediaType DEFAULT_AUDIO_MEDIA_TYPE = MediaType.parseMediaType("audio/mpeg");

    @Override
    public CalledApi calledApi() {
        return CalledApi.AUDIO_TRANSCRIPTIONS;
    }

    @Override
    public CallOutcome execute(
            RestClient restClient,
            ObjectMapper objectMapper,
            ResolvedTarget target,
            ModelRequest request) {
        if (!(request instanceof ModelRequest.AudioTranscription audio)) {
            throw new IllegalArgumentException(
                    "OpenAiTranscriptionAdapter requires AudioTranscription, got "
                            + request.getClass().getSimpleName());
        }
        String fileName = (audio.fileName() == null || audio.fileName().isBlank())
                ? "audio.mp3"
                : audio.fileName();
        MediaType partType = ProviderHttpSupport.parseMediaTypeOrDefault(
                audio.mimeType(), DEFAULT_AUDIO_MEDIA_TYPE);

        MultipartBodyBuilder multipart = new MultipartBodyBuilder();
        multipart.part("file", ProviderHttpSupport.namedResource(audio.audioBytes(), fileName))
                .filename(fileName)
                .contentType(partType);
        multipart.part("model", target.model());

        URI endpoint = ProviderHttpSupport.resolvePath(target.baseUrl(), "/audio/transcriptions");
        ProviderHttpSupport.RawHttpResponse response = ProviderHttpSupport.exchange(
                restClient.post()
                        .uri(endpoint)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + target.key().expose())
                        .contentType(MediaType.MULTIPART_FORM_DATA)
                        .accept(MediaType.APPLICATION_JSON)
                        .body(multipart.build()));
        if (response.status() < 200 || response.status() >= 300) {
            return ProviderHttpSupport.classifyHttpError(
                    response.status(), response.body(), objectMapper, target.key());
        }
        return parseResponse(response.status(), response.body(), objectMapper, target.model());
    }

    private static CallOutcome parseResponse(
            int status, String body, ObjectMapper objectMapper, String modelSent) {
        try {
            JsonNode root = objectMapper.readTree(body);
            JsonNode textNode = root.get("text");
            if (textNode == null || !textNode.isTextual() || textNode.asText().isBlank()) {
                return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Empty transcription text");
            }
            String modelReturned = UsageReader.modelReturned(root, modelSent);
            Usage usage = UsageReader.read(CalledApi.AUDIO_TRANSCRIPTIONS, root);
            return new CallOutcome.Ok(textNode.asText(), modelReturned, usage);
        } catch (Exception ex) {
            return new CallOutcome.Fatal("INVALID_RESULT", status, "INVALID_RESULT", "Malformed transcription response");
        }
    }
}
