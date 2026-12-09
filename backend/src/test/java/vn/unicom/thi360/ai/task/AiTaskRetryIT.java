package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiTaskRetryIT extends AbstractIntegrationTest {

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
                "sk-test-retry-1111");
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
    void threeTimeoutsMarkTaskFailedTimeoutAfterExactlyThreeCalls() {
        UUID owner = UUID.randomUUID();
        String key = "ac3-timeout-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, owner, "vi", "Timeout 3x");
        spec.putContext(ctx);

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Retryable("TIMEOUT", null, null, "provider timed out"));

        taskService.requestOrRead(spec, ctx);
        assertThat(worker.drainAll()).isEqualTo(1);

        assertThat(modelGateway.callCount()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE result_key = ?", String.class, key))
                .isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, key))
                .isEqualTo("TIMEOUT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.model_call WHERE task_id = (SELECT id FROM ai.task WHERE result_key = ?) AND outcome = 'TIMEOUT'",
                        Integer.class,
                        key))
                .isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ?", Integer.class, key))
                .isZero();

        AiBlockState state = taskService.readState(spec, ctx, AiTaskService.CreateGate.Allowed::new);
        assertThat(state).isInstanceOf(AiBlockState.Failed.class);
        assertThat(((AiBlockState.Failed) state).failure()).isEqualTo(Failure.TIMEOUT);
    }

    @Test
    void retriesOn5xxAnd429AndSucceedsOnThirdCall_whileFatal4xxStopsAfterOneCall() {
        UUID owner = UUID.randomUUID();
        String keyRetryOk = "ac3-retry-ok-" + UUID.randomUUID();
        StubContext ctxRetryOk = new StubContext(keyRetryOk, owner, "vi", "5xx then 429 then ok");
        spec.putContext(ctxRetryOk);

        AtomicInteger attempts = new AtomicInteger(0);
        modelGateway.setHandler((target, request, timeout) -> {
            int n = attempts.incrementAndGet();
            if (n == 1) {
                return new CallOutcome.Retryable("HTTP_5XX", 502, "bad_gateway", "502");
            }
            if (n == 2) {
                return new CallOutcome.Retryable("HTTP_429", 429, "rate_limit", "429");
            }
            return new CallOutcome.Ok("{\"answer\":\"recovered\"}", target.model(), new Usage(30, 10));
        });

        taskService.requestOrRead(spec, ctxRetryOk);
        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE result_key = ?", String.class, keyRetryOk))
                .isEqualTo("COMPLETED");

        modelGateway.reset();
        String keyFatal4xx = "ac3-fatal-4xx-" + UUID.randomUUID();
        StubContext ctxFatal = new StubContext(keyFatal4xx, owner, "vi", "400 fatal");
        spec.putContext(ctxFatal);
        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Fatal("HTTP_4XX", 400, "invalid_request", "bad request"));

        taskService.requestOrRead(spec, ctxFatal);
        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, keyFatal4xx))
                .isEqualTo("PROVIDER_UNAVAILABLE");
    }

    @Test
    void invalidSchemaRecordsUsageOnceAndDoesNotRetryOrPublish_andUnsafeHtmlOrUrlIsRejected() {
        UUID owner = UUID.randomUUID();

        String keyBadSchema = "ac4-schema-" + UUID.randomUUID();
        StubContext ctxBadSchema = new StubContext(keyBadSchema, owner, "vi", "Bad schema");
        spec.putContext(ctxBadSchema);
        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"wrongField\": 123}", target.model(), new Usage(80, 40)));

        taskService.requestOrRead(spec, ctxBadSchema);
        assertThat(worker.drainAll()).isEqualTo(1);

        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM ai.task WHERE result_key = ?", String.class, keyBadSchema))
                .isEqualTo("FAILED");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, keyBadSchema))
                .isEqualTo("INVALID_RESULT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ?", Integer.class, keyBadSchema))
                .isZero();
        Long inTokens = jdbcTemplate.queryForObject(
                "SELECT input_tokens FROM ai.model_call WHERE task_id = (SELECT id FROM ai.task WHERE result_key = ?)",
                Long.class,
                keyBadSchema);
        Long outTokens = jdbcTemplate.queryForObject(
                "SELECT output_tokens FROM ai.model_call WHERE task_id = (SELECT id FROM ai.task WHERE result_key = ?)",
                Long.class,
                keyBadSchema);
        String callOutcome = jdbcTemplate.queryForObject(
                "SELECT outcome FROM ai.model_call WHERE task_id = (SELECT id FROM ai.task WHERE result_key = ?)",
                String.class,
                keyBadSchema);
        assertThat(inTokens).isEqualTo(80L);
        assertThat(outTokens).isEqualTo(40L);
        assertThat(callOutcome).isEqualTo("INVALID_RESULT");

        modelGateway.reset();
        String keyScript = "ac4-script-" + UUID.randomUUID();
        StubContext ctxScript = new StubContext(keyScript, owner, "vi", "Script output");
        spec.putContext(ctxScript);
        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"<script>alert(1)</script>\"}", target.model(), new Usage(25, 12)));

        taskService.requestOrRead(spec, ctxScript);
        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, keyScript))
                .isEqualTo("INVALID_RESULT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ?", Integer.class, keyScript))
                .isZero();

        modelGateway.reset();
        String keyUrl = "ac4-url-" + UUID.randomUUID();
        StubContext ctxUrl = new StubContext(keyUrl, owner, "vi", "URL output");
        spec.putContext(ctxUrl);
        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"Read https://evil.test/a\"}", target.model(), new Usage(20, 10)));

        taskService.requestOrRead(spec, ctxUrl);
        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, keyUrl))
                .isEqualTo("INVALID_RESULT");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.output WHERE result_key = ?", Integer.class, keyUrl))
                .isZero();
    }

    @Test
    void disablingAiWhileTaskIsQueuedFailsWithoutCallingModel() {
        UUID owner = UUID.randomUUID();
        String key = "ac-disabled-queued-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, owner, "vi", "Queued before disable");
        spec.putContext(ctx);

        taskService.requestOrRead(spec, ctx);

        jdbcTemplate.update("UPDATE ai.config SET enabled = false WHERE id = 1");

        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isZero();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT failure FROM ai.task WHERE result_key = ?", String.class, key))
                .isEqualTo("PROVIDER_UNAVAILABLE");
    }
}
