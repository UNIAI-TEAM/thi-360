package vn.unicom.thi360.notification.push.application;

import jakarta.annotation.PreDestroy;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.attempt.spi.NotificationPushContentPort;
import vn.unicom.thi360.attempt.spi.PushContent;
import vn.unicom.thi360.identity.spi.Delivery;
import vn.unicom.thi360.identity.spi.Delivery.UndeliverableReason;
import vn.unicom.thi360.identity.spi.PushDeviceDirectory;
import vn.unicom.thi360.identity.spi.RegistrationRef;
import vn.unicom.thi360.notification.push.domain.PushJobFailureReason;
import vn.unicom.thi360.notification.push.domain.PushRetrySchedule;
import vn.unicom.thi360.notification.push.domain.PushTemplates;
import vn.unicom.thi360.notification.push.domain.PushTemplates.RenderedPush;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.ClaimedPushJob;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.FailedJobInfo;
import vn.unicom.thi360.notification.push.infrastructure.PushJobStore.SweepResult;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.push.ChannelState;
import vn.unicom.thi360.shared.push.PushChannel;
import vn.unicom.thi360.shared.push.PushChannel.Platform;
import vn.unicom.thi360.shared.push.PushMessage;
import vn.unicom.thi360.shared.push.PushOutcome;

@Service
@EnableConfigurationProperties(PushWorkerProperties.class)
public class PushDispatcher {

    private static final Logger jobLog = LoggerFactory.getLogger("thi360.job");
    private static final int MAX_IN_FLIGHT = 64;
    private static final Duration LEASE_DURATION = Duration.ofSeconds(30);
    private static final Duration SEND_SAFETY_MARGIN = Duration.ofSeconds(15);
    private static final Duration RECORD_RETRY_SAFETY_MARGIN = Duration.ofSeconds(5);
    private static final Duration IO_TIMEOUT = Duration.ofSeconds(10);
    private static final int SWEEP_LIMIT = 500;
    private static final long INITIAL_RECORD_BACKOFF_MS = 25L;
    private static final long MAX_RECORD_BACKOFF_MS = 250L;

    public enum CycleState {
        IDLE,
        SATURATED,
        DISPATCHED
    }

    public record CycleResult(CycleState state, int claimed, int dispatched, CompletableFuture<Void> completion) {
        public static CycleResult idle() {
            return new CycleResult(CycleState.IDLE, 0, 0, CompletableFuture.completedFuture(null));
        }

        public static CycleResult saturated() {
            return new CycleResult(CycleState.SATURATED, 0, 0, CompletableFuture.completedFuture(null));
        }
    }

    private record PreparedSend(ClaimedPushJob job, PushMessage message) {}

    private record ResolveOutcome(
            List<PreparedSend> readyToSend,
            List<FailedJobInfo> failedInResolve,
            Set<RegistrationRef> deadSessionRefs,
            int permitsToRelease) {}

    private sealed interface PersistenceDecision
            permits PersistenceDecision.MarkAccepted,
                    PersistenceDecision.MarkFailed,
                    PersistenceDecision.ScheduleRetry {

        record MarkAccepted() implements PersistenceDecision {}

        record MarkFailed(PushJobFailureReason reason, boolean logChannelConfigWarning)
                implements PersistenceDecision {}

        record ScheduleRetry(Instant nextAttemptAt) implements PersistenceDecision {}
    }

    private final PushJobStore pushJobStore;
    private final PushDeviceDirectory pushDeviceDirectory;
    private final NotificationPushContentPort contentPort;
    private final PushChannelRegistry channelRegistry;
    private final PushMetrics pushMetrics;
    private final TransactionTemplate tx;
    private final Clock clock;

    private final ReentrantLock permitLock = new ReentrantLock();
    private final Condition permitReleased = permitLock.newCondition();
    private int availablePermits = MAX_IN_FLIGHT;
    private boolean shuttingDown = false;
    private final AtomicBoolean oddPlatformToggle = new AtomicBoolean(false);

