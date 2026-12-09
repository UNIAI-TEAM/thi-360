package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.intake.spi.AiSourceReader;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiTaskConfigVersionIT extends AbstractIntegrationTest {

    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private StubModelGateway modelGateway;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private MutableClock mutableClock;
    @Autowired private PublishedAiFeedback publishedAiFeedback;
    @Autowired private AiSourceReader aiSourceReader;

    private StubExplanationSpec spec;

    @BeforeEach
    void setUp() {
        mutableClock.reset();
        modelGateway.reset();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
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
    void queuedTaskUsesNewConfigBWhileInFlightTaskFinishesWithOriginalConfigA() throws Exception {
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                10L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                "https://provider-a.example.test/v1",
                "model-a",
                "sk-test-config-a-1111");

        UUID owner = UUID.randomUUID();
        String keyQueued = "ac1-queued-" + UUID.randomUUID();
        String keyInFlight = "ac1-inflight-" + UUID.randomUUID();
        StubContext ctxInFlight = new StubContext(keyInFlight, owner, "vi", "In-flight under A");
        StubContext ctxQueued = new StubContext(keyQueued, owner, "vi", "Queued under A, runs under B");
        spec.putContext(ctxInFlight);
        spec.putContext(ctxQueued);

        taskService.requestOrRead(spec, ctxInFlight);
        taskService.requestOrRead(spec, ctxQueued);

        UUID inFlightTaskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, keyInFlight);
        UUID queuedTaskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE result_key = ?", UUID.class, keyQueued);

        CountDownLatch enteredProviderA = new CountDownLatch(1);
        CountDownLatch releaseProviderA = new CountDownLatch(1);

        modelGateway.setHandler((target, request, timeout) -> {
            if ("model-a".equals(target.model())) {
                enteredProviderA.countDown();
                try {
                    assertThat(releaseProviderA.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return new CallOutcome.Ok("{\"answer\":\"from A\"}", "model-a", new Usage(20, 10));
            }
            return new CallOutcome.Ok("{\"answer\":\"from B\"}", "model-b", new Usage(30, 15));
        });

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> inFlightFuture = pool.submit(() -> worker.processTaskById(inFlightTaskId));
            assertThat(enteredProviderA.await(5, TimeUnit.SECONDS)).isTrue();

            AiTaskTestSupport.configureMain(
                    jdbcTemplate,
                    secretCipher,
                    true,
                    11L,
                    ProviderKind.CUSTOM,
                    ApiStyle.RESPONSES,
                    "https://provider-b.example.test/v1",
                    "model-b",
                    "sk-test-config-b-2222");

            assertThat(worker.processTaskById(queuedTaskId)).isTrue();

            releaseProviderA.countDown();
            assertThat(inFlightFuture.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        Long inFlightConfigVer = jdbcTemplate.queryForObject(
                "SELECT config_version FROM ai.task WHERE id = ?", Long.class, inFlightTaskId);
        Long queuedConfigVer = jdbcTemplate.queryForObject(
                "SELECT config_version FROM ai.task WHERE id = ?", Long.class, queuedTaskId);
        String inFlightModel = jdbcTemplate.queryForObject(
                "SELECT model_sent FROM ai.model_call WHERE task_id = ?", String.class, inFlightTaskId);
        String queuedModel = jdbcTemplate.queryForObject(
                "SELECT model_sent FROM ai.model_call WHERE task_id = ?", String.class, queuedTaskId);

        assertThat(inFlightConfigVer).isEqualTo(10L);
        assertThat(inFlightModel).isEqualTo("model-a");
        assertThat(queuedConfigVer).isEqualTo(11L);
        assertThat(queuedModel).isEqualTo("model-b");

        assertThat(modelGateway.recordedCalls())
                .extracting(c -> c.target().baseUrl().toString())
                .containsExactlyInAnyOrder("https://provider-a.example.test/v1", "https://provider-b.example.test/v1");
    }

    @Test
    void lateOutputWhenKeyChangesBeforePublishIsStoredUnpublishedAndNeverShownOrPublishedToSupport() {
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                20L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                "https://provider-a.example.test/v1",
                "model-a",
                "sk-test-late-p11-1111");

        UUID owner = UUID.randomUUID();
        String key = "p11-late-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, owner, "vi", "Explain before regrade");
        spec.putContext(ctx);
        spec.setStillCurrent(row -> false);
        AtomicInteger onPublishedCalls = new AtomicInteger(0);
        spec.setOnPublishedListener(id -> onPublishedCalls.incrementAndGet());

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"stale wrong explanation\"}", target.model(), new Usage(30, 12)));

        taskService.requestOrRead(spec, ctx);
        assertThat(worker.drainAll()).isEqualTo(1);

        UUID outputId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.output WHERE result_key = ?", UUID.class, key);
        Object publishedAt = jdbcTemplate.queryForObject(
                "SELECT published_at FROM ai.output WHERE id = ?", Object.class, outputId);

        assertThat(outputId).isNotNull();
        assertThat(publishedAt).isNull();
        assertThat(onPublishedCalls.get()).isZero();
        assertThat(taskService.readState(spec, ctx, AiTaskService.CreateGate.Allowed::new))
                .isInstanceOf(AiBlockState.Creatable.class);
        assertThat(publishedAiFeedback.openForSupport(owner, outputId)).isEmpty();
        assertThat(aiSourceReader.read(outputId)).isEmpty();
    }
}
