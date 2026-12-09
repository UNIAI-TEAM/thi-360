package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.UsageQueryService;
import vn.unicom.thi360.ai.application.UsageQueryService.UsageRow;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.domain.UsagePeriod;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.provider.RestClientModelGateway;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;

@Import(AiTaskRealGatewayIT.AssetOnlyConfig.class)
class AiTaskRealGatewayIT extends AbstractIntegrationTest {

    @TestConfiguration
    static class AssetOnlyConfig {
        @Bean
        @Primary
        StubAssetContentPort realGatewayAssetPort() {
            return new StubAssetContentPort();
        }
    }

    @Autowired private ModelGateway modelGateway;
    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private UsageQueryService usageQueryService;
    @Autowired private StubAssetContentPort assetContentPort;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private JdbcTemplate jdbcTemplate;

    private StubExplanationSpec spec;

    @BeforeEach
    void setUp() {
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        spec = new StubExplanationSpec();
        specRegistry.register(spec);
    }

    @AfterEach
    void tearDown() {
        specRegistry.unregister(TaskFeature.EXPLANATION);
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void runsTaskAndMediaStepsThroughRealRestClientGatewayAndReportsUsageToUsageQueryService() throws Exception {
        assertThat(modelGateway).isInstanceOf(RestClientModelGateway.class);

        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider elevenLabs = new FakeAiProvider()) {
            String mainKey = "sk-test-real-main-1111";
            String elevenKey = "sk-test-real-eleven-2222";
            mainProvider
                    .expectKey(mainKey)
                    .responsesReply("{\"answer\":\"x = 5\"}", "gpt-6.1-terra", 120, 45);
            elevenLabs
                    .expectKey(elevenKey)
                    .elevenLabsReply("The library opens at 9:30 on Monday.", "scribe_v2", 50);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate,
                    secretCipher,
                    true,
                    1L,
                    ProviderKind.CUSTOM,
                    ApiStyle.RESPONSES,
                    mainProvider.baseUrl(),
                    "gpt-6.1-terra",
                    mainKey);
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate,
                    secretCipher,
                    ConnectionRole.VISION,
                    true,
                    ConnectionMode.SHARED,
                    null,
                    null,
                    null,
                    "gpt-6.1-terra",
                    null);
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate,
                    secretCipher,
                    ConnectionRole.STT,
                    true,
                    ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS,
                    null,
                    elevenLabs.rootUrl(),
                    "scribe_v2",
                    elevenKey);

            UUID imgId = UUID.randomUUID();
            UUID audioId = UUID.randomUUID();
            assetContentPort.put(
                    imgId,
                    AssetKind.IMAGE,
                    "probe.png",
                    "image/png",
                    AiTaskTestSupport.readTestResource("ai/probe/vision-probe.png"));
            assetContentPort.put(
                    audioId,
                    AssetKind.ATTACHMENT,
                    "internal-storage/hsa-2026-secret-q42.mp3",
                    "audio/mpeg",
                    AiTaskTestSupport.readTestResource("ai/audio/silence-42s.mp3"));

            String key = "real-gateway-" + UUID.randomUUID();
            StubContext ctx = new StubContext(
                    key,
                    "fp-" + key,
                    UUID.randomUUID(),
                    "vi",
                    "Solve from image and audio",
                    List.of(
                            new MediaAssetRef(imgId, MediaKind.IMAGE_DESCRIPTION),
                            new MediaAssetRef(audioId, MediaKind.AUDIO_TRANSCRIPT)));
            spec.putContext(ctx);

            assertThat(taskService.requestOrRead(spec, ctx)).isInstanceOf(AiBlockState.Generating.class);
            worker.drainAll();

            AiBlockState state = taskService.requestOrRead(spec, ctx);
            assertThat(state).isInstanceOf(AiBlockState.Ready.class);
            assertThat(((AiBlockState.Ready) state).output().content()).containsEntry("answer", "x = 5");

            assertThat(mainProvider.requests())
                    .extracting(FakeAiProvider.RecordedRequest::path)
                    .containsExactly("/v1/responses", "/v1/responses");
            assertThat(elevenLabs.requests())
                    .extracting(FakeAiProvider.RecordedRequest::path)
                    .containsExactly("/v1/speech-to-text");
            assertThat(elevenLabs.lastRequest().elevenLabsKey()).isEqualTo(elevenKey);
            assertThat(elevenLabs.lastRequest().bodyAsText())
                    .contains("filename=\"audio.mp3\"")
                    .doesNotContain("internal-storage")
                    .doesNotContain("hsa-2026-secret-q42");

            List<UsageRow> usage = usageQueryService.query(UsagePeriod.TODAY);
            assertThat(usage)
                    .anySatisfy(row -> {
                        assertThat(row.usageFeature()).isEqualTo(UsageFeature.EXPLANATION);
                        assertThat(row.calls()).isEqualTo(1L);
                        assertThat(row.inputTokens()).isEqualTo(120L);
                        assertThat(row.outputTokens()).isEqualTo(45L);
                    })
                    .anySatisfy(row -> {
                        assertThat(row.usageFeature()).isEqualTo(UsageFeature.IMAGE_DESCRIPTION);
                        assertThat(row.calls()).isEqualTo(1L);
                    })
                    .anySatisfy(row -> {
                        assertThat(row.usageFeature()).isEqualTo(UsageFeature.AUDIO_TRANSCRIPT);
                        assertThat(row.calls()).isEqualTo(1L);
                        assertThat(row.unknownTokenCalls()).isEqualTo(1L);
                        assertThat(row.audioSeconds()).isEqualByComparingTo("42");
                    });
        }
    }

    @Test
    void elevenLabsEmptyTranscriptViaRealGatewayFailsStepWithoutRetryOrMainCall() throws Exception {
        try (FakeAiProvider mainProvider = new FakeAiProvider();
                FakeAiProvider elevenLabs = new FakeAiProvider()) {
            String mainKey = "sk-test-real-main-3333";
            String elevenKey = "sk-test-real-eleven-4444";
            mainProvider.expectKey(mainKey).chatReply("{\"answer\":\"unused\"}", "gpt-6.1-terra", 10, 5);
            elevenLabs.expectKey(elevenKey).elevenLabsReply("", "scribe_v2", 3);

            AiTaskTestSupport.configureMain(
                    jdbcTemplate,
                    secretCipher,
                    true,
                    2L,
                    ProviderKind.CUSTOM,
                    ApiStyle.CHAT_COMPLETIONS,
                    mainProvider.baseUrl(),
                    "gpt-6.1-terra",
                    mainKey);
            AiTaskTestSupport.configureSubConnection(
                    jdbcTemplate,
                    secretCipher,
                    ConnectionRole.STT,
                    true,
                    ConnectionMode.OWN,
                    ProviderKind.ELEVENLABS,
                    null,
                    elevenLabs.rootUrl(),
                    "scribe_v2",
                    elevenKey);

            UUID audioId = UUID.randomUUID();
            assetContentPort.put(
                    audioId,
                    AssetKind.ATTACHMENT,
                    "empty.wav",
                    "audio/wav",
                    AiTaskTestSupport.readTestResource("ai/audio/silence-3s.wav"));

            String key = "real-gateway-blank-" + UUID.randomUUID();
            StubContext ctx = new StubContext(
                    key,
                    "fp-" + key,
                    UUID.randomUUID(),
                    "vi",
                    "Empty ElevenLabs transcript",
                    List.of(new MediaAssetRef(audioId, MediaKind.AUDIO_TRANSCRIPT)));
            spec.putContext(ctx);

            taskService.requestOrRead(spec, ctx);
            worker.drainAll();

            assertThat(elevenLabs.requestCount()).isEqualTo(1);
            assertThat(mainProvider.requestCount()).isZero();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT failure FROM ai.task WHERE result_key = ?", String.class, key))
                    .isEqualTo("INVALID_RESULT");
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM ai.media_text WHERE asset_id = ?", Integer.class, audioId))
                    .isZero();
        }
    }
}
