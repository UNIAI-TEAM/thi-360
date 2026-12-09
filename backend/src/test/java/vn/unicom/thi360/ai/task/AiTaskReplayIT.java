package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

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
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiTaskReplayIT extends AbstractIntegrationTest {

    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private StubModelGateway modelGateway;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableClock mutableClock;

    private StubExplanationSpec spec;

    @BeforeEach
    void setUp() {
        mutableClock.reset();
        modelGateway.reset();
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
                "sk-test-replay-1111");
        spec = new StubExplanationSpec();
        specRegistry.register(spec);
    }

    @AfterEach
    void tearDown() {
        specRegistry.unregister(TaskFeature.EXPLANATION);
        modelGateway.reset();
        mutableClock.reset();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
    }

    @Test
    void replayingCompletedTaskDoesNotInvokeModelSecondTime() {
        UUID owner = UUID.randomUUID();
        String key = "ac5-replay-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, owner, "vi", "Explain integral");
        spec.putContext(ctx);

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"x^2/2\"}", target.model(), new Usage(45, 18)));

        taskService.requestOrRead(spec, ctx);
        UUID taskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, key);

        assertThat(worker.processTaskById(taskId)).isTrue();
        assertThat(modelGateway.callCount()).isEqualTo(1);

        assertThat(worker.processTaskById(taskId)).isFalse();
        assertThat(worker.processNext()).isFalse();
        assertThat(taskService.requestOrRead(spec, ctx)).isInstanceOf(AiBlockState.Ready.class);
        assertThat(worker.drainAll()).isZero();

        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.model_call WHERE task_id = ?", Integer.class, taskId))
                .isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ? AND published_at IS NOT NULL",
                        Integer.class,
                        key))
                .isEqualTo(1);
    }
}
