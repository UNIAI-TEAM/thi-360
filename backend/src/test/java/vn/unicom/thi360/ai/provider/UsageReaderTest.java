package vn.unicom.thi360.ai.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClient;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.AudioSeconds;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.CalledApi;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.SecretKey;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.attempt.spi.AudioDurationPort;
import vn.unicom.thi360.shared.api.ValidationException;

class UsageReaderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void readsChatCompletionsPromptAndCompletionTokens() throws Exception {
        JsonNode root = objectMapper.readTree("""
                {"model":"gpt-6.1-terra","usage":{"prompt_tokens":120,"completion_tokens":34}}
                """);
        assertThat(UsageReader.read(CalledApi.CHAT_COMPLETIONS, root)).isEqualTo(new Usage(120, 34));
        assertThat(UsageReader.modelReturned(root, "requested-model")).isEqualTo("gpt-6.1-terra");
    }

    @Test
    void readsResponsesAndAnthropicInputAndOutputTokens() throws Exception {
        JsonNode responses = objectMapper.readTree("""
                {"model":"gpt-6.1-terra","usage":{"input_tokens":80,"output_tokens":15}}
                """);
        JsonNode anthropic = objectMapper.readTree("""
                {"model":"claude-sonnet-4-5","usage":{"input_tokens":45,"output_tokens":19}}
                """);
        assertThat(UsageReader.read(CalledApi.RESPONSES, responses)).isEqualTo(new Usage(80, 15));
        assertThat(UsageReader.read(CalledApi.ANTHROPIC_MESSAGES, anthropic)).isEqualTo(new Usage(45, 19));
    }

    @Test
    void returnsNullWhenUsageIsMissingOrPartial() throws Exception {
        JsonNode missing = objectMapper.readTree("""
                {"id":"resp_1"}
                """);
        JsonNode partial = objectMapper.readTree("""
                {"usage":{"prompt_tokens":10}}
                """);
        assertThat(UsageReader.read(CalledApi.CHAT_COMPLETIONS, missing)).isNull();
        assertThat(UsageReader.read(CalledApi.CHAT_COMPLETIONS, partial)).isNull();
        assertThat(UsageReader.modelReturned(missing, "fallback-model")).isEqualTo("fallback-model");
    }

    @Test
    void readsAudioTranscriptionsOnlyWhenUsageTypeIsTokens_andRejectsDurationUsage() throws Exception {
        JsonNode tokenUsage = objectMapper.readTree("""
                {"text":"hello","usage":{"type":"tokens","input_tokens":12,"output_tokens":3}}
                """);
        JsonNode durationUsage = objectMapper.readTree("""
                {"text":"hello","usage":{"type":"duration","seconds":50}}
                """);
        JsonNode durationWithTokens = objectMapper.readTree("""
                {"text":"hello","usage":{"type":"duration","seconds":50,"input_tokens":12,"output_tokens":3}}
                """);
        JsonNode missingType = objectMapper.readTree("""
                {"text":"hello","usage":{"input_tokens":12,"output_tokens":3}}
                """);

        assertThat(UsageReader.read(CalledApi.AUDIO_TRANSCRIPTIONS, tokenUsage)).isEqualTo(new Usage(12, 3));
        assertThat(UsageReader.read(CalledApi.AUDIO_TRANSCRIPTIONS, durationUsage)).isNull();
        assertThat(UsageReader.read(CalledApi.AUDIO_TRANSCRIPTIONS, durationWithTokens)).isNull();
        assertThat(UsageReader.read(CalledApi.AUDIO_TRANSCRIPTIONS, missingType)).isNull();
    }

    @Test
    void elevenLabsAlwaysReturnsNullUsage() throws Exception {
        JsonNode root = objectMapper.readTree("""
                {"text":"hello","audio_duration_secs":50,"usage":{"type":"tokens","input_tokens":10,"output_tokens":5}}
                """);
        assertThat(UsageReader.read(CalledApi.ELEVENLABS_STT, root)).isNull();
    }

    @Test
    void adapterRegistryRoutesAllFiveCalledApisAndIgnoresApiStyleForStt() {
        SecretKey key = new SecretKey("sk-test-registry-key");
        URI uri = URI.create("http://127.0.0.1:9999/v1");

        ResolvedTarget customChat = new ResolvedTarget(ProviderKind.CUSTOM, ApiStyle.CHAT_COMPLETIONS, uri, key, "m");
        ResolvedTarget customResp = new ResolvedTarget(ProviderKind.CUSTOM, ApiStyle.RESPONSES, uri, key, "m");
        ResolvedTarget anthropic = new ResolvedTarget(ProviderKind.ANTHROPIC, null, uri, key, "c");
        ResolvedTarget eleven = new ResolvedTarget(ProviderKind.ELEVENLABS, null, uri, key, "scribe_v2");

        assertThat(AdapterRegistry.of(customChat, ModelRequest.TextPrompt.class).calledApi())
                .isEqualTo(CalledApi.CHAT_COMPLETIONS);
        assertThat(AdapterRegistry.of(customChat, ModelRequest.ImagePrompt.class).calledApi())
                .isEqualTo(CalledApi.CHAT_COMPLETIONS);
        assertThat(AdapterRegistry.of(customResp, ModelRequest.TextPrompt.class).calledApi())
                .isEqualTo(CalledApi.RESPONSES);
        assertThat(AdapterRegistry.of(customResp, ModelRequest.ImagePrompt.class).calledApi())
                .isEqualTo(CalledApi.RESPONSES);
        assertThat(AdapterRegistry.of(anthropic, ModelRequest.ImagePrompt.class).calledApi())
                .isEqualTo(CalledApi.ANTHROPIC_MESSAGES);
        assertThat(AdapterRegistry.of(customResp, ModelRequest.AudioTranscription.class).calledApi())
                .isEqualTo(CalledApi.AUDIO_TRANSCRIPTIONS);
        assertThat(AdapterRegistry.of(eleven, ModelRequest.AudioTranscription.class).calledApi())
                .isEqualTo(CalledApi.ELEVENLABS_STT);

        assertThatThrownBy(() -> AdapterRegistry.of(anthropic, ModelRequest.AudioTranscription.class))
                .isInstanceOf(ValidationException.class)
                .extracting("code")
                .isEqualTo("AI_STT_PROVIDER_UNSUPPORTED");
    }

    @Test
    void sanitizerStripsEchoedKeysAndAuthHeaders() {
        SecretKey key = new SecretKey("sk-test-secret-1234-abcd");
        String echoed = "Invalid Authorization: Bearer sk-test-secret-1234-abcd and xi-api-key: sk-test-secret-1234-abcd";
        String sanitized = ProviderHttpSupport.sanitize(echoed, key);
        assertThat(sanitized).doesNotContain("sk-test-secret-1234-abcd").doesNotContain("sk-test-");
    }

    @Test
    void audioDurationBoundMarksOverflowingWavDurationAsUnreadableZero() {
        AudioSeconds ok = ModelCallExecutor.boundAudioDuration(
                new AudioDurationPort.Duration(new BigDecimal("42.000"), true));
        assertThat(ok.unreadable()).isFalse();
        assertThat(ok.seconds()).isEqualByComparingTo("42.000");

        AudioSeconds maxAllowed = ModelCallExecutor.boundAudioDuration(
                new AudioDurationPort.Duration(new BigDecimal("9999999.999"), true));
        assertThat(maxAllowed.unreadable()).isFalse();
        assertThat(maxAllowed.seconds()).isEqualByComparingTo("9999999.999");

        AudioSeconds overflow = ModelCallExecutor.boundAudioDuration(
                new AudioDurationPort.Duration(new BigDecimal("10000000.000"), true));
        assertThat(overflow.unreadable()).isTrue();
        assertThat(overflow.seconds()).isEqualByComparingTo(BigDecimal.ZERO);

        AudioSeconds unreadable = ModelCallExecutor.boundAudioDuration(AudioDurationPort.Duration.UNREADABLE);
        assertThat(unreadable.unreadable()).isTrue();
        assertThat(unreadable.seconds()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void gatewayEnforcesPerCallTimeoutAndClassifiesAsTimeout() throws Exception {
        String key = "sk-test-timeout-key";
        try (FakeAiProvider slowProvider = new FakeAiProvider()) {
            slowProvider.expectKey(key)
                    .delay(Duration.ofMillis(500))
                    .chatReply("late", "gpt-6.1-terra", 5, 1);

            RestClientModelGateway gateway = new RestClientModelGateway(
                    RestClient.builder(), objectMapper, new AiProviderProperties(Duration.ofSeconds(10)));
            ResolvedTarget target = new ResolvedTarget(
                    ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS,
                    URI.create(slowProvider.baseUrl()),
                    new SecretKey(key),
                    "gpt-6.1-terra");

            CallOutcome outcome = gateway.call(
                    target,
                    new ModelRequest.TextPrompt("sys", "ping"),
                    Duration.ofMillis(120));

            assertThat(outcome).isInstanceOf(CallOutcome.Retryable.class);
            CallOutcome.Retryable retryable = (CallOutcome.Retryable) outcome;
            assertThat(retryable.outcome()).isEqualTo("TIMEOUT");
            assertThat(retryable.providerCode()).isEqualTo("TIMEOUT");
        }
    }

    @Test
    void gatewaySharedHttpClientHandlesConcurrentCallsWithDistinctTimeouts() throws Exception {
        String key = "sk-test-concurrent-key";
        try (FakeAiProvider fastProvider = new FakeAiProvider();
                FakeAiProvider slowProvider = new FakeAiProvider();
                ExecutorService pool = Executors.newFixedThreadPool(6)) {
            fastProvider.expectKey(key).chatReply("ok", "gpt-6.1-terra", 10, 2);
            slowProvider.expectKey(key).delay(Duration.ofMillis(500)).chatReply("late", "gpt-6.1-terra", 10, 2);

            RestClientModelGateway gateway = new RestClientModelGateway(
                    RestClient.builder(), objectMapper, new AiProviderProperties(Duration.ofSeconds(10)));
            ResolvedTarget fastTarget = new ResolvedTarget(
                    ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS,
                    URI.create(fastProvider.baseUrl()),
                    new SecretKey(key),
                    "gpt-6.1-terra");
            ResolvedTarget slowTarget = new ResolvedTarget(
                    ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS,
                    URI.create(slowProvider.baseUrl()),
                    new SecretKey(key),
                    "gpt-6.1-terra");

            List<Callable<CallOutcome>> tasks = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                tasks.add(() -> gateway.call(
                        fastTarget, new ModelRequest.TextPrompt("sys", "fast"), Duration.ofSeconds(5)));
                tasks.add(() -> gateway.call(
                        slowTarget, new ModelRequest.TextPrompt("sys", "slow"), Duration.ofMillis(120)));
            }

            List<Future<CallOutcome>> futures = pool.invokeAll(tasks);
            int okCount = 0;
            int timeoutCount = 0;
            for (Future<CallOutcome> future : futures) {
                CallOutcome result = future.get();
                if (result instanceof CallOutcome.Ok) {
                    okCount++;
                } else if (result instanceof CallOutcome.Retryable r && "TIMEOUT".equals(r.outcome())) {
                    timeoutCount++;
                }
            }
            assertThat(okCount).isEqualTo(3);
            assertThat(timeoutCount).isEqualTo(3);
        }
    }
}
