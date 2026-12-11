package vn.unicom.thi360.ai.application.task;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.FailedTask;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.OutputDraft;
import vn.unicom.thi360.ai.application.task.LeasedTaskWriter.ReserveOutcome;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator.MediaStepPayload;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator.Preparation;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.AudioSeconds;
import vn.unicom.thi360.ai.domain.CallOutcome;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.ContentGuard;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.LeaseToken;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelGateway;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.ResolvedTarget;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiModelCallRepository;
import vn.unicom.thi360.ai.infrastructure.AiRuntimeProperties;
import vn.unicom.thi360.ai.infrastructure.AiTargetResolver;
import vn.unicom.thi360.ai.infrastructure.AiTaskRepository;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AiTaskRecorder;

@Component
@Profile("worker")
public class AiTaskWorker implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(AiTaskWorker.class);

    private static final Set<String> VALID_CALL_OUTCOMES = Set.of(
            "OK", "TIMEOUT", "HTTP_5XX", "HTTP_429", "HTTP_4XX", "NO_RESPONSE", "INVALID_RESULT");

    public interface ExecutionHook {
        ExecutionHook NOOP = new ExecutionHook() {};

        default void afterClaim(TaskRow claimed, LeaseToken token) {}

        default void beforeModelCall(TaskRow claimed, LeaseToken token, int callNo, UUID callId) {}

        default void afterModelCallBeforePersist(
                TaskRow claimed, LeaseToken token, int callNo, UUID callId, CallOutcome outcome) {}
    }

    private final AiTaskRepository taskRepository;
    private final AiConfigRepository configRepository;
    private final AiTargetResolver targetResolver;
    private final AiModelCallRepository modelCallRepository;
    private final LeasedTaskWriter leasedWriter;
    private final MediaStepCoordinator mediaCoordinator;
    private final TaskSpecRegistry specRegistry;
    private final ObjectProvider<ModelGateway> modelGatewayProvider;
    private final AiTaskRecorder aiTaskRecorder;
    private final AiRuntimeProperties runtimeProperties;
    private final TransactionTemplate requiresNewTx;
    private final Clock clock;
    private final ScheduledExecutorService heartbeatExecutor;

    public AiTaskWorker(
            AiTaskRepository taskRepository,
            AiConfigRepository configRepository,
            AiTargetResolver targetResolver,
            AiModelCallRepository modelCallRepository,
            LeasedTaskWriter leasedWriter,
            MediaStepCoordinator mediaCoordinator,
            TaskSpecRegistry specRegistry,
            ObjectProvider<ModelGateway> modelGatewayProvider,
            AiTaskRecorder aiTaskRecorder,
            AiRuntimeProperties runtimeProperties,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.taskRepository = Objects.requireNonNull(taskRepository);
        this.configRepository = Objects.requireNonNull(configRepository);
        this.targetResolver = Objects.requireNonNull(targetResolver);
        this.modelCallRepository = Objects.requireNonNull(modelCallRepository);
        this.leasedWriter = Objects.requireNonNull(leasedWriter);
        this.mediaCoordinator = Objects.requireNonNull(mediaCoordinator);
        this.specRegistry = Objects.requireNonNull(specRegistry);
        this.modelGatewayProvider = Objects.requireNonNull(modelGatewayProvider);
        this.aiTaskRecorder = Objects.requireNonNull(aiTaskRecorder);
        this.runtimeProperties = Objects.requireNonNull(runtimeProperties);
        this.requiresNewTx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = Objects.requireNonNull(clock);
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "ai-task-lease-heartbeat");
            t.setDaemon(true);
            return t;
        });
    }

    public boolean processNext() {
        return processNext(ExecutionHook.NOOP);
    }

    public boolean processNext(ExecutionHook hook) {
        Optional<TaskRow> claimed = claimNextWithAudit();
        if (claimed.isEmpty()) {
            return false;
        }
        executeClaimed(claimed.get(), hook == null ? ExecutionHook.NOOP : hook);
        return true;
    }

    public boolean processTaskById(UUID taskId) {
        return processTaskById(taskId, ExecutionHook.NOOP);
    }

    public boolean processTaskById(UUID taskId, ExecutionHook hook) {
        Optional<TaskRow> claimed = claimByIdWithAudit(taskId);
        if (claimed.isEmpty()) {
            return false;
        }
        executeClaimed(claimed.get(), hook == null ? ExecutionHook.NOOP : hook);
        return true;
    }

    public int drainAll() {
        int count = 0;
        while (processNext()) {
            count++;
        }
        return count;
    }

    public int sweepStaleModelCalls() {
        Instant now = Instant.now(clock);
        Duration cutoffAge = runtimeProperties.callTimeout().multipliedBy(2);
        return modelCallRepository.sweepStalePendingCalls(now.minus(cutoffAge), now);
    }

    private Optional<TaskRow> claimNextWithAudit() {
        return requiresNewTx.execute(status -> {
            Instant now = Instant.now(clock);
            Instant leaseUntil = now.plus(runtimeProperties.lease());
            Optional<TaskRow> claimed = taskRepository.claimNext(now, leaseUntil);
            claimed.ifPresent(this::recordRunningAuditIfMain);
            return claimed;
        });
    }

    private Optional<TaskRow> claimByIdWithAudit(UUID taskId) {
        return requiresNewTx.execute(status -> {
            Instant now = Instant.now(clock);
            Instant leaseUntil = now.plus(runtimeProperties.lease());
            Optional<TaskRow> claimed = taskRepository.claimById(taskId, now, leaseUntil);
            claimed.ifPresent(this::recordRunningAuditIfMain);
            return claimed;
        });
    }

    private void recordRunningAuditIfMain(TaskRow row) {
        AiTask.Feature auditFeature = LeasedTaskWriter.toAuditFeature(row.feature());
        if (auditFeature != null) {
            aiTaskRecorder.record(
                    row.id(),
                    UUID.randomUUID(),
                    auditFeature,
                    AiTask.State.RUNNING,
                    LeasedTaskWriter.runningAuditVersion(row.leaseEpoch()),
                    null);
        }
    }

    private void executeClaimed(TaskRow task, ExecutionHook hook) {
        LeaseToken token = new LeaseToken(task.id(), task.leaseEpoch());
        AtomicBoolean active = new AtomicBoolean(true);
        long heartbeatMs = Math.max(100L, runtimeProperties.heartbeatInterval().toMillis());
        ScheduledFuture<?> heartbeat = heartbeatExecutor.scheduleWithFixedDelay(
                () -> {
                    if (!active.get()) {
                        return;
                    }
                    try {
                        int renewed = leasedWriter.renewLease(
                                token, Instant.now(clock).plus(runtimeProperties.lease()));
                        if (renewed == 0) {
                            active.set(false);
                        }
                    } catch (RuntimeException ex) {
                        log.debug("Heartbeat renewal failed for task {}", task.id(), ex);
                    }
                },
                heartbeatMs,
                heartbeatMs,
                TimeUnit.MILLISECONDS);
        try {
            hook.afterClaim(task, token);
            if (task.isMediaStep()) {
                executeMediaStep(task, token, hook);
            } else {
                executeMainTask(task, token, hook);
            }
        } finally {
            active.set(false);
            heartbeat.cancel(false);
        }
    }

    private void executeMediaStep(TaskRow task, LeaseToken token, ExecutionHook hook) {
        MediaKind kind = MediaKind.fromTaskFeature(task.feature());
        Optional<MediaTexts.Entry> existingText = mediaCoordinator.findExistingMediaText(task);
        if (existingText.isPresent()) {
            MediaTexts.Entry entry = existingText.get();
            leasedWriter.completeMediaStep(
                    token, entry.assetId(), entry.contentDigest(), kind, entry.text(), entry.model(), Instant.now(clock));
            return;
        }
        StoredAiConfig config = configRepository.load();
        Optional<ResolvedTarget> resolvedTarget = targetResolver.resolve(config, kind.connectionRole());
        if (resolvedTarget.isEmpty()) {
            failTask(token, task, Failure.PROVIDER_UNAVAILABLE, Instant.now(clock));
            return;
        }

        MediaStepPayload payload = mediaCoordinator.loadMediaStepPayload(task);
        if (payload instanceof MediaStepPayload.SourceUnavailable) {
            failTask(token, task, Failure.SOURCE_UNAVAILABLE, Instant.now(clock));
            return;
        }

        MediaStepPayload.Ready ready = (MediaStepPayload.Ready) payload;
        ResolvedTarget target = resolvedTarget.get();
        ModelGateway gateway = modelGatewayProvider.getIfAvailable();
        if (gateway == null) {
            failTask(token, task, Failure.PROVIDER_UNAVAILABLE, Instant.now(clock));
            return;
        }

        Failure lastFailure = Failure.TIMEOUT;
        while (true) {
            Instant now = Instant.now(clock);
            Instant callLeaseUntil = now.plus(runtimeProperties.callTimeout()).plus(runtimeProperties.lease());
            ReserveOutcome reserved = leasedWriter.reserveModelCall(
                    token,
                    kind.usageFeature(),
                    config.version(),
                    target.model(),
                    ready.audioSeconds(),
                    now,
                    callLeaseUntil);
            if (reserved instanceof ReserveOutcome.LostLease) {
                return;
            }
            if (reserved instanceof ReserveOutcome.BudgetExhausted) {
                failTask(token, task, lastFailure, Instant.now(clock));
                return;
            }

            ReserveOutcome.Reserved call = (ReserveOutcome.Reserved) reserved;
            hook.beforeModelCall(task, token, call.callNo(), call.callId());
            CallOutcome outcome = safeCall(gateway, target, ready.request());
            hook.afterModelCallBeforePersist(task, token, call.callNo(), call.callId(), outcome);

            Instant finishedAt = Instant.now(clock);
            if (outcome instanceof CallOutcome.Ok ok) {
                String text = ok.text();
                String effectiveModel = ok.modelReturned() != null && !ok.modelReturned().isBlank()
                        ? ok.modelReturned()
                        : target.model();
                if (text == null || text.isBlank()) {
                    modelCallRepository.recordResult(
                            call.callId(), "INVALID_RESULT", effectiveModel, ok.usage(), null, null, finishedAt);
                    failTask(token, task, Failure.INVALID_RESULT, finishedAt);
                    return;
                }
                modelCallRepository.recordResult(
                        call.callId(), "OK", effectiveModel, ok.usage(), null, null, finishedAt);
                leasedWriter.completeMediaStep(
                        token, ready.assetId(), ready.contentDigest(), kind, text.trim(), effectiveModel, finishedAt);
                return;
            }
            if (outcome instanceof CallOutcome.Fatal fatal) {
                String dbOutcome = normalizeOutcome(fatal.outcome(), "HTTP_4XX");
                modelCallRepository.recordResult(
                        call.callId(), dbOutcome, null, null, fatal.httpStatus(), fatal.providerCode(), finishedAt);
                Failure mapped = "INVALID_RESULT".equals(dbOutcome)
                        ? Failure.INVALID_RESULT
                        : Failure.PROVIDER_UNAVAILABLE;
                failTask(token, task, mapped, finishedAt);
                return;
            }
            CallOutcome.Retryable retryable = (CallOutcome.Retryable) outcome;
            String dbOutcome = normalizeOutcome(retryable.outcome(), "NO_RESPONSE");
            modelCallRepository.recordResult(
                    call.callId(), dbOutcome, null, null, retryable.httpStatus(), retryable.providerCode(), finishedAt);
            lastFailure = "TIMEOUT".equals(dbOutcome) ? Failure.TIMEOUT : Failure.PROVIDER_UNAVAILABLE;
        }
    }

    @SuppressWarnings("unchecked")
    private <C, O> void executeMainTask(TaskRow task, LeaseToken token, ExecutionHook hook) {
        Optional<TaskSpec<?, ?>> foundSpec = specRegistry.find(task.feature());
        if (foundSpec.isEmpty()) {
            failTask(token, task, Failure.PROVIDER_UNAVAILABLE, Instant.now(clock));
            return;
        }
        TaskSpec<C, O> spec = (TaskSpec<C, O>) foundSpec.get();

        StoredAiConfig config = configRepository.load();
        Optional<ResolvedTarget> resolvedTarget = targetResolver.resolve(config, ConnectionRole.MAIN);
        if (resolvedTarget.isEmpty()) {
            failTask(token, task, Failure.PROVIDER_UNAVAILABLE, Instant.now(clock));
            return;
        }

        Optional<C> loadedContext = spec.loadContext(task);
        if (loadedContext.isEmpty()) {
            failTask(token, task, Failure.SOURCE_UNAVAILABLE, Instant.now(clock));
            return;
        }
        C context = loadedContext.get();

        Preparation prep = mediaCoordinator.prepareForMainTask(spec.requiredMedia(context));
        while (prep instanceof Preparation.NeedsSteps needsSteps) {
            int parked = leasedWriter.parkWaitingForSteps(token, needsSteps.missingSteps(), Instant.now(clock));
            if (parked >= 0) {
                return;
            }
            prep = mediaCoordinator.prepareForMainTask(spec.requiredMedia(context));
        }
        if (prep instanceof Preparation.SourceUnavailable) {
            failTask(token, task, Failure.SOURCE_UNAVAILABLE, Instant.now(clock));
            return;
        }

        Preparation.Ready mediaReady = (Preparation.Ready) prep;
        ModelRequest request = spec.buildRequest(context, mediaReady.mediaTexts());
        ResolvedTarget target = resolvedTarget.get();
        ModelGateway gateway = modelGatewayProvider.getIfAvailable();
        if (gateway == null) {
            failTask(token, task, Failure.PROVIDER_UNAVAILABLE, Instant.now(clock));
            return;
        }

        UsageFeature usageFeature = spec.usageFeature();
        Failure lastFailure = Failure.TIMEOUT;
        while (true) {
            Instant now = Instant.now(clock);
            Instant callLeaseUntil = now.plus(runtimeProperties.callTimeout()).plus(runtimeProperties.lease());
            ReserveOutcome reserved = leasedWriter.reserveModelCall(
                    token,
                    usageFeature,
                    config.version(),
                    target.model(),
                    null,
                    now,
                    callLeaseUntil);
            if (reserved instanceof ReserveOutcome.LostLease) {
                return;
            }
            if (reserved instanceof ReserveOutcome.BudgetExhausted) {
                failTask(token, task, lastFailure, Instant.now(clock));
                return;
            }

            ReserveOutcome.Reserved call = (ReserveOutcome.Reserved) reserved;
            hook.beforeModelCall(task, token, call.callNo(), call.callId());
            CallOutcome outcome = safeCall(gateway, target, request);
            hook.afterModelCallBeforePersist(task, token, call.callNo(), call.callId(), outcome);

            Instant finishedAt = Instant.now(clock);
            if (outcome instanceof CallOutcome.Ok ok) {
                String effectiveModel = ok.modelReturned() != null && !ok.modelReturned().isBlank()
                        ? ok.modelReturned()
                        : target.model();
                ParseResult<O> parsed = safeParse(spec, context, ok.text());
                if (parsed instanceof ParseResult.Invalid<O> invalid) {
                    log.warn("AI result rejected by validator feature={} taskId={} reason=\"{}\"",
                            task.feature(), task.id(), abbreviate(invalid.reason()));
                    modelCallRepository.recordResult(
                            call.callId(), "INVALID_RESULT", effectiveModel, ok.usage(), null, null, finishedAt);
                    failTask(token, task, Failure.INVALID_RESULT, finishedAt);
                    return;
                }
                O output = ((ParseResult.Valid<O>) parsed).output();
                Map<String, Object> contentMap = spec.toContentMap(output);
                if (contentMap == null || !ContentGuard.isSafeContent(contentMap)) {
                    modelCallRepository.recordResult(
                            call.callId(), "INVALID_RESULT", effectiveModel, ok.usage(), null, null, finishedAt);
                    failTask(token, task, Failure.INVALID_RESULT, finishedAt);
                    return;
                }
                modelCallRepository.recordResult(
                        call.callId(), "OK", effectiveModel, ok.usage(), null, null, finishedAt);

                OutputDraft draft = new OutputDraft(
                        task,
                        spec.scopeKey(context),
                        contentMap,
                        spec.schemaVersion(),
                        spec.promptVersion(),
                        spec.citedItems(context, output),
                        spec.aiTaskFeature());
                leasedWriter.completeMainTask(
                        token,
                        draft,
                        () -> spec.stillCurrent(task),
                        outputId -> spec.onPublished(task, outputId, output),
                        finishedAt);
                return;
            }
            if (outcome instanceof CallOutcome.Fatal fatal) {
                String dbOutcome = normalizeOutcome(fatal.outcome(), "HTTP_4XX");
                modelCallRepository.recordResult(
                        call.callId(), dbOutcome, null, null, fatal.httpStatus(), fatal.providerCode(), finishedAt);
                Failure mapped = "INVALID_RESULT".equals(dbOutcome)
                        ? Failure.INVALID_RESULT
                        : Failure.PROVIDER_UNAVAILABLE;
                failTask(token, task, mapped, finishedAt);
                return;
            }
            CallOutcome.Retryable retryable = (CallOutcome.Retryable) outcome;
            String dbOutcome = normalizeOutcome(retryable.outcome(), "NO_RESPONSE");
            modelCallRepository.recordResult(
                    call.callId(), dbOutcome, null, null, retryable.httpStatus(), retryable.providerCode(), finishedAt);
            lastFailure = "TIMEOUT".equals(dbOutcome) ? Failure.TIMEOUT : Failure.PROVIDER_UNAVAILABLE;
        }
    }

    private void failTask(LeaseToken token, TaskRow task, Failure failure, Instant now) {
        leasedWriter.failTask(token, task, failure, now, this::notifySpecFailed);
    }

    private void notifySpecFailed(FailedTask failed) {
        specRegistry.find(failed.feature()).ifPresent(
                spec -> spec.onFailed(failed.resultKey(), failed.subject(), failed.failure()));
    }

    private CallOutcome safeCall(ModelGateway gateway, ResolvedTarget target, ModelRequest request) {
        try {
            CallOutcome outcome = gateway.call(target, request, runtimeProperties.callTimeout());
            return outcome != null
                    ? outcome
                    : new CallOutcome.Retryable("NO_RESPONSE", null, null, "null outcome");
        } catch (RuntimeException ex) {
            return new CallOutcome.Retryable("NO_RESPONSE", null, null, ex.getClass().getSimpleName());
        }
    }

    private <C, O> ParseResult<O> safeParse(TaskSpec<C, O> spec, C context, String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return new ParseResult.Invalid<>("blank output");
        }
        try {
            ParseResult<O> result = spec.parse(context, rawText);
            return result != null ? result : new ParseResult.Invalid<>("null parse result");
        } catch (RuntimeException ex) {
            return new ParseResult.Invalid<>(ex.getMessage());
        }
    }

    private static String normalizeOutcome(String raw, String fallback) {
        return raw != null && VALID_CALL_OUTCOMES.contains(raw) ? raw : fallback;
    }

    @Override
    public void destroy() {
        heartbeatExecutor.shutdownNow();
    }

    @Component
    @Profile("worker & !test")
    @ConditionalOnProperty(
            name = "thi360.ai.scheduling.enabled",
            havingValue = "true",
            matchIfMissing = true)
    public static class Scheduler {

        private final AiTaskWorker worker;

        public Scheduler(AiTaskWorker worker) {
            this.worker = Objects.requireNonNull(worker);
        }

        @Scheduled(fixedDelayString = "${thi360.ai.poll-delay:PT2S}")
        public void poll() {
            worker.sweepStaleModelCalls();
            for (int i = 0; i < 20; i++) {
                if (!worker.processNext()) {
                    break;
                }
            }
        }
    }

    private static String abbreviate(String reason) {
        if (reason == null) {
            return "";
        }
        String oneLine = reason.replace('\n', ' ').replace('\r', ' ');
        return oneLine.length() <= 300 ? oneLine : oneLine.substring(0, 300) + "…";
    }
}
