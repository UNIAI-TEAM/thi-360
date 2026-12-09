package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.support.FakeAiProvider.RecordedRequest;

class ElevenLabsAdapterIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ModelGateway modelGateway;

    @BeforeEach
    @AfterEach
    void resetAiTables() {
        jdbcTemplate.update("DELETE FROM ai.model_call");
        jdbcTemplate.update("UPDATE ai.config SET enabled = false, version = 0, updated_by = NULL WHERE id = 1");
        jdbcTemplate.update(
                """
                UPDATE ai.connection
                SET enabled = false,
                    mode = CASE WHEN role = 'MAIN' THEN 'OWN' ELSE 'SHARED' END,
                    provider = NULL,
                    api_style = NULL,
                    base_url = NULL,
                    key_enc = NULL,
                    key_last4 = NULL,
                    model = NULL,
                    models = '[]'::jsonb,
                    models_loaded_at = NULL
                """);
    }

    @Test
    void sameUrlCustomToElevenLabsRequiresNewKey_sendsXiApiKeyAndMultipartFileModelId_fallbackListAndEmptyTextInvalidResult()
            throws Exception {
        String mainKey = "sk-test-main-" + UUID.randomUUID();
        String oldCustomSttKey = "sk-test-old-custom-stt-" + UUID.randomUUID();
        String newElevenKey = "sk-test-new-eleven-" + UUID.randomUUID();

        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.failModels(404, "not_found")
                    .expectKey(newElevenKey)
                    .elevenLabsReply("The library opens at 9:30 on Monday.", "scribe_v2", 3);

            String sameUrl = provider.rootUrl();

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), mainKey, "gpt-6.1-terra"),
                                            "STT", conn("OWN", true, "CUSTOM", null, sameUrl, oldCustomSttKey, "whisper-1"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "STT",
                                    "connections", Map.of(
                                            "STT", conn("OWN", true, "ELEVENLABS", null, sameUrl, "", "scribe_v2"))))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));
            assertThat(provider.requestCount()).isZero();

            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "STT",
                                    "connections", Map.of(
                                            "STT", conn("OWN", true, "ELEVENLABS", null, sameUrl, newElevenKey, "scribe_v2"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.fallback").value(true))
                    .andExpect(jsonPath("$.models[0]").value("scribe_v2"))
                    .andExpect(jsonPath("$.models[1]").value("scribe_v1"));

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 1,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "STT", conn("OWN", true, "ELEVENLABS", null, sameUrl, newElevenKey, "scribe_v2_custom"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections.STT.provider").value("ELEVENLABS"))
                    .andExpect(jsonPath("$.connections.STT.model").value("scribe_v2_custom"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "STT"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(provider.requests()).hasSize(1);
            RecordedRequest sttReq = provider.lastRequest();
            assertThat(sttReq.path()).endsWith("/v1/speech-to-text");
            assertThat(sttReq.elevenLabsKey()).isEqualTo(newElevenKey);
            assertThat(sttReq.authorization()).isNull();
            assertThat(sttReq.contentType()).contains("multipart/form-data");
            String multipartText = sttReq.bodyAsText();
            assertThat(multipartText).contains("name=\"file\"");
            assertThat(multipartText).contains("name=\"model_id\"");
            assertThat(multipartText).contains("scribe_v2_custom");

            provider.elevenLabsReply("", "scribe_v2", 3);
            byte[] sampleMp3 = readResource("ai/audio/silence-42s.mp3");
            CallOutcome emptyOut = modelGateway.call(
                    new ResolvedTarget(ProviderKind.ELEVENLABS, null, URI.create(sameUrl), new SecretKey(newElevenKey), "scribe_v2"),
                    new ModelRequest.AudioTranscription(sampleMp3, "audio/mpeg", "clip.mp3"),
                    Duration.ofSeconds(10));
            assertThat(emptyOut).isInstanceOf(CallOutcome.Fatal.class);
            assertThat(((CallOutcome.Fatal) emptyOut).outcome()).isEqualTo("INVALID_RESULT");

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "STT"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(false))
                    .andExpect(jsonPath("$.providerCode").value("INVALID_RESULT"));
        }
    }

    private static byte[] readResource(String path) throws Exception {
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            return in.readAllBytes();
        }
    }

    private static Map<String, Object> conn(
            String mode,
            boolean enabled,
            String provider,
            String apiStyle,
            String baseUrl,
            String apiKey,
            String model) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", mode);
        m.put("enabled", enabled);
        if (provider != null) {
            m.put("provider", provider);
        }
        if (apiStyle != null) {
            m.put("apiStyle", apiStyle);
        }
        if (baseUrl != null) {
            m.put("baseUrl", baseUrl);
        }
        if (apiKey != null) {
            m.put("apiKey", apiKey);
        }
        if (model != null) {
            m.put("model", model);
        }
        return m;
    }
}
