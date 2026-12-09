package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskService.CreateGate;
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
class AiTaskLatencyIT extends AbstractIntegrationTest {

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
                "https://slow-provider.example.test/v1",
                "gpt-6.1-terra",
                "sk-test-latency-1111");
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
    void requestOrReadReturnsUnder500MsEvenWhenProviderStalls30SecondsAndRechecksCreatePermission() throws Exception {
        UUID owner = UUID.randomUUID();
        String key = "ac8-slow-" + UUID.randomUUID();
        StubContext ctx = new StubContext(key, owner, "vi", "Slow provider question");
        spec.putContext(ctx);

        CountDownLatch slowCallEntered = new CountDownLatch(1);
        CountDownLatch releaseSlowCall = new CountDownLatch(1);
        modelGateway.setHandler((target, request, timeout) -> {
            slowCallEntered.countDown();
            try {
                releaseSlowCall.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return new CallOutcome.Ok("{\"answer\":\"eventually\"}", target.model(), new Usage(10, 5));
        });

        long startCreateNanos = System.nanoTime();
        AiBlockState created = taskService.requestOrRead(spec, ctx);
        Duration createElapsed = Duration.ofNanos(System.nanoTime() - startCreateNanos);

        assertThat(created).isInstanceOf(AiBlockState.Generating.class);
        assertThat(createElapsed).isLessThanOrEqualTo(Duration.ofMillis(500));
        assertThat(modelGateway.callCount()).isZero();

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> workerRun = pool.submit(() -> worker.processNext());
            assertThat(slowCallEntered.await(5, TimeUnit.SECONDS)).isTrue();

            long startPollNanos = System.nanoTime();
            AiBlockState polled = taskService.requestOrRead(spec, ctx);
            Duration pollElapsed = Duration.ofNanos(System.nanoTime() - startPollNanos);

            assertThat(polled).isInstanceOf(AiBlockState.Generating.class);
            assertThat(pollElapsed).isLessThanOrEqualTo(Duration.ofMillis(500));

            releaseSlowCall.countDown();
            assertThat(workerRun.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseSlowCall.countDown();
            pool.shutdownNow();
        }

        modelGateway.reset();
        String retryKey = "ac8-recheck-" + UUID.randomUUID();
        StubContext retryCtx = new StubContext(retryKey, owner, "vi", "Permission re-check");
        spec.putContext(retryCtx);
        modelGateway.setHandler((t, r, to) -> new CallOutcome.Fatal("HTTP_4XX", 400, "err", "fail"));

        AtomicBoolean hasBenefit = new AtomicBoolean(true);
        AiBlockState firstReq = taskService.requestOrRead(
                spec, retryCtx, () -> hasBenefit.get() ? new CreateGate.Allowed() : new CreateGate.Denied(new AiBlockState.NoBenefit()));
        assertThat(firstReq).isInstanceOf(AiBlockState.Generating.class);
        assertThat(worker.drainAll()).isEqualTo(1);

        hasBenefit.set(false);
        AiBlockState retryReq = taskService.requestOrRead(
                spec, retryCtx, () -> hasBenefit.get() ? new CreateGate.Allowed() : new CreateGate.Denied(new AiBlockState.NoBenefit()));
        assertThat(retryReq).isInstanceOf(AiBlockState.NoBenefit.class);
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE result_key = ?", Integer.class, retryKey))
                .isEqualTo(1);
    }
}
