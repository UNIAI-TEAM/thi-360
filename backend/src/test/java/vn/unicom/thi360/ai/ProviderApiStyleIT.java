package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.support.FakeAiProvider.RecordedRequest;

class ProviderApiStyleIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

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
    void customResponsesCallsResponsesAndReadsInputOutputTokens_thenSwitchToChatWithoutKeyCallsChatAndReadsPromptCompletion()
            throws Exception {
        String rawKey = "sk-test-style-" + UUID.randomUUID() + "-1a2b";
        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.expectKey(rawKey)
                    .responsesReply("x + 7 = 12, x = 5", "gpt-6.1-terra", 33, 7)
                    .chatReply("x + 7 = 12, x = 5", "gpt-6.1-terra", 44, 9);

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "RESPONSES", provider.baseUrl(), rawKey, "gpt-6.1-terra"),
                                            "VISION", conn("SHARED", true, null, null, null, null, "gpt-6.1-terra"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "MAIN"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.modelReturned").value("gpt-6.1-terra"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "VISION"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(provider.requests()).hasSize(2);
            assertThat(provider.requests()).allSatisfy(req -> assertThat(req.path()).endsWith("/responses"));
            assertThat(provider.requests().get(1).bodyAsText()).contains("\"input_image\"").contains("data:image/png;base64,");
            assertThat(provider.requests()).noneSatisfy(req -> assertThat(req.path()).endsWith("/chat/completions"));

            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.rows[0].calls").value(2))
                    .andExpect(jsonPath("$.rows[0].inputTokens").value(66))
                    .andExpect(jsonPath("$.rows[0].outputTokens").value(14));

            jdbcTemplate.update("DELETE FROM ai.model_call");
            provider.clearRequests();

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 1,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), "", "gpt-6.1-terra"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(2))
                    .andExpect(jsonPath("$.connections.MAIN.apiStyle").value("CHAT_COMPLETIONS"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "MAIN"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "VISION"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(provider.requests()).hasSize(2);
            assertThat(provider.requests()).allSatisfy(req -> assertThat(req.path()).endsWith("/chat/completions"));
            assertThat(provider.requests().get(1).bodyAsText()).contains("\"image_url\"").contains("data:image/png;base64,");

            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.rows[0].calls").value(2))
                    .andExpect(jsonPath("$.rows[0].inputTokens").value(88))
                    .andExpect(jsonPath("$.rows[0].outputTokens").value(18));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "ANTHROPIC", "RESPONSES", provider.rootUrl(), rawKey, "claude-sonnet-4-5"))))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    void separateVisionResponsesVsSharedVisionChat_andSharedSttIgnoresMainResponsesStyle() throws Exception {
        String mainKey = "sk-test-main-" + UUID.randomUUID();
        String visionKey = "sk-test-vision-" + UUID.randomUUID();

        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider visionProvider = new FakeAiProvider()) {
            mainProvider.expectKey(mainKey)
                    .chatReply("x + 7 = 12, x = 5", "main-chat-model", 15, 4)
                    .responsesReply("ok", "main-resp-model", 15, 4)
                    .transcriptionReply("The library opens at 9:30 on Monday.", "whisper-1", null, null, null, null);
            visionProvider.expectKey(visionKey)
                    .responsesReply("x + 7 = 12, x = 5", "vision-resp-model", 20, 5);

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", mainProvider.baseUrl(), mainKey, "main-chat-model"),
                                            "VISION", conn("OWN", true, "CUSTOM", "RESPONSES", visionProvider.baseUrl(), visionKey, "vision-resp-model"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "VISION"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "MAIN"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(visionProvider.requests()).hasSize(1);
            RecordedRequest visionReq = visionProvider.lastRequest();
            assertThat(visionReq.path()).endsWith("/responses");
            assertThat(visionReq.authorization()).isEqualTo("Bearer " + visionKey);
            assertThat(visionReq.bodyAsText()).contains("\"input_image\"");

            assertThat(mainProvider.requests()).hasSize(1);
            assertThat(mainProvider.lastRequest().path()).endsWith("/chat/completions");

            mainProvider.clearRequests();
            visionProvider.clearRequests();

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 1,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "VISION", conn("SHARED", true, null, null, null, null, "main-chat-model"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(2));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "VISION"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(visionProvider.requestCount()).isZero();
            assertThat(mainProvider.requests()).hasSize(1);
            assertThat(mainProvider.lastRequest().path()).endsWith("/chat/completions");
            assertThat(mainProvider.lastRequest().bodyAsText()).contains("\"image_url\"");

            mainProvider.clearRequests();
            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 2,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "RESPONSES", mainProvider.baseUrl(), "", "main-resp-model"),
                                            "STT", conn("SHARED", true, null, null, null, null, "whisper-1"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(3));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "STT"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(mainProvider.requests()).hasSize(1);
            assertThat(mainProvider.lastRequest().path()).endsWith("/audio/transcriptions");
            assertThat(mainProvider.lastRequest().contentType()).contains("multipart/form-data");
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