    private final ExecutorService resultExecutor =
            Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("push-result-", 0).factory());

    public PushDispatcher(
            PushJobStore pushJobStore,
            PushDeviceDirectory pushDeviceDirectory,
            NotificationPushContentPort contentPort,
            PushChannelRegistry channelRegistry,
            PushMetrics pushMetrics,
            PlatformTransactionManager transactionManager,
            Clock clock) {
        this.pushJobStore = Objects.requireNonNull(pushJobStore);
        this.pushDeviceDirectory = Objects.requireNonNull(pushDeviceDirectory);
        this.contentPort = Objects.requireNonNull(contentPort);
        this.channelRegistry = Objects.requireNonNull(channelRegistry);
        this.pushMetrics = Objects.requireNonNull(pushMetrics);
        this.tx = new TransactionTemplate(Objects.requireNonNull(transactionManager));
        this.clock = Objects.requireNonNull(clock);
    }

    @PreDestroy
    public void shutdown() {
        signalShutdown();
        resultExecutor.shutdownNow();
    }

    public int runOnce() {
        CycleResult result = dispatchCycle(true);
        result.completion().join();
        return result.claimed();
    }

    public CycleResult dispatchCycle(boolean runSweep) {
        EnumMap<Platform, ChannelState> channelStates = prepareChannels();

        if (runSweep) {
            sweepExpired(channelStates);
        }

        int acquiredPermits = acquireAvailablePermits();
        if (acquiredPermits == 0) {
            return CycleResult.saturated();
        }

        List<Platform> readyPlatforms = new ArrayList<>(2);
        for (Platform platform : Platform.values()) {
            if (channelStates.get(platform) == ChannelState.READY) {
                readyPlatforms.add(platform);
            }
        }
        if (readyPlatforms.isEmpty()) {
            releasePermits(acquiredPermits);
            return CycleResult.idle();
        }

        UUID claimToken = Ids.newId();
        List<ClaimedPushJob> claimed;
        try {
            claimed = claimAcrossPlatforms(readyPlatforms, acquiredPermits, claimToken);
        } catch (RuntimeException ex) {
            releasePermits(acquiredPermits);
            throw ex;
        }

        int unusedPermits = acquiredPermits - claimed.size();
        if (unusedPermits > 0) {
            releasePermits(unusedPermits);
        }
        if (claimed.isEmpty()) {
            return CycleResult.idle();
        }

        Map<UUID, PushContent> contentByNotification;
        try {
            Set<UUID> notificationIds = new LinkedHashSet<>(claimed.size());
            for (ClaimedPushJob job : claimed) {
                notificationIds.add(job.notificationId());
            }
            contentByNotification = contentPort.find(notificationIds);
        } catch (RuntimeException ex) {
            releasePermits(claimed.size());
            throw ex;
        }

        ResolveOutcome resolveOutcome;
        try {
            resolveOutcome = tx.execute(status -> resolveAndCasBatch(claimed, contentByNotification));
        } catch (RuntimeException ex) {
            if (isRetryableLockOrSerializationError(ex)) {
                releaseBatchClaimsBestEffort(claimToken, claimed);
                releasePermits(claimed.size());
                jobLog.atWarn()
                        .addKeyValue("batchSize", claimed.size())
                        .addKeyValue("reason", "lock_or_serialization_conflict")
                        .log("Push resolve transaction rolled back; claims released");
                return new CycleResult(
                        CycleState.DISPATCHED, claimed.size(), 0, CompletableFuture.completedFuture(null));
            }
            releasePermits(claimed.size());
            throw ex;
        }

        if (resolveOutcome == null) {
            releasePermits(claimed.size());
            return CycleResult.idle();
        }

        // Send invariant (P-13): commit above is the last blocking operation before send().
        List<CompletableFuture<Void>> inFlight = new ArrayList<>(resolveOutcome.readyToSend().size());
        List<PreparedSend> skippedByInvariant = new ArrayList<>();
        int permitsToReleaseAfterSend = resolveOutcome.permitsToRelease();

        for (PreparedSend item : resolveOutcome.readyToSend()) {
            Instant now = clock.instant();
            if (now.plus(SEND_SAFETY_MARGIN).isAfter(item.job().leaseUntil())
                    || !now.isBefore(item.job().deadlineAt())) {
                skippedByInvariant.add(item);
                permitsToReleaseAfterSend++;
                continue;
            }
            inFlight.add(dispatchOne(item));
        }

        if (permitsToReleaseAfterSend > 0) {
            releasePermits(permitsToReleaseAfterSend);
        }

        if (!resolveOutcome.deadSessionRefs().isEmpty()) {
            try {
                pushDeviceDirectory.invalidateIfSessionEnded(resolveOutcome.deadSessionRefs());
            } catch (RuntimeException ex) {
                jobLog.atWarn()
                        .addKeyValue("count", resolveOutcome.deadSessionRefs().size())
                        .addKeyValue("error", ex.getClass().getSimpleName())
                        .log("Post-commit ended-session device invalidation failed");
            }
        }

        for (FailedJobInfo failed : resolveOutcome.failedInResolve()) {
            logTerminalFailure(failed.id(), failed.platform(), failed.reason(), failed.attempts());
            pushMetrics.recordJobOutcome(failed.platform(), failed.reason().name());
        }
        for (PreparedSend skipped : skippedByInvariant) {
            jobLog.atWarn()
                    .addKeyValue("jobId", skipped.job().id())
                    .addKeyValue("platform", skipped.job().platform().name())
                    .addKeyValue("attempts", skipped.job().attempts())
                    .log("Push send skipped by lease/deadline invariant");
        }

        CompletableFuture<Void> completion = inFlight.isEmpty()
                ? CompletableFuture.completedFuture(null)
                : CompletableFuture.allOf(inFlight.toArray(CompletableFuture[]::new));
        return new CycleResult(CycleState.DISPATCHED, claimed.size(), inFlight.size(), completion);
    }

    public boolean awaitPermitAvailable(Duration timeout) throws InterruptedException {
        long remainingNanos = Math.max(1L, timeout.toNanos());
        permitLock.lock();
        try {
            while (availablePermits == 0 && !shuttingDown && remainingNanos > 0L) {
                remainingNanos = permitReleased.awaitNanos(remainingNanos);
            }
            return availablePermits > 0 && !shuttingDown;
        } finally {
            permitLock.unlock();
        }
    }

    public void signalShutdown() {
        permitLock.lock();
        try {
            shuttingDown = true;
            permitReleased.signalAll();
        } finally {
            permitLock.unlock();
        }
    }

    private EnumMap<Platform, ChannelState> prepareChannels() {
        EnumMap<Platform, ChannelState> states = new EnumMap<>(Platform.class);
        for (Platform platform : Platform.values()) {
            PushChannel channel = channelRegistry.forPlatform(platform);
            ChannelState state = channel == null ? ChannelState.NOT_CONFIGURED : channel.prepare();
            states.put(platform, state);
            if (state == ChannelState.CONFIG_ERROR) {
                Instant now = clock.instant();
                List<FailedJobInfo> failed = tx.execute(
                        status -> pushJobStore.failUnclaimedForPlatform(
                                platform, now, PushJobFailureReason.CHANNEL_CONFIG));
                if (failed != null && !failed.isEmpty()) {
                    jobLog.atWarn()
                            .addKeyValue("platform", platform.name())
                            .addKeyValue("reason", PushJobFailureReason.CHANNEL_CONFIG.name())
                            .addKeyValue("failedJobs", failed.size())
                            .log("Push channel configuration error");
                    for (FailedJobInfo info : failed) {
                        logTerminalFailure(info.id(), info.platform(), info.reason(), info.attempts());
                        pushMetrics.recordJobOutcome(info.platform(), info.reason().name());
                    }
                }
            }
        }
        return states;
    }

    private void sweepExpired(EnumMap<Platform, ChannelState> states) {
        boolean iosNotConfigured = states.get(Platform.IOS) == ChannelState.NOT_CONFIGURED;
        boolean androidNotConfigured = states.get(Platform.ANDROID) == ChannelState.NOT_CONFIGURED;
        Instant now = clock.instant();
        SweepResult result = tx.execute(
                status -> pushJobStore.sweepExpired(now, iosNotConfigured, androidNotConfigured, SWEEP_LIMIT));
        if (result != null) {
            for (FailedJobInfo info : result.failed()) {
                logTerminalFailure(info.id(), info.platform(), info.reason(), info.attempts());
                pushMetrics.recordJobOutcome(info.platform(), info.reason().name());
            }
        }
        try {
            pushMetrics.updatePending(pushJobStore.countPending());
        } catch (RuntimeException ignored) {
        }
    }

    private List<ClaimedPushJob> claimAcrossPlatforms(
            List<Platform> readyPlatforms, int permits, UUID claimToken) {
        Instant now = clock.instant();
        Instant leaseUntil = now.plus(LEASE_DURATION);
        List<ClaimedPushJob> result = tx.execute(status -> {
            if (readyPlatforms.size() == 1) {
                return pushJobStore.claimBatch(readyPlatforms.getFirst(), permits, now, leaseUntil, claimToken);
            }
            boolean iosFirst = oddPlatformToggle.getAndSet(!oddPlatformToggle.get());
            Platform first = iosFirst ? readyPlatforms.get(0) : readyPlatforms.get(1);
            Platform second = iosFirst ? readyPlatforms.get(1) : readyPlatforms.get(0);
            int firstQuota = (permits + 1) / 2;
            int secondQuota = permits - firstQuota;

            List<ClaimedPushJob> firstBatch =
                    pushJobStore.claimBatch(first, firstQuota, now, leaseUntil, claimToken);
            List<ClaimedPushJob> secondBatch =
                    pushJobStore.claimBatch(second, secondQuota, now, leaseUntil, claimToken);

            List<ClaimedPushJob> combined = new ArrayList<>(permits);
            combined.addAll(firstBatch);
            combined.addAll(secondBatch);

            int remaining = permits - combined.size();
            if (remaining > 0) {
                if (firstBatch.size() < firstQuota && secondBatch.size() == secondQuota) {
                    combined.addAll(pushJobStore.claimBatch(second, remaining, now, leaseUntil, claimToken));
                } else if (secondBatch.size() < secondQuota && firstBatch.size() == firstQuota) {
                    combined.addAll(pushJobStore.claimBatch(first, remaining, now, leaseUntil, claimToken));
                }
            }
            return combined;
        });
        return result == null ? List.of() : result;
    }

    private ResolveOutcome resolveAndCasBatch(
            List<ClaimedPushJob> claimed, Map<UUID, PushContent> contentByNotification) {
        Set<RegistrationRef> refs = new LinkedHashSet<>(claimed.size());
        for (ClaimedPushJob job : claimed) {
            refs.add(job.registrationRef());
        }

        Map<RegistrationRef, Delivery> deliveries = pushDeviceDirectory.resolveForSend(refs);
        Instant casNow = clock.instant();

        List<PreparedSend> readyToSend = new ArrayList<>(claimed.size());
        List<FailedJobInfo> failedInResolve = new ArrayList<>();
        Set<RegistrationRef> deadSessionRefs = new LinkedHashSet<>();
        int permitsToRelease = 0;

        for (ClaimedPushJob job : claimed) {
            Delivery delivery = deliveries.get(job.registrationRef());
            if (delivery == null) {
                delivery = new Delivery.Undeliverable(UndeliverableReason.REGISTRATION_CHANGED);
            }

            if (delivery instanceof Delivery.Undeliverable(UndeliverableReason reason)) {
                PushJobFailureReason failureReason = mapUndeliverableReason(reason);
                if (pushJobStore.casMarkFailed(job.id(), job.claimToken(), failureReason)) {
                    failedInResolve.add(new FailedJobInfo(job.id(), job.platform(), failureReason, job.attempts()));
                    if (reason == UndeliverableReason.SESSION_ENDED) {
                        deadSessionRefs.add(job.registrationRef());
                    }
                }
                permitsToRelease++;
                continue;
            }

            Delivery.Deliverable deliverable = (Delivery.Deliverable) delivery;
            PushContent content = contentByNotification.get(job.notificationId());
            RenderedPush rendered = renderSafely(content, deliverable.locale());
            if (rendered == null) {
                if (pushJobStore.casMarkFailed(job.id(), job.claimToken(), PushJobFailureReason.PAYLOAD_REJECTED)) {
                    failedInResolve.add(new FailedJobInfo(
                            job.id(), job.platform(), PushJobFailureReason.PAYLOAD_REJECTED, job.attempts()));
                }
                permitsToRelease++;
                continue;
            }

            int nextAttemptNumber = job.attempts() + 1;
            Instant nextAttemptAt = nextAttemptNumber < PushRetrySchedule.MAX_ATTEMPTS
                    ? casNow.plus(PushRetrySchedule.delayAfter(nextAttemptNumber))
                    : casNow;
            boolean incremented =
                    pushJobStore.casIncrementAttempt(job.id(), job.claimToken(), casNow, nextAttemptAt);
            if (!incremented) {
                permitsToRelease++;
                continue;
            }

            ClaimedPushJob updatedJob = job.withIncrementedAttempt(nextAttemptAt);
            PushMessage message = new PushMessage(
                    deliverable.token(),
                    deliverable.apnsEnvironment(),
                    job.notificationId(),
                    rendered.kind(),
                    rendered.title(),
                    rendered.body());
            readyToSend.add(new PreparedSend(updatedJob, message));
        }

        return new ResolveOutcome(readyToSend, failedInResolve, deadSessionRefs, permitsToRelease);
    }

    private CompletableFuture<Void> dispatchOne(PreparedSend item) {
        CompletableFuture<PushOutcome> sendFuture;
        try {
            PushChannel channel = channelRegistry.forPlatform(item.job().platform());
            sendFuture = channel == null
                    ? CompletableFuture.completedFuture(
                            new PushOutcome.Failed(PushOutcome.FailureReason.CHANNEL_CONFIG))
                    : channel.send(item.message());
        } catch (RuntimeException ex) {
            sendFuture = CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
        }
        if (sendFuture == null) {
            sendFuture = CompletableFuture.completedFuture(PushOutcome.Retry.withoutDelay());
        }

        CompletableFuture<PushOutcome> bounded = sendFuture
                .orTimeout(IO_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
                .handle((outcome, err) -> {
                    if (err != null || outcome == null) {
                        return PushOutcome.Retry.withoutDelay();
                    }
                    return outcome;
                });

        return bounded.thenAcceptAsync(outcome -> recordOutcomeAndRelease(item, outcome), resultExecutor);
    }

    private void recordOutcomeAndRelease(PreparedSend item, PushOutcome outcome) {
        try {
            PersistenceDecision appliedDecision = recordOutcomeWithRetry(item.job(), outcome);
            if (appliedDecision != null) {
                if (outcome instanceof PushOutcome.TokenInvalid) {
                    try {
                        pushDeviceDirectory.invalidateRejectedToken(item.job().registrationRef());
                    } catch (RuntimeException ex) {
                        jobLog.atWarn()
                                .addKeyValue("jobId", item.job().id())
                                .addKeyValue("registrationId", item.job().registrationId())
                                .addKeyValue("error", ex.getClass().getSimpleName())
                                .log("Failed to invalidate rejected push device token");
                    }
                }
                emitOutcomeObservability(item.job(), appliedDecision);
            }
        } finally {
            releasePermits(1);
        }
    }

    private PersistenceDecision recordOutcomeWithRetry(ClaimedPushJob job, PushOutcome outcome) {
        Instant retryCutoff = job.leaseUntil().minus(RECORD_RETRY_SAFETY_MARGIN);
        long backoffMs = INITIAL_RECORD_BACKOFF_MS;
        while (true) {
            try {
                PersistenceDecision decision = decidePersistence(job, outcome, clock.instant());
                Boolean applied = tx.execute(status -> applyDecision(job, decision));
                return Boolean.TRUE.equals(applied) ? decision : null;
            } catch (RuntimeException ex) {
                Instant now = clock.instant();
                if (!now.isBefore(retryCutoff) || Thread.currentThread().isInterrupted()) {
                    jobLog.atWarn()
                            .addKeyValue("jobId", job.id())
                            .addKeyValue("platform", job.platform().name())
                            .addKeyValue("attempts", job.attempts())
                            .addKeyValue("error", ex.getClass().getSimpleName())
                            .log("Push job outcome could not be recorded before lease cutoff");
                    return null;
                }
                long remainingMs = Math.max(1L, Duration.between(now, retryCutoff).toMillis());
                long sleepMs = Math.min(backoffMs, remainingMs);
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
                backoffMs = Math.min(backoffMs * 2L, MAX_RECORD_BACKOFF_MS);
            }
        }
    }

    private PersistenceDecision decidePersistence(ClaimedPushJob job, PushOutcome outcome, Instant now) {
        return switch (outcome) {
            case PushOutcome.Accepted ignored -> new PersistenceDecision.MarkAccepted();
            case PushOutcome.TokenInvalid ignored ->
                new PersistenceDecision.MarkFailed(PushJobFailureReason.TOKEN_INVALID, false);
            case PushOutcome.Failed(PushOutcome.FailureReason reason) -> switch (reason) {
                case CHANNEL_CONFIG -> new PersistenceDecision.MarkFailed(PushJobFailureReason.CHANNEL_CONFIG, true);
                case PAYLOAD_REJECTED ->
                    new PersistenceDecision.MarkFailed(PushJobFailureReason.PAYLOAD_REJECTED, false);
            };
            case PushOutcome.Retry(var retryAfter) -> {
                if (job.attempts() >= PushRetrySchedule.MAX_ATTEMPTS) {
                    yield new PersistenceDecision.MarkFailed(PushJobFailureReason.RETRIES_EXHAUSTED, false);
                }
                Duration delay = PushRetrySchedule.delayAfter(job.attempts(), retryAfter);
                Instant nextAt = now.plus(delay);
                if (!nextAt.isBefore(job.deadlineAt())) {
                    yield new PersistenceDecision.MarkFailed(PushJobFailureReason.DEADLINE_EXCEEDED, false);
                }
                yield new PersistenceDecision.ScheduleRetry(nextAt);
            }
        };
    }

    private boolean applyDecision(ClaimedPushJob job, PersistenceDecision decision) {
        return switch (decision) {
            case PersistenceDecision.MarkAccepted ignored ->
                pushJobStore.casMarkAccepted(job.id(), job.claimToken());
            case PersistenceDecision.MarkFailed(PushJobFailureReason reason, boolean ignored) ->
                pushJobStore.casMarkFailed(job.id(), job.claimToken(), reason);
            case PersistenceDecision.ScheduleRetry(Instant nextAttemptAt) ->
                pushJobStore.casScheduleRetry(job.id(), job.claimToken(), nextAttemptAt);
        };
    }

    private void emitOutcomeObservability(ClaimedPushJob job, PersistenceDecision decision) {
        switch (decision) {
            case PersistenceDecision.MarkAccepted ignored ->
                pushMetrics.recordJobOutcome(job.platform(), "accepted");
            case PersistenceDecision.ScheduleRetry ignored ->
                pushMetrics.recordJobOutcome(job.platform(), "retry");
            case PersistenceDecision.MarkFailed(PushJobFailureReason reason, boolean channelConfigWarning) -> {
                if (channelConfigWarning) {
                    jobLog.atWarn()
                            .addKeyValue("platform", job.platform().name())
                            .addKeyValue("reason", reason.name())
                            .log("Push channel configuration error");
                }
                logTerminalFailure(job.id(), job.platform(), reason, job.attempts());
                pushMetrics.recordJobOutcome(job.platform(), reason.name());
            }
        }
    }

    private void releaseBatchClaimsBestEffort(UUID claimToken, List<ClaimedPushJob> claimed) {
        try {
            List<UUID> ids = new ArrayList<>(claimed.size());
            for (ClaimedPushJob job : claimed) {
                ids.add(job.id());
            }
            tx.executeWithoutResult(status -> pushJobStore.releaseClaims(claimToken, ids));
        } catch (RuntimeException ex) {
            jobLog.atWarn()
                    .addKeyValue("batchSize", claimed.size())
                    .addKeyValue("error", ex.getClass().getSimpleName())
                    .log("Failed to release push batch claims after rollback");
        }
    }

    private int acquireAvailablePermits() {
        permitLock.lock();
        try {
            int n = availablePermits;
            availablePermits = 0;
            return n;
        } finally {
            permitLock.unlock();
        }
    }

    private void releasePermits(int count) {
        if (count <= 0) {
            return;
        }
        permitLock.lock();
        try {
            availablePermits = Math.min(MAX_IN_FLIGHT, availablePermits + count);
            permitReleased.signalAll();
        } finally {
            permitLock.unlock();
        }
    }

    private static RenderedPush renderSafely(PushContent content, String locale) {
        if (content == null) {
            return null;
        }
        try {
            return PushTemplates.render(content, locale);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static PushJobFailureReason mapUndeliverableReason(UndeliverableReason reason) {
        return switch (reason) {
            case REGISTRATION_CHANGED -> PushJobFailureReason.REGISTRATION_CHANGED;
            case REGISTRATION_INACTIVE -> PushJobFailureReason.REGISTRATION_INACTIVE;
            case SESSION_ENDED -> PushJobFailureReason.SESSION_ENDED;
            case ACCOUNT_INACTIVE -> PushJobFailureReason.ACCOUNT_INACTIVE;
        };
    }

    private static boolean isRetryableLockOrSerializationError(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof ConcurrencyFailureException) {
                return true;
            }
            if (cursor instanceof SQLException sqlEx) {
                String state = sqlEx.getSQLState();
                if ("40P01".equals(state) || "40001".equals(state)) {
                    return true;
                }
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static void logTerminalFailure(
            UUID jobId, Platform platform, PushJobFailureReason reason, int attempts) {
        jobLog.atWarn()
                .addKeyValue("jobId", jobId)
                .addKeyValue("platform", platform.name())
                .addKeyValue("reason", reason.name())
                .addKeyValue("attempts", attempts)
                .log("Push job failed");
    }
}
