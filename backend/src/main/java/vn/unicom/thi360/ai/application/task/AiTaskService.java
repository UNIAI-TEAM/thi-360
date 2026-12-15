package vn.unicom.thi360.ai.application.task;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.AiBlockState.RefreshMode;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.StoredAiOutput;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.TaskState;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.ai.infrastructure.AiTaskRepository;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.audit.spi.AiTaskRecorder;

@Service
public class AiTaskService {

    public sealed interface CreateGate permits CreateGate.Allowed, CreateGate.Denied {
        record Allowed() implements CreateGate {}

        record Denied(AiBlockState state) implements CreateGate {
            public Denied {
                Objects.requireNonNull(state, "state must not be null");
            }
        }
    }

    private final AiTaskRepository taskRepository;
    private final AiOutputRepository outputRepository;
    private final AiConfigRepository configRepository;
    private final AiTaskRecorder aiTaskRecorder;
    private final Clock clock;
    private final AiSignals aiSignals;

    public AiTaskService(
            AiTaskRepository taskRepository,
            AiOutputRepository outputRepository,
            AiConfigRepository configRepository,
            AiTaskRecorder aiTaskRecorder,
            Clock clock,
            AiSignals aiSignals) {
        this.taskRepository = Objects.requireNonNull(taskRepository);
        this.outputRepository = Objects.requireNonNull(outputRepository);
        this.configRepository = Objects.requireNonNull(configRepository);
        this.aiTaskRecorder = Objects.requireNonNull(aiTaskRecorder);
        this.clock = Objects.requireNonNull(clock);
        this.aiSignals = Objects.requireNonNull(aiSignals);
    }

    @Transactional(readOnly = true)
    public <C, O> AiBlockState readState(TaskSpec<C, O> spec, C context, Supplier<CreateGate> createGate) {
        Objects.requireNonNull(spec, "spec must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(createGate, "createGate must not be null");

        String resultKey = spec.resultKey(context);
        Optional<StoredAiOutput> published = outputRepository.findPublishedByKey(spec.feature(), resultKey);
        if (published.isPresent()) {
            return new AiBlockState.Ready(toBlockOutput(spec, published.get()));
        }

        AiBlockState.Output previous = spec.findShowablePrevious(context, outputRepository).orElse(null);

        Optional<TaskRow> active = taskRepository.findActiveByKey(spec.feature(), resultKey);
        if (active.isPresent()) {
            return new AiBlockState.Generating(previous);
        }

        CreateGate gate = createGate.get();
        StoredAiConfig config = configRepository.load();
        boolean canCreate = gate instanceof CreateGate.Allowed && config.enabled();

        Optional<TaskRow> latest = taskRepository.findLatestByKey(spec.feature(), resultKey);
        if (latest.isPresent() && latest.get().state() == TaskState.FAILED && canCreate) {
            return new AiBlockState.Failed(latest.get().failure(), previous);
        }

        if (previous != null) {
            return new AiBlockState.Outdated(previous, canCreate ? RefreshMode.CREATE : RefreshMode.NONE);
        }
        if (gate instanceof CreateGate.Denied denied) {
            return denied.state();
        }
        if (!config.enabled()) {
            return new AiBlockState.Paused();
        }
        return new AiBlockState.Creatable();
    }

    @Transactional
    public <C, O> AiBlockState requestOrRead(TaskSpec<C, O> spec, C context, Supplier<CreateGate> createGate) {
        Objects.requireNonNull(spec, "spec must not be null");
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(createGate, "createGate must not be null");

        String resultKey = spec.resultKey(context);
        Optional<StoredAiOutput> published = outputRepository.findPublishedByKey(spec.feature(), resultKey);
        if (published.isPresent()) {
            return new AiBlockState.Ready(toBlockOutput(spec, published.get()));
        }

        AiBlockState.Output previous = spec.findShowablePrevious(context, outputRepository).orElse(null);

        Optional<TaskRow> active = taskRepository.findActiveByKey(spec.feature(), resultKey);
        if (active.isPresent()) {
            return new AiBlockState.Generating(previous);
        }

        CreateGate gate = createGate.get();
        if (gate instanceof CreateGate.Denied denied) {
            if (previous != null) {
                return new AiBlockState.Outdated(previous, RefreshMode.NONE);
            }
            return denied.state();
        }

        StoredAiConfig config = configRepository.load();
        if (!config.enabled()) {
            if (previous != null) {
                return new AiBlockState.Outdated(previous, RefreshMode.NONE);
            }
            return new AiBlockState.Paused();
        }

        UUID taskId = UUID.randomUUID();
        Instant now = Instant.now(clock);
        UUID ownerId = spec.ownerId(context);
        Map<String, Object> subject = spec.subject(context);
        boolean inserted = taskRepository.insertRequestedIfAbsent(
                taskId,
                spec.feature(),
                resultKey,
                ownerId,
                subject,
                spec.locale(context),
                spec.fingerprint(context),
                now);
        if (inserted) {
            AiTask.Feature auditFeature = spec.aiTaskFeature();
            if (auditFeature != null) {
                aiTaskRecorder.record(taskId, UUID.randomUUID(), auditFeature, AiTask.State.REQUESTED, 1, null);
            }
            aiSignals.taskChanged(spec.feature(), ownerId, subject);
            return new AiBlockState.Generating(previous);
        }

        Optional<StoredAiOutput> racedPublished = outputRepository.findPublishedByKey(spec.feature(), resultKey);
        if (racedPublished.isPresent()) {
            return new AiBlockState.Ready(toBlockOutput(spec, racedPublished.get()));
        }
        return new AiBlockState.Generating(previous);
    }

    @Transactional
    public <C, O> AiBlockState requestOrRead(TaskSpec<C, O> spec, C context) {
        return requestOrRead(spec, context, CreateGate.Allowed::new);
    }

    private static <C, O> AiBlockState.Output toBlockOutput(TaskSpec<C, O> spec, StoredAiOutput stored) {
        return new AiBlockState.Output(
                stored.id(),
                stored.createdAt(),
                stored.content(),
                spec.isUnderReview(stored.content()));
    }
}
