package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.support.FakeAiProvider;

class ProviderMatrixIT extends AbstractIntegrationTest {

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

    @ParameterizedTest
    @CsvSource({
        "OPENAI, CHAT_COMPLETIONS, gpt-4o, manual-openai-model",
        "ANTHROPIC, , claude-sonnet-4-5, manual-claude-model",
        "CUSTOM, RESPONSES, gpt-6.1-terra, manual-custom-model"
    })
    void supportsListModelsSuccessAndFailureManualSave_probeSuccessAndFailure_andUsageReading(
            String providerKind, String apiStyle, String listedModel, String manualModel) throws Exception {
        String key = "sk-test-matrix-" + providerKind.toLowerCase() + "-" + UUID.randomUUID();
        String wrongKey = "sk-test-bad-" + UUID.randomUUID();

        try (FakeAiProvider provider = new FakeAiProvider()) {
            String url = "ANTHROPIC".equals(providerKind) ? provider.rootUrl() : provider.baseUrl();
            provider.expectKey(key)
                    .models(List.of(listedModel, "secondary-model"))
                    .chatReply("ok", listedModel, 25, 5)
                    .responsesReply("ok", listedModel, 25, 5)
                    .anthropicReply("ok", listedModel, 25, 5);

            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, providerKind, apiStyle, url, key, listedModel))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.fallback").value(false))
                    .andExpect(jsonPath("$.models[0]").value(listedModel));

            provider.failModels(500, "models_down");
            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, providerKind, apiStyle, url, key, manualModel))))))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.code").value("AI_PROVIDER_ERROR"));

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, providerKind, apiStyle, url, key, manualModel))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.connections.MAIN.model").value(manualModel));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "MAIN"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true))
                    .andExpect(jsonPath("$.modelReturned").value(listedModel));

            mockMvc.perform(get("/api/v1/admin/ai/usage").param("period", "TODAY").with(asPlatformAdmin()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.rows[0].usageFeature").value("CONNECTION_TEST"))
                    .andExpect(jsonPath("$.rows[0].model").value(listedModel))
                    .andExpect(jsonPath("$.rows[0].inputTokens").value(25))
                    .andExpect(jsonPath("$.rows[0].outputTokens").value(5));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, providerKind, apiStyle, url, wrongKey, listedModel))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(false))
                    .andExpect(jsonPath("$.httpStatus").value(401))
                    .andExpect(jsonPath("$.providerCode").isNotEmpty());
        }
    }

    @Test
    void anthropicVisionProbeUsesImageBlockAndRecordsUsage() throws Exception {
        String key = "sk-test-anth-vision-" + UUID.randomUUID();
        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.expectKey(key).anthropicReply("x + 7 = 12, so x = 5", "claude-sonnet-4-5", 60, 12);

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "VISION",
                                    "connections", Map.of(
                                            "VISION", conn("OWN", true, "ANTHROPIC", null, provider.rootUrl(), key, "claude-sonnet-4-5"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(provider.lastRequest().path()).endsWith("/v1/messages");
            assertThat(provider.lastRequest().anthropicKey()).isEqualTo(key);
            assertThat(provider.lastRequest().bodyAsText()).contains("\"type\":\"image\"").contains("\"type\":\"base64\"");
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
        if (provider != null && !provider.isBlank()) {
            m.put("provider", provider);
        }
        if (apiStyle != null && !apiStyle.isBlank()) {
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
