package vn.unicom.thi360.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.application.task.TaskSpecRegistry;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ConnectionMode;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiTaskRecorderIT extends AbstractIntegrationTest {

    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private StubModelGateway modelGateway;
    @Autowired private StubAssetContentPort assetContentPort;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableClock mutableClock;

    private StubExplanationSpec spec;

    @BeforeEach
    void setUp() {
        mutableClock.reset();
        modelGateway.reset();
        assetContentPort.clear();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                "https://relay.example.test/v1",
                "gpt-6.1-terra",
                "sk-test-audit-1111");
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
        spec = new StubExplanationSpec();
        specRegistry.register(spec);
    }

    @AfterEach
    void tearDown() {
        specRegistry.unregister(TaskFeature.EXPLANATION);
        modelGateway.reset();
        assetContentPort.clear();
        mutableClock.reset();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void emitsAuditEventsForMainTasksIncludingSourceUnavailableAndEmitsNoneForMediaSteps() {
        UUID imgId = UUID.randomUUID();
        assetContentPort.put(imgId, AssetKind.IMAGE, "img.png", "image/png", new byte[] {1, 2, 3});
        String keyOk = "audit-main-ok-" + UUID.randomUUID();
        StubContext ctxOk = new StubContext(
                keyOk,
                "fp-ok",
                UUID.randomUUID(),
                "vi",
                "Explain with image",
                List.of(new MediaAssetRef(imgId, MediaKind.IMAGE_DESCRIPTION)));
        spec.putContext(ctxOk);

        modelGateway.setHandler((target, request, timeout) -> {
            if (request instanceof ModelRequest.ImagePrompt) {
                return new CallOutcome.Ok("A triangle ABC", target.model(), new Usage(10, 5));
            }
            return new CallOutcome.Ok("{\"answer\":\"Triangle area\"}", target.model(), new Usage(20, 10));
        });

        taskService.requestOrRead(spec, ctxOk);
        worker.drainAll();

        UUID mainTaskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, keyOk);
        UUID mediaStepId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE feature = 'IMAGE_DESCRIPTION'", UUID.class);

        String keyMissing = "audit-source-missing-" + UUID.randomUUID();
        StubContext ctxMissing = new StubContext(
                keyMissing,
                "fp-missing",
                UUID.randomUUID(),
                "vi",
                "Missing image",
                List.of(new MediaAssetRef(UUID.randomUUID(), MediaKind.IMAGE_DESCRIPTION)));
        spec.putContext(ctxMissing);
        taskService.requestOrRead(spec, ctxMissing);
        worker.drainAll();
        UUID missingTaskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, keyMissing);

        while (outboxRelay.relayBatch() > 0) {
        }

        List<String> mainActions = jdbcTemplate.queryForList(
                "SELECT action FROM audit.audit_event WHERE module = 'ai' AND target_type = 'AI_TASK' AND target_id = ?",
                String.class,
                mainTaskId.toString());
        assertThat(mainActions).contains("AI_TASK_REQUESTED", "AI_TASK_RUNNING", "AI_TASK_COMPLETED");

        List<String> mediaStepActions = jdbcTemplate.queryForList(
                "SELECT action FROM audit.audit_event WHERE module = 'ai' AND target_type = 'AI_TASK' AND target_id = ?",
                String.class,
                mediaStepId.toString());
        assertThat(mediaStepActions).isEmpty();

        String sourceUnavailableCode = jdbcTemplate.queryForObject(
                """
                SELECT error_code
                FROM audit.audit_event
                WHERE module = 'ai' AND target_type = 'AI_TASK' AND target_id = ? AND action = 'AI_TASK_FAILED'
                """,
                String.class,
                missingTaskId.toString());
        assertThat(sourceUnavailableCode).isEqualTo("SOURCE_UNAVAILABLE");
    }
}
