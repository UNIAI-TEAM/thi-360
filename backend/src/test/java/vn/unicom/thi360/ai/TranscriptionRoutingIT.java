package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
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
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.support.FakeAiProvider;

class TranscriptionRoutingIT extends AbstractIntegrationTest {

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
    void routesOpenAiAndCustomToAudioTranscriptions_elevenLabsToSpeechToText_neverSendsAudioToChat_andRejectsAnthropic()
            throws Exception {
        String openAiKey = "sk-test-openai-stt-" + UUID.randomUUID();
        String customKey = "sk-test-custom-stt-" + UUID.randomUUID();
        String elevenKey = "sk-test-eleven-stt-" + UUID.randomUUID();
        byte[] sampleMp3 = readResource("ai/audio/silence-42s.mp3");

        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.transcriptionReply("The library opens at 9:30 on Monday.", "whisper-1", null, null, null, null)
                    .elevenLabsReply("The library opens at 9:30 on Monday.", "scribe_v2", 42);

            ModelRequest.AudioTranscription audioReq =
                    new ModelRequest.AudioTranscription(sampleMp3, "audio/mpeg", "sample.mp3");

            CallOutcome openAiOut = modelGateway.call(
                    new ResolvedTarget(ProviderKind.OPENAI, null, URI.create(provider.baseUrl()), new SecretKey(openAiKey), "whisper-1"),
                    audioReq,
                    Duration.ofSeconds(10));
            assertThat(openAiOut).isInstanceOf(CallOutcome.Ok.class);
            assertThat(((CallOutcome.Ok) openAiOut).text()).isEqualTo("The library opens at 9:30 on Monday.");
            assertThat(provider.lastRequest().path()).endsWith("/audio/transcriptions");

            CallOutcome customOut = modelGateway.call(
                    new ResolvedTarget(ProviderKind.CUSTOM, null, URI.create(provider.baseUrl()), new SecretKey(customKey), "whisper-1"),
                    audioReq,
                    Duration.ofSeconds(10));
            assertThat(customOut).isInstanceOf(CallOutcome.Ok.class);
            assertThat(((CallOutcome.Ok) customOut).text()).isEqualTo("The library opens at 9:30 on Monday.");
            assertThat(provider.lastRequest().path()).endsWith("/audio/transcriptions");

            CallOutcome elevenOut = modelGateway.call(
                    new ResolvedTarget(ProviderKind.ELEVENLABS, null, URI.create(provider.rootUrl()), new SecretKey(elevenKey), "scribe_v2"),
                    audioReq,
                    Duration.ofSeconds(10));
            assertThat(elevenOut).isInstanceOf(CallOutcome.Ok.class);
            assertThat(((CallOutcome.Ok) elevenOut).text()).isEqualTo("The library opens at 9:30 on Monday.");
            assertThat(provider.lastRequest().path()).endsWith("/v1/speech-to-text");
            assertThat(provider.lastRequest().elevenLabsKey()).isEqualTo(elevenKey);

            assertThat(provider.requests())
                    .noneSatisfy(r -> assertThat(r.path()).endsWith("/chat/completions"))
                    .noneSatisfy(r -> assertThat(r.path()).endsWith("/responses"))
                    .noneSatisfy(r -> assertThat(r.path()).endsWith("/messages"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "STT",
                                    "connections", Map.of(
                                            "STT", conn("OWN", true, "ANTHROPIC", null, provider.rootUrl(), customKey, "claude"))))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_STT_PROVIDER_UNSUPPORTED"));

            MvcResult putRes = mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), customKey, "gpt-6.1-terra"),
                                            "VISION", conn("SHARED", true, null, null, null, null, "gpt-6.1-terra"),
                                            "STT", conn("OWN", true, "ELEVENLABS", null, provider.rootUrl(), elevenKey, "scribe_v2"))))))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(putRes.getResponse().getContentAsString())
                    .doesNotContain(customKey)
                    .doesNotContain(elevenKey);

            MvcResult getRes = mockMvc.perform(get("/api/v1/admin/ai/config").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andReturn();
            assertThat(getRes.getResponse().getContentAsString())
                    .doesNotContain(customKey)
                    .doesNotContain(elevenKey);

            MvcResult probeRes = mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "STT"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andReturn();
            assertThat(probeRes.getResponse().getContentAsString()).doesNotContain(elevenKey);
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
