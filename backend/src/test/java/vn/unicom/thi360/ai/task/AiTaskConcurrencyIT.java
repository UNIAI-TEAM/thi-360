package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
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
class AiTaskConcurrencyIT extends AbstractIntegrationTest {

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
                "sk-test-concurrency-1111");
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
    void concurrentRequestsWithSameKeyCreateOneTaskAndOnePublishedOutputForBothCallers() throws Exception {
        UUID owner = UUID.randomUUID();
        String key = "ac2-concurrent-" + UUID.randomUUID();
        StubContext context = new StubContext(key, owner, "vi", "Explain x + 1 = 2");
        spec.putContext(context);

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"x = 1\"}", target.model(), new Usage(50, 20)));

        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<AiBlockState>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                    return taskService.requestOrRead(spec, context);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            for (Future<AiBlockState> future : futures) {
                AiBlockState state = future.get(10, TimeUnit.SECONDS);
                assertThat(state).isInstanceOf(AiBlockState.Generating.class);
            }
        } finally {
            pool.shutdownNow();
        }

        Integer taskCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'EXPLANATION' AND result_key = ?",
                Integer.class,
                key);
        assertThat(taskCount).isEqualTo(1);

        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(1);

        Integer publishedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.output WHERE feature = 'EXPLANATION' AND result_key = ? AND published_at IS NOT NULL",
                Integer.class,
                key);
        assertThat(publishedCount).isEqualTo(1);

        AiBlockState firstRead = taskService.requestOrRead(spec, context);
        AiBlockState secondRead = taskService.requestOrRead(spec, context);
        assertThat(firstRead).isInstanceOf(AiBlockState.Ready.class);
        assertThat(secondRead).isInstanceOf(AiBlockState.Ready.class);
        assertThat(((AiBlockState.Ready) firstRead).output().id())
                .isEqualTo(((AiBlockState.Ready) secondRead).output().id());
    }

    @Test
    void concurrentRetryAfterExhaustedFailureCreatesExactlyOneNewTaskAndCountsEachCallUsageOnce() throws Exception {
        UUID owner = UUID.randomUUID();
        String key = "ac6-retry-" + UUID.randomUUID();
        StubContext context = new StubContext(key, owner, "vi", "Explain sequence");
        spec.putContext(context);

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Retryable("TIMEOUT", null, null, "timed out"));

        assertThat(taskService.requestOrRead(spec, context)).isInstanceOf(AiBlockState.Generating.class);
        assertThat(worker.drainAll()).isEqualTo(1);
        assertThat(modelGateway.callCount()).isEqualTo(3);
        assertThat(taskService.readState(spec, context, AiTaskService.CreateGate.Allowed::new))
                .isInstanceOf(AiBlockState.Failed.class);

        modelGateway.setHandler((target, request, timeout) ->
                new CallOutcome.Ok("{\"answer\":\"u5 = 14\"}", target.model(), new Usage(90, 35)));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<AiBlockState> webRetry = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return taskService.requestOrRead(spec, context);
            });
            Future<AiBlockState> appRetry = pool.submit(() -> {
                ready.countDown();
                assertThat(start.await(5, TimeUnit.SECONDS)).isTrue();
                return taskService.requestOrRead(spec, context);
            });
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            assertThat(webRetry.get(10, TimeUnit.SECONDS)).isInstanceOf(AiBlockState.Generating.class);
            assertThat(appRetry.get(10, TimeUnit.SECONDS)).isInstanceOf(AiBlockState.Generating.class);
        } finally {
            pool.shutdownNow();
        }

        assertThat(worker.drainAll()).isEqualTo(1);

        Integer totalTasks = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.task WHERE feature = 'EXPLANATION' AND result_key = ?",
                Integer.class,
                key);
        Integer publishedOutputs = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.output WHERE feature = 'EXPLANATION' AND result_key = ? AND published_at IS NOT NULL",
                Integer.class,
                key);
        Integer totalModelCalls = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.model_call WHERE task_id IN (SELECT id FROM ai.task WHERE result_key = ?)",
                Integer.class,
                key);
        Long sumInputTokens = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(input_tokens), 0) FROM ai.model_call WHERE task_id IN (SELECT id FROM ai.task WHERE result_key = ?)",
                Long.class,
                key);
        Long sumOutputTokens = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(output_tokens), 0) FROM ai.model_call WHERE task_id IN (SELECT id FROM ai.task WHERE result_key = ?)",
                Long.class,
                key);

        assertThat(totalTasks).isEqualTo(2);
        assertThat(publishedOutputs).isEqualTo(1);
        assertThat(totalModelCalls).isEqualTo(4);
        assertThat(sumInputTokens).isEqualTo(90L);
        assertThat(sumOutputTokens).isEqualTo(35L);
    }
}
