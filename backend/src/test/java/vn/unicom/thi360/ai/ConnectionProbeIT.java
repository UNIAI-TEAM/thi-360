package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.support.FakeAiProvider;

@ExtendWith(OutputCaptureExtension.class)
class ConnectionProbeIT extends AbstractIntegrationTest {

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
    void wrongKeyReturnsProviderCode_keepsConfigUnchanged_andSanitizesEchoedKeyFromResponseAndLogs(
            CapturedOutput output) throws Exception {
        String validKey = "sk-test-valid-" + UUID.randomUUID();
        String wrongKey = "sk-test-wrong-" + UUID.randomUUID() + "-echo";

        try (FakeAiProvider provider = new FakeAiProvider()) {
            provider.expectKey(validKey).echoAuthHeaderOnError(true);

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), validKey, "gpt-6.1-terra"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            String savedKeyEnc = jdbcTemplate.queryForObject(
                    "SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class);

            MvcResult probeRes = mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), wrongKey, "gpt-6.1-terra"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(false))
                    .andExpect(jsonPath("$.httpStatus").value(401))
                    .andExpect(jsonPath("$.providerCode").value("invalid_api_key"))
                    .andReturn();

            String responseBody = probeRes.getResponse().getContentAsString();
            assertThat(responseBody).doesNotContain(wrongKey).doesNotContain("sk-test-");

            MvcResult modelsRes = mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", provider.baseUrl(), wrongKey, "gpt-6.1-terra"))))))
                    .andExpect(status().isBadGateway())
                    .andExpect(jsonPath("$.code").value("AI_PROVIDER_ERROR"))
                    .andReturn();

            assertThat(modelsRes.getResponse().getContentAsString())
                    .contains("401")
                    .contains("invalid_api_key")
                    .doesNotContain(wrongKey)
                    .doesNotContain("sk-test-");

            assertThat(jdbcTemplate.queryForObject("SELECT version FROM ai.config WHERE id = 1", Long.class))
                    .isEqualTo(1L);
            assertThat(jdbcTemplate.queryForObject("SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class))
                    .isEqualTo(savedKeyEnc);

            assertThat(output.getAll())
                    .doesNotContain(validKey)
                    .doesNotContain(wrongKey)
                    .doesNotContain("sk-test-");
        }
    }

    @Test
    void sttSharedWithAnthropicMainRejectedOnModelsAndProbe_andChangedBaseUrlWithoutKeySendsZeroRequests()
            throws Exception {
        String oldKey = "sk-test-old-" + UUID.randomUUID();
        String anthropicKey = "sk-test-anth-" + UUID.randomUUID();

        try (FakeAiProvider oldProvider = new FakeAiProvider();
                FakeAiProvider newProvider = new FakeAiProvider()) {
            oldProvider.expectKey(oldKey);
            newProvider.expectKey("sk-test-other");

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", oldProvider.baseUrl(), oldKey, "gpt-6.1-terra"),
                                            "STT", conn("SHARED", true, null, null, null, null, "whisper-1"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            String anthropicForm = objectMapper.writeValueAsString(Map.of(
                    "role", "MAIN",
                    "connections", Map.of(
                            "MAIN", conn("OWN", true, "ANTHROPIC", null, newProvider.rootUrl(), anthropicKey, "claude-sonnet-4-5"))));

            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(anthropicForm))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_STT_PROVIDER_UNSUPPORTED"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(anthropicForm))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_STT_PROVIDER_UNSUPPORTED"));

            String changedUrlNoKey = objectMapper.writeValueAsString(Map.of(
                    "role", "MAIN",
                    "connections", Map.of(
                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", newProvider.baseUrl(), "", "gpt-6.1-terra"))));

            mockMvc.perform(post("/api/v1/admin/ai/config/models")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(changedUrlNoKey))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(changedUrlNoKey))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));

            assertThat(newProvider.requestCount()).isZero();
            assertThat(oldProvider.requestCount()).isZero();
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
