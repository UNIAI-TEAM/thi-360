package vn.unicom.thi360.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.AiConfigService;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

@ExtendWith(OutputCaptureExtension.class)
class AiConfigApiIT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AiSecretCipher secretCipher;

    @Autowired
    private OutboxRelay outboxRelay;

    @BeforeEach
    @AfterEach
    void resetAiConfig() {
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
    void saveCustomConfig_encryptsKeyInDb_returnsOnlyLast4_andNeverLeaksKeyInResponsesOrLogs(
            CapturedOutput output) throws Exception {
        String rawKey = "sk-test-" + UUID.randomUUID() + "-3f9a";
        String body = objectMapper.writeValueAsString(Map.of(
                "version", 0,
                "enabled", true,
                "connections", Map.of(
                        "MAIN", Map.of(
                                "enabled", true,
                                "mode", "OWN",
                                "provider", "CUSTOM",
                                "apiStyle", "RESPONSES",
                                "baseUrl", "https://customlocal.example.test/v1",
                                "apiKey", rawKey,
                                "model", "gpt-6.1-terra"))));

        MvcResult putRes = mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.connections.MAIN.provider").value("CUSTOM"))
                .andExpect(jsonPath("$.connections.MAIN.apiStyle").value("RESPONSES"))
                .andExpect(jsonPath("$.connections.MAIN.baseUrl").value("https://customlocal.example.test/v1"))
                .andExpect(jsonPath("$.connections.MAIN.model").value("gpt-6.1-terra"))
                .andExpect(jsonPath("$.connections.MAIN.hasKey").value(true))
                .andExpect(jsonPath("$.connections.MAIN.keyLast4").value("3f9a"))
                .andReturn();

        assertThat(putRes.getResponse().getContentAsString()).doesNotContain(rawKey);

        MvcResult getRes = mockMvc.perform(get("/api/v1/admin/ai/config").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.connections.MAIN.model").value("gpt-6.1-terra"))
                .andExpect(jsonPath("$.connections.MAIN.keyLast4").value("3f9a"))
                .andReturn();

        assertThat(getRes.getResponse().getContentAsString()).doesNotContain(rawKey);

        String storedKeyEnc = jdbcTemplate.queryForObject(
                "SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class);
        assertThat(storedKeyEnc).isNotBlank().isNotEqualTo(rawKey).doesNotContain(rawKey);
        assertThat(secretCipher.decrypt(storedKeyEnc).expose()).isEqualTo(rawKey);

        assertThat(output.getAll()).doesNotContain("sk-test-");
    }

    @Test
    void keyChangeRules_andSttCustomToElevenLabsSameUrlWithoutKeyKeepsDbUnchanged(CapturedOutput output)
            throws Exception {
        String mainKey = "sk-test-" + UUID.randomUUID() + "-a1b2";
        String sttKey = "sk-test-" + UUID.randomUUID() + "-c3d4";

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 0,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "RESPONSES", "https://relay.example.test/v1", mainKey, "gpt-6.1-terra"),
                                        "STT", conn("OWN", true, "CUSTOM", null, "https://stt-same.example.test", sttKey, "whisper-1"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        String originalMainEnc = jdbcTemplate.queryForObject(
                "SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class);
        String originalSttEnc = jdbcTemplate.queryForObject(
                "SELECT key_enc FROM ai.connection WHERE role = 'STT'", String.class);

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 1,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", "https://relay.example.test/v1", "", "gpt-6.1-terra"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.connections.MAIN.apiStyle").value("CHAT_COMPLETIONS"))
                .andExpect(jsonPath("$.connections.MAIN.keyLast4").value("a1b2"));

        assertThat(jdbcTemplate.queryForObject("SELECT key_enc FROM ai.connection WHERE role = 'MAIN'", String.class))
                .isEqualTo(originalMainEnc);

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 2,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", "https://other.example.test/v1", "", "gpt-6.1-terra"))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 2,
                                "enabled", true,
                                "connections", Map.of(
                                        "STT", conn("OWN", true, "ELEVENLABS", null, "https://stt-same.example.test", "", "scribe_v2"))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AI_KEY_REQUIRED"));

        assertThat(jdbcTemplate.queryForObject("SELECT version FROM ai.config WHERE id = 1", Long.class))
                .isEqualTo(2L);
        assertThat(jdbcTemplate.queryForObject("SELECT provider FROM ai.connection WHERE role = 'STT'", String.class))
                .isEqualTo("CUSTOM");
        assertThat(jdbcTemplate.queryForObject("SELECT key_enc FROM ai.connection WHERE role = 'STT'", String.class))
                .isEqualTo(originalSttEnc);
        assertThat(output.getAll()).doesNotContain("sk-test-");
    }

    @Test
    void twoAdminsSavingFromSameVersion_secondReceives409WithoutOverwriting() throws Exception {
        String keyOne = "sk-test-" + UUID.randomUUID() + "-1111";
        String keyTwo = "sk-test-" + UUID.randomUUID() + "-2222";

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 0,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", "https://relay-1.example.test/v1", keyOne, "model-one"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 0,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "CHAT_COMPLETIONS", "https://relay-2.example.test/v1", keyTwo, "model-two"))))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"));

        mockMvc.perform(get("/api/v1/admin/ai/config").with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.connections.MAIN.model").value("model-one"))
                .andExpect(jsonPath("$.connections.MAIN.baseUrl").value("https://relay-1.example.test/v1"))
                .andExpect(jsonPath("$.connections.MAIN.keyLast4").value("1111"));
    }

    @Test
    void eachSaveRecordsExactlyOneAuditEventWithChangedFieldsAndNoKey() throws Exception {
        while (outboxRelay.relayBatch() > 0) {
        }
        Long countBefore = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = ? AND action = ?",
                Long.class,
                AiConfigService.AUDIT_MODULE,
                AiConfigService.AUDIT_ACTION_CONFIG_UPDATED);

        String rawKey = "sk-test-" + UUID.randomUUID() + "-9e8d";
        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 0,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "CUSTOM", "RESPONSES", "https://audit.example.test/v1", rawKey, "gpt-6.1-terra"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        List<String> outboxPayloads = jdbcTemplate.queryForList(
                "SELECT payload::text FROM shared.outbox_event WHERE topic = 'audit' AND payload->>'action' = ?",
                String.class,
                AiConfigService.AUDIT_ACTION_CONFIG_UPDATED);
        assertThat(outboxPayloads).isNotEmpty();
        for (String payload : outboxPayloads) {
            assertThat(payload).doesNotContain(rawKey).doesNotContain("sk-test-");
        }

        while (outboxRelay.relayBatch() > 0) {
        }

        Long countAfter = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM audit.audit_event WHERE module = ? AND action = ?",
                Long.class,
                AiConfigService.AUDIT_MODULE,
                AiConfigService.AUDIT_ACTION_CONFIG_UPDATED);
        assertThat(countAfter).isEqualTo(countBefore + 1L);

        String afterJson = jdbcTemplate.queryForObject(
                """
                SELECT after::text
                FROM audit.audit_event
                WHERE module = ? AND action = ?
                ORDER BY occurred_at DESC
                LIMIT 1
                """,
                String.class,
                AiConfigService.AUDIT_MODULE,
                AiConfigService.AUDIT_ACTION_CONFIG_UPDATED);
        assertThat(afterJson).doesNotContain(rawKey).doesNotContain("sk-test-");

        JsonNode after = objectMapper.readTree(afterJson);
        assertThat(after.path("changedFields"))
                .extracting(JsonNode::asText)
                .contains("enabled", "MAIN.enabled", "MAIN.provider", "MAIN.apiStyle", "MAIN.baseUrl", "MAIN.key", "MAIN.model");
        assertThat(after.path("connections").path("MAIN").path("keyLast4").asText()).isEqualTo("9e8d");
    }

    @Test
    void sttSharedRejectsAnthropicMain_andSttOwnKeepsItsOwnTargetAndKeyWhenMainChanges() throws Exception {
        String openaiKey = "sk-test-" + UUID.randomUUID() + "-1010";
        String elevenKey = "sk-test-" + UUID.randomUUID() + "-2020";
        String anthropicKey = "sk-test-" + UUID.randomUUID() + "-3030";

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 0,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "OPENAI", "CHAT_COMPLETIONS", "https://api.openai.com/v1", openaiKey, "gpt-4o"),
                                        "STT", conn("SHARED", true, null, null, null, null, "whisper-1"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 1,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "ANTHROPIC", null, "https://api.anthropic.com", anthropicKey, "claude-sonnet-4-5"))))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("AI_STT_PROVIDER_UNSUPPORTED"));

        assertThat(jdbcTemplate.queryForObject("SELECT provider FROM ai.connection WHERE role = 'MAIN'", String.class))
                .isEqualTo("OPENAI");
        assertThat(jdbcTemplate.queryForObject("SELECT version FROM ai.config WHERE id = 1", Long.class))
                .isEqualTo(1L);

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 1,
                                "enabled", true,
                                "connections", Map.of(
                                        "STT", conn("OWN", true, "ELEVENLABS", null, "https://api.elevenlabs.io", elevenKey, "scribe_v2"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        String sttEncBefore = jdbcTemplate.queryForObject(
                "SELECT key_enc FROM ai.connection WHERE role = 'STT'", String.class);
        jdbcTemplate.update(
                "UPDATE ai.connection SET models = '[\"gpt-4o\"]'::jsonb, models_loaded_at = now() WHERE role = 'MAIN'");
        jdbcTemplate.update(
                "UPDATE ai.connection SET models = '[\"scribe_v2\"]'::jsonb, models_loaded_at = now() WHERE role = 'STT'");

        mockMvc.perform(put("/api/v1/admin/ai/config")
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "version", 2,
                                "enabled", true,
                                "connections", Map.of(
                                        "MAIN", conn("OWN", true, "ANTHROPIC", null, "https://api.anthropic.com", anthropicKey, "claude-sonnet-4-5"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.connections.MAIN.provider").value("ANTHROPIC"))
                .andExpect(jsonPath("$.connections.MAIN.keyLast4").value("3030"))
                .andExpect(jsonPath("$.connections.MAIN.models").isEmpty())
                .andExpect(jsonPath("$.connections.MAIN.modelsLoadedAt").doesNotExist())
                .andExpect(jsonPath("$.connections.STT.mode").value("OWN"))
                .andExpect(jsonPath("$.connections.STT.provider").value("ELEVENLABS"))
                .andExpect(jsonPath("$.connections.STT.baseUrl").value("https://api.elevenlabs.io"))
                .andExpect(jsonPath("$.connections.STT.keyLast4").value("2020"))
                .andExpect(jsonPath("$.connections.STT.models[0]").value("scribe_v2"));

        assertThat(jdbcTemplate.queryForObject("SELECT key_enc FROM ai.connection WHERE role = 'STT'", String.class))
                .isEqualTo(sttEncBefore);
        assertThat(secretCipher.decrypt(sttEncBefore).expose()).isEqualTo(elevenKey);
    }

    @Test
    void dbCheckConstraintsRejectInvalidApiStyleIncludingNullProviderAndUnreadableAudioWithNullSeconds() {
        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE ai.connection SET mode = 'OWN', provider = NULL, api_style = 'RESPONSES' WHERE role = 'MAIN'"))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE ai.connection SET mode = 'OWN', provider = NULL, api_style = 'CHAT_COMPLETIONS' WHERE role = 'VISION'"))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        "UPDATE ai.connection SET mode = 'OWN', provider = 'CUSTOM', api_style = 'CHAT_COMPLETIONS' WHERE role = 'STT'"))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThatThrownBy(() -> jdbcTemplate.update(
                        """
                        INSERT INTO ai.model_call (
                            id, usage_feature, call_no, model_sent, audio_seconds, audio_duration_unreadable
                        ) VALUES (?::uuid, 'AUDIO_TRANSCRIPT', 1, 'whisper-1', NULL, true)
                        """,
                        UUID.randomUUID().toString()))
                .isInstanceOf(DataIntegrityViolationException.class);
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
