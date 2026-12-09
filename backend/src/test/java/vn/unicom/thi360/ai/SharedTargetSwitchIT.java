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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.support.FakeAiProvider;

class SharedTargetSwitchIT extends AbstractIntegrationTest {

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
    void afterSavingNewMainBaseUrlAndKey_sharedVisionUsesNewTargetAndKey_ownSttKeepsOldTargetAndKey()
            throws Exception {
        String oldMainKey = "sk-test-old-main-" + UUID.randomUUID();
        String newMainKey = "sk-test-new-main-" + UUID.randomUUID();
        String ownSttKey = "sk-test-own-stt-" + UUID.randomUUID();

        try (FakeAiProvider oldProvider = new FakeAiProvider();
                FakeAiProvider newProvider = new FakeAiProvider()) {
            oldProvider.expectKey(ownSttKey)
                    .transcriptionReply("The library opens at 9:30 on Monday.", "whisper-old", null, null, null, null);
            newProvider.expectKey(newMainKey)
                    .chatReply("x + 7 = 12, x = 5", "gpt-new", 20, 4);

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 0,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", oldProvider.baseUrl(), oldMainKey, "gpt-old"),
                                            "VISION", conn("SHARED", true, null, null, null, null, "gpt-old"),
                                            "STT", conn("OWN", true, "CUSTOM", null, oldProvider.baseUrl(), ownSttKey, "whisper-old"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(1));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "role", "MAIN",
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", newProvider.baseUrl(), "", "gpt-new"))))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));
            assertThat(newProvider.requestCount()).isZero();

            mockMvc.perform(put("/api/v1/admin/ai/config")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of(
                                    "version", 1,
                                    "enabled", true,
                                    "connections", Map.of(
                                            "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", newProvider.baseUrl(), newMainKey, "gpt-new"),
                                            "VISION", conn("SHARED", true, null, null, null, null, "gpt-new"))))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.version").value(2));

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "VISION"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(newProvider.requests()).hasSize(1);
            assertThat(newProvider.lastRequest().authorization()).isEqualTo("Bearer " + newMainKey);
            assertThat(newProvider.lastRequest().bodyAsText()).contains("\"image_url\"");
            assertThat(oldProvider.requestCount()).isZero();

            mockMvc.perform(post("/api/v1/admin/ai/config/test")
                            .with(asPlatformAdmin())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("role", "STT"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.ok").value(true));

            assertThat(oldProvider.requests()).hasSize(1);
            assertThat(oldProvider.lastRequest().path()).endsWith("/audio/transcriptions");
            assertThat(oldProvider.lastRequest().authorization()).isEqualTo("Bearer " + ownSttKey);
            assertThat(newProvider.requests()).hasSize(1);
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
