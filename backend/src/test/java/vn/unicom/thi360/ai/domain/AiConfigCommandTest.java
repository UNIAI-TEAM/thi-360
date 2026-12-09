package vn.unicom.thi360.ai.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.domain.AiConfigValidator.KeyAction;
import vn.unicom.thi360.ai.domain.AiConfigValidator.ValidatedAiConfig;
import vn.unicom.thi360.shared.api.ValidationException;

class AiConfigCommandTest {

    private static StoredAiConfig savedCustomMain(String baseUrl, ApiStyle style) {
        return new StoredAiConfig(
                1L,
                true,
                null,
                Instant.EPOCH,
                Map.of(
                        ConnectionRole.MAIN,
                        new StoredConnection(
                                ConnectionRole.MAIN,
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                style,
                                baseUrl,
                                "enc:existing-main",
                                "3f9a",
                                "gpt-6.1-terra",
                                List.of(),
                                null)));
    }

    @Test
    void keepKeyWhenProviderAndBaseUrlUnchanged_andChangingOnlyApiStyleKeepsKey() {
        StoredAiConfig current = savedCustomMain("https://relay.example.test/v1", ApiStyle.CHAT_COMPLETIONS);

        AiConfigCommand cmd = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                ApiStyle.RESPONSES,
                                "https://relay.example.test/v1",
                                new KeyInput.Keep(),
                                "gpt-6.1-terra")));

        ValidatedAiConfig result = AiConfigValidator.validate(current, cmd);
        assertThat(result.connections().get(ConnectionRole.MAIN).apiStyle()).isEqualTo(ApiStyle.RESPONSES);
        assertThat(result.connections().get(ConnectionRole.MAIN).keyAction()).isInstanceOf(KeyAction.Keep.class);
        assertThat(result.changedFields()).containsExactly("MAIN.apiStyle");
    }

    @Test
    void changingBaseUrlWithoutKeyThrowsAiKeyRequired() {
        StoredAiConfig current = savedCustomMain("https://relay-a.example.test/v1", ApiStyle.CHAT_COMPLETIONS);

        AiConfigCommand cmd = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                ApiStyle.CHAT_COMPLETIONS,
                                "https://relay-b.example.test/v1",
                                new KeyInput.Keep(),
                                "gpt-6.1-terra")));

        assertThatThrownBy(() -> AiConfigValidator.validate(current, cmd))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_AI_KEY_REQUIRED));
    }

    @Test
    void changingProviderWithSameBaseUrlWithoutKeyThrowsAiKeyRequired() {
        StoredAiConfig current = savedCustomMain("https://api.openai.com/v1", ApiStyle.CHAT_COMPLETIONS);

        AiConfigCommand cmd = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.OPENAI,
                                ApiStyle.CHAT_COMPLETIONS,
                                "https://api.openai.com/v1",
                                new KeyInput.Keep(),
                                "gpt-4o")));

        assertThatThrownBy(() -> AiConfigValidator.validate(current, cmd))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_AI_KEY_REQUIRED));
    }

    @Test
    void sttOwnChangingCustomToElevenLabsWithSameUrlWithoutKeyThrowsAiKeyRequired() {
        StoredAiConfig current = new StoredAiConfig(
                2L,
                true,
                null,
                Instant.EPOCH,
                Map.of(
                        ConnectionRole.MAIN,
                        new StoredConnection(
                                ConnectionRole.MAIN,
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                ApiStyle.CHAT_COMPLETIONS,
                                "https://relay.example.test/v1",
                                "enc:main",
                                "1111",
                                "gpt-6.1-terra",
                                List.of(),
                                null),
                        ConnectionRole.STT,
                        new StoredConnection(
                                ConnectionRole.STT,
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                null,
                                "https://stt-shared-host.example.test",
                                "enc:stt",
                                "2222",
                                "whisper-1",
                                List.of(),
                                null)));

        AiConfigCommand cmd = new AiConfigCommand(
                2L,
                true,
                Map.of(
                        ConnectionRole.STT,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.ELEVENLABS,
                                null,
                                "https://stt-shared-host.example.test",
                                new KeyInput.Keep(),
                                "scribe_v2")));

        assertThatThrownBy(() -> AiConfigValidator.validate(current, cmd))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_AI_KEY_REQUIRED));
    }

    @Test
    void apiStyleRejectedForSttVisionSharedAndAnthropic() {
        StoredAiConfig current = savedCustomMain("https://relay.example.test/v1", ApiStyle.CHAT_COMPLETIONS);

        AiConfigCommand sttWithStyle = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.STT,
                        new ConnectionInput(
                                true,
                                ConnectionMode.SHARED,
                                null,
                                ApiStyle.CHAT_COMPLETIONS,
                                null,
                                new KeyInput.Keep(),
                                "whisper-1")));
        assertThatThrownBy(() -> AiConfigValidator.validate(current, sttWithStyle))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_VALIDATION_FAILED));

        AiConfigCommand visionSharedWithStyle = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.VISION,
                        new ConnectionInput(
                                true,
                                ConnectionMode.SHARED,
                                null,
                                ApiStyle.RESPONSES,
                                null,
                                new KeyInput.Keep(),
                                "gpt-6.1-terra")));
        assertThatThrownBy(() -> AiConfigValidator.validate(current, visionSharedWithStyle))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_VALIDATION_FAILED));

        AiConfigCommand anthropicWithStyle = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.ANTHROPIC,
                                ApiStyle.RESPONSES,
                                "https://api.anthropic.com",
                                new KeyInput.Replace("sk-test-anth-0001"),
                                "claude-sonnet-4-5")));
        assertThatThrownBy(() -> AiConfigValidator.validate(current, anthropicWithStyle))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_VALIDATION_FAILED));
    }

    @Test
    void sttEnabledSharedWithAnthropicMainThrowsUnsupported_butDisabledOrOwnSttIsAllowed() {
        StoredAiConfig current = new StoredAiConfig(
                1L,
                true,
                null,
                Instant.EPOCH,
                Map.of(
                        ConnectionRole.MAIN,
                        new StoredConnection(
                                ConnectionRole.MAIN,
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.OPENAI,
                                ApiStyle.CHAT_COMPLETIONS,
                                "https://api.openai.com/v1",
                                "enc:main",
                                "1111",
                                "gpt-4o",
                                List.of(),
                                null),
                        ConnectionRole.STT,
                        new StoredConnection(
                                ConnectionRole.STT,
                                true,
                                ConnectionMode.SHARED,
                                null,
                                null,
                                null,
                                null,
                                null,
                                "whisper-1",
                                List.of(),
                                null)));

        AiConfigCommand switchMainToAnthropic = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.ANTHROPIC,
                                null,
                                "https://api.anthropic.com",
                                new KeyInput.Replace("sk-test-anth-2222"),
                                "claude-sonnet-4-5")));

        assertThatThrownBy(() -> AiConfigValidator.validate(current, switchMainToAnthropic))
                .isInstanceOf(ValidationException.class)
                .satisfies(ex -> assertThat(((ValidationException) ex).getCode())
                        .isEqualTo(AiConfigValidator.ERROR_AI_STT_PROVIDER_UNSUPPORTED));

        AiConfigCommand switchMainWithOwnStt = new AiConfigCommand(
                1L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.ANTHROPIC,
                                null,
                                "https://api.anthropic.com",
                                new KeyInput.Replace("sk-test-anth-2222"),
                                "claude-sonnet-4-5"),
                        ConnectionRole.STT,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.ELEVENLABS,
                                null,
                                "https://api.elevenlabs.io",
                                new KeyInput.Replace("sk-test-11labs-3333"),
                                "scribe_v2")));

        ValidatedAiConfig valid = AiConfigValidator.validate(current, switchMainWithOwnStt);
        assertThat(valid.connections().get(ConnectionRole.MAIN).provider()).isEqualTo(ProviderKind.ANTHROPIC);
        assertThat(valid.connections().get(ConnectionRole.STT).provider()).isEqualTo(ProviderKind.ELEVENLABS);
    }

    @Test
    void rejectsNonHttpBaseUrlAndMasksSecretsInToString() {
        StoredAiConfig empty = StoredAiConfig.empty();
        AiConfigCommand badUrl = new AiConfigCommand(
                0L,
                true,
                Map.of(
                        ConnectionRole.MAIN,
                        new ConnectionInput(
                                true,
                                ConnectionMode.OWN,
                                ProviderKind.CUSTOM,
                                ApiStyle.CHAT_COMPLETIONS,
                                "file:///etc/passwd",
                                new KeyInput.Replace("sk-test-secret-9999"),
                                "gpt-6.1-terra")));

        assertThatThrownBy(() -> AiConfigValidator.validate(empty, badUrl))
                .isInstanceOf(ValidationException.class);

        SecretKey key = new SecretKey("sk-test-never-print-8888");
        assertThat(key.toString()).isEqualTo("****");
        assertThat(key.last4()).isEqualTo("8888");
        ResolvedTarget target = new ResolvedTarget(
                ProviderKind.CUSTOM,
                ApiStyle.RESPONSES,
                URI.create("https://relay.example.test/v1"),
                key,
                "gpt-6.1-terra");
        assertThat(target.toString()).doesNotContain("sk-test-").contains("****");
        assertThat(new KeyInput.Replace("sk-test-never-print-8888").toString()).doesNotContain("sk-test-");
    }
}
