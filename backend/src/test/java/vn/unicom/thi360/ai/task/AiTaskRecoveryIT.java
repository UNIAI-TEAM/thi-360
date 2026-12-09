package vn.unicom.thi360.ai.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.Usage;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubContext;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubExplanationSpec;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubModelGateway;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetKind;
import vn.unicom.thi360.shared.testapi.MutableClock;

@Import(AiTaskTestSupport.TestRuntimeConfig.class)
class AiTaskRecoveryIT extends AbstractIntegrationTest {

    private static final class SimulatedWorkerCrash extends RuntimeException {}

    @Autowired private AiTaskService taskService;
    @Autowired private AiTaskWorker worker;
    @Autowired private TaskSpecRegistry specRegistry;
    @Autowired private StubModelGateway modelGateway;
    @Autowired private StubAssetContentPort assetContentPort;
    @Autowired private AiSecretCipher secretCipher;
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
                "sk-test-recovery-1111");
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
    void workerStopsAtBothBoundaries_reclaimedAfterLeaseExpiryConvergesCleanly() {
        UUID owner = UUID.randomUUID();

        String keyA = "ac10-boundary-a-" + UUID.randomUUID();
        StubContext ctxA = new StubContext(keyA, owner, "vi", "Boundary A");
        spec.putContext(ctxA);
        taskService.requestOrRead(spec, ctxA);

        assertThatThrownBy(() -> worker.processNext(new AiTaskWorker.ExecutionHook() {
            @Override
            public void afterClaim(TaskRow claimed, LeaseToken token) {
                throw new SimulatedWorkerCrash();
            }
        })).isInstanceOf(SimulatedWorkerCrash.class);

        assertThat(taskState(keyA)).isEqualTo("RUNNING");
        assertThat(modelGateway.callCount()).isZero();

        mutableClock.advance(Duration.ofSeconds(45));
        assertThat(worker.processNext()).isTrue();

        assertThat(taskState(keyA)).isEqualTo("COMPLETED");
        assertThat(callsSent(keyA)).isEqualTo(1);
        assertThat(publishedCount(keyA)).isEqualTo(1);

        String keyB = "ac10-boundary-b-" + UUID.randomUUID();
        StubContext ctxB = new StubContext(keyB, owner, "vi", "Boundary B");
        spec.putContext(ctxB);
        taskService.requestOrRead(spec, ctxB);

        assertThatThrownBy(() -> worker.processNext(new AiTaskWorker.ExecutionHook() {
            @Override
            public void afterModelCallBeforePersist(
                    TaskRow claimed, LeaseToken token, int callNo, UUID callId, CallOutcome outcome) {
                throw new SimulatedWorkerCrash();
            }
        })).isInstanceOf(SimulatedWorkerCrash.class);

        assertThat(taskState(keyB)).isEqualTo("RUNNING");
        assertThat(callsSent(keyB)).isEqualTo(1);

        mutableClock.advance(Duration.ofSeconds(120));
        assertThat(worker.processNext()).isTrue();

        assertThat(taskState(keyB)).isEqualTo("COMPLETED");
        assertThat(callsSent(keyB)).isLessThanOrEqualTo(3);
        assertThat(publishedCount(keyB)).isEqualTo(1);
        assertThat(waitingRowsCount()).isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void staleWorkerResumes_AFailsBSucceeds(boolean isMediaStep) throws Exception {
        TargetTask target = prepareTargetTask(isMediaStep, "ac13-s1-" + isMediaStep);
        CountDownLatch workerACalled = new CountDownLatch(1);
        CountDownLatch releaseWorkerA = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        modelGateway.setHandler((t, req, timeout) -> {
            int seq = callSeq.incrementAndGet();
            if (seq == 1) {
                workerACalled.countDown();
                awaitLatch(releaseWorkerA);
                return new CallOutcome.Fatal("HTTP_4XX", 400, "bad_request", "stale A fails");
            }
            if (req instanceof ModelRequest.ImagePrompt) {
                return new CallOutcome.Ok("Valid image description from B", t.model(), new Usage(30, 10));
            }
            return new CallOutcome.Ok("{\"answer\":\"valid from B\"}", t.model(), new Usage(40, 15));
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> workerA = pool.submit(() -> worker.processTaskById(target.targetTaskId()));
            assertThat(workerACalled.await(5, TimeUnit.SECONDS)).isTrue();

            mutableClock.advance(Duration.ofSeconds(120));
            CountDownLatch workerBClaimed = new CountDownLatch(1);
            CountDownLatch releaseWorkerB = new CountDownLatch(1);

            Future<Boolean> workerB = pool.submit(() -> worker.processTaskById(
                    target.targetTaskId(),
                    new AiTaskWorker.ExecutionHook() {
                        @Override
                        public void afterClaim(TaskRow claimed, LeaseToken token) {
                            workerBClaimed.countDown();
                            awaitLatch(releaseWorkerB);
                        }
                    }));

            assertThat(workerBClaimed.await(5, TimeUnit.SECONDS)).isTrue();
            releaseWorkerA.countDown();
            assertThat(workerA.get(10, TimeUnit.SECONDS)).isTrue();

            assertThat(taskStateById(target.targetTaskId())).isEqualTo("RUNNING");
            if (isMediaStep) {
                assertThat(taskStateById(target.mainTaskId())).isEqualTo("REQUESTED");
            }

            releaseWorkerB.countDown();
            assertThat(workerB.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(taskStateById(target.targetTaskId())).isEqualTo("COMPLETED");
        assertThat(taskFailureById(target.targetTaskId())).isNull();
        if (isMediaStep) {
            assertThat(waitingRowsCount()).isZero();
            assertThat(taskStateById(target.mainTaskId())).isEqualTo("REQUESTED");
            assertThat(worker.drainAll()).isEqualTo(1);
            assertThat(taskStateById(target.mainTaskId())).isEqualTo("COMPLETED");
            assertThat(publishedCountByTask(target.mainTaskId())).isEqualTo(1);
        } else {
            assertThat(publishedCountByTask(target.mainTaskId())).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void staleWorkerResumes_BFailsASucceeds(boolean isMediaStep) throws Exception {
        TargetTask target = prepareTargetTask(isMediaStep, "ac13-s2-" + isMediaStep);
        CountDownLatch workerACalled = new CountDownLatch(1);
        CountDownLatch releaseWorkerA = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);

        modelGateway.setHandler((t, req, timeout) -> {
            int seq = callSeq.incrementAndGet();
            if (seq == 1) {
                workerACalled.countDown();
                awaitLatch(releaseWorkerA);
                if (req instanceof ModelRequest.ImagePrompt) {
                    return new CallOutcome.Ok("Stale A image description", t.model(), new Usage(70, 25));
                }
                return new CallOutcome.Ok("{\"answer\":\"stale A output\"}", t.model(), new Usage(70, 25));
            }
            return new CallOutcome.Fatal("HTTP_4XX", 400, "invalid_request", "B fails terminally");
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> workerA = pool.submit(() -> worker.processTaskById(target.targetTaskId()));
            assertThat(workerACalled.await(5, TimeUnit.SECONDS)).isTrue();

            mutableClock.advance(Duration.ofSeconds(150));
            assertThat(worker.sweepStaleModelCalls()).isEqualTo(1);

            Future<Boolean> workerB = pool.submit(() -> worker.processTaskById(target.targetTaskId()));
            assertThat(workerB.get(10, TimeUnit.SECONDS)).isTrue();

            assertThat(taskStateById(target.targetTaskId())).isEqualTo("FAILED");
            if (isMediaStep) {
                assertThat(taskStateById(target.mainTaskId())).isEqualTo("FAILED");
                assertThat(waitingRowsCount()).isZero();
            }

            releaseWorkerA.countDown();
            assertThat(workerA.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(taskStateById(target.targetTaskId())).isEqualTo("FAILED");
        assertThat(publishedCountByTask(target.mainTaskId())).isZero();
        if (isMediaStep) {
            assertThat(taskStateById(target.mainTaskId())).isEqualTo("FAILED");
            assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.media_text", Integer.class)).isZero();
        }
        assertThat(waitingRowsCount()).isZero();

        Long recordedInput = jdbcTemplate.queryForObject(
                "SELECT SUM(input_tokens) FROM ai.model_call WHERE task_id = ? AND outcome = 'NO_RESPONSE'",
                Long.class,
                target.targetTaskId());
        Long recordedOutput = jdbcTemplate.queryForObject(
                "SELECT SUM(output_tokens) FROM ai.model_call WHERE task_id = ? AND outcome = 'NO_RESPONSE'",
                Long.class,
                target.targetTaskId());
        assertThat(recordedInput).isEqualTo(70L);
        assertThat(recordedOutput).isEqualTo(25L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void staleWorkerResumes_TwoCallsNearTimeout(boolean isMediaStep) throws Exception {
        TargetTask target = prepareTargetTask(isMediaStep, "ac13-s3-" + isMediaStep);
        CountDownLatch workerAOnCall2 = new CountDownLatch(1);
        CountDownLatch releaseWorkerACall2 = new CountDownLatch(1);
        AtomicInteger callSeq = new AtomicInteger(0);
        AtomicReference<UUID> call2Id = new AtomicReference<>();

        modelGateway.setHandler((t, req, timeout) -> {
            int seq = callSeq.incrementAndGet();
            if (seq == 1) {
                return new CallOutcome.Retryable("TIMEOUT", null, null, "call 1 timeout");
            }
            if (seq == 2) {
                workerAOnCall2.countDown();
                awaitLatch(releaseWorkerACall2);
                return new CallOutcome.Retryable("TIMEOUT", null, null, "call 2 timeout");
            }
            return new CallOutcome.Retryable("TIMEOUT", null, null, "call 3 timeout");
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> workerA = pool.submit(() -> worker.processTaskById(
                    target.targetTaskId(),
                    new AiTaskWorker.ExecutionHook() {
                        @Override
                        public void beforeModelCall(TaskRow claimed, LeaseToken token, int callNo, UUID callId) {
                            if (callNo == 2) {
                                call2Id.set(callId);
                            }
                        }
                    }));

            assertThat(workerAOnCall2.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(call2Id.get()).isNotNull();

            mutableClock.advance(Duration.ofSeconds(120));
            Future<Boolean> workerB = pool.submit(() -> worker.processTaskById(target.targetTaskId()));
            assertThat(workerB.get(10, TimeUnit.SECONDS)).isTrue();

            releaseWorkerACall2.countDown();
            assertThat(workerA.get(10, TimeUnit.SECONDS)).isTrue();
        } finally {
            pool.shutdownNow();
        }

        assertThat(modelGateway.callCount()).isEqualTo(3);
        Integer callRows = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.model_call WHERE task_id = ?",
                Integer.class,
                target.targetTaskId());
        assertThat(callRows).isEqualTo(3);
        assertThat(taskStateById(target.targetTaskId())).isEqualTo("FAILED");
        assertThat(taskFailureById(target.targetTaskId())).isEqualTo("TIMEOUT");
        assertThat(publishedCountByTask(target.mainTaskId())).isZero();
        assertThat(waitingRowsCount()).isZero();
        if (isMediaStep) {
            assertThat(taskStateById(target.mainTaskId())).isEqualTo("FAILED");
            assertThat(taskFailureById(target.mainTaskId())).isEqualTo("TIMEOUT");
        }
    }

    private record TargetTask(UUID mainTaskId, UUID targetTaskId) {}

    private TargetTask prepareTargetTask(boolean isMediaStep, String keyPrefix) {
        UUID owner = UUID.randomUUID();
        String key = keyPrefix + "-" + UUID.randomUUID();
        List<MediaAssetRef> media = List.of();
        if (isMediaStep) {
            UUID imgId = UUID.randomUUID();
            assetContentPort.put(imgId, AssetKind.IMAGE, "fig.png", "image/png", new byte[] {1, 2, 3, 4});
            media = List.of(new MediaAssetRef(imgId, MediaKind.IMAGE_DESCRIPTION));
        }
        StubContext ctx = new StubContext(key, "fp-" + key, owner, "vi", "Question prompt", media);
        spec.putContext(ctx);
        taskService.requestOrRead(spec, ctx);

        UUID mainTaskId = jdbcTemplate.queryForObject(
                "SELECT id FROM ai.task WHERE feature = 'EXPLANATION' AND result_key = ?",
                UUID.class,
                key);
        if (!isMediaStep) {
            return new TargetTask(mainTaskId, mainTaskId);
        }

        assertThat(worker.processTaskById(mainTaskId)).isTrue();
        UUID stepId = jdbcTemplate.queryForObject(
                "SELECT step_id FROM ai.task_wait WHERE task_id = ?",
                UUID.class,
                mainTaskId);
        assertThat(stepId).isNotNull();
        return new TargetTask(mainTaskId, stepId);
    }

    private String taskState(String resultKey) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM ai.task WHERE result_key = ?", String.class, resultKey);
    }

    private String taskStateById(UUID taskId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM ai.task WHERE id = ?", String.class, taskId);
    }

    private String taskFailureById(UUID taskId) {
        return jdbcTemplate.queryForObject(
                "SELECT failure FROM ai.task WHERE id = ?", String.class, taskId);
    }

    private int callsSent(String resultKey) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT calls_sent FROM ai.task WHERE result_key = ?", Integer.class, resultKey);
        return count == null ? 0 : count;
    }

    private int publishedCount(String resultKey) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.output WHERE result_key = ? AND published_at IS NOT NULL",
                Integer.class,
                resultKey);
        return count == null ? 0 : count;
    }

    private int publishedCountByTask(UUID taskId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM ai.output WHERE task_id = ? AND published_at IS NOT NULL",
                Integer.class,
                taskId);
        return count == null ? 0 : count;
    }

    private int waitingRowsCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM ai.task_wait", Integer.class);
        return count == null ? 0 : count;
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for latch");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for latch", ex);
        }
    }
}
