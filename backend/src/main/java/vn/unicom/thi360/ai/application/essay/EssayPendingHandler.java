package vn.unicom.thi360.ai.application.essay;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiTaskRepository;
import vn.unicom.thi360.attempt.spi.DraftAutoDecision;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.EssayDraftSourcePort;
import vn.unicom.thi360.attempt.spi.EssayPendingEvent;
import vn.unicom.thi360.attempt.spi.ManualRunGate;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;
import vn.unicom.thi360.shared.outbox.OutboxEvent;
import vn.unicom.thi360.shared.outbox.OutboxHandler;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

@Component
public class EssayPendingHandler implements OutboxHandler {

    private final OutboxRelay outboxRelay;
    private final ObjectMapper objectMapper;
    private final EssayDraftSourcePort sourcePort;
    private final EssayDraftSink sink;
    private final ExamAiSettingsPort examAiSettingsPort;
    private final AiConfigRepository configRepository;
    private final AiTaskRepository taskRepository;
    private final EssayDraftMediaSupport mediaSupport;
    private final AiTaskService aiTaskService;
    private final EssayDraftTaskSpec taskSpec;

    public EssayPendingHandler(
            OutboxRelay outboxRelay,
            ObjectMapper objectMapper,
            EssayDraftSourcePort sourcePort,
            EssayDraftSink sink,
            ExamAiSettingsPort examAiSettingsPort,
            AiConfigRepository configRepository,
            AiTaskRepository taskRepository,
            EssayDraftMediaSupport mediaSupport,
            AiTaskService aiTaskService,
            EssayDraftTaskSpec taskSpec) {
        this.outboxRelay = Objects.requireNonNull(outboxRelay);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.sourcePort = Objects.requireNonNull(sourcePort);
        this.sink = Objects.requireNonNull(sink);
        this.examAiSettingsPort = Objects.requireNonNull(examAiSettingsPort);
        this.configRepository = Objects.requireNonNull(configRepository);
        this.taskRepository = Objects.requireNonNull(taskRepository);
        this.mediaSupport = Objects.requireNonNull(mediaSupport);
        this.aiTaskService = Objects.requireNonNull(aiTaskService);
        this.taskSpec = Objects.requireNonNull(taskSpec);
    }

    @PostConstruct
    void registerHandler() {
        outboxRelay.register(EssayPendingEvent.ESSAY_PENDING_TOPIC, this);
    }

    @PreDestroy
    void unregisterHandler() {
        outboxRelay.unregister(EssayPendingEvent.ESSAY_PENDING_TOPIC);
    }

    @Override
    public void handle(OutboxEvent event) throws Exception {
        EssayPendingEvent payload = objectMapper.readValue(event.getPayload(), EssayPendingEvent.class);
        if (payload == null || payload.itemIds().isEmpty()) {
            return;
        }
        for (UUID itemId : payload.itemIds()) {
            handleItem(itemId);
        }
    }

    private void handleItem(UUID itemId) {
        Optional<EssayDraftSource> sourceOpt = sourcePort.load(itemId);
        if (sourceOpt.isEmpty()) {
            return;
        }
        EssayDraftSource source = sourceOpt.get();
        EssayDraftContext context = new EssayDraftContext(source, null);
        String resultKey = taskSpec.resultKey(context);

        if (taskRepository.findLatestByKey(TaskFeature.ESSAY_DRAFT, resultKey).isPresent()) {
            return;
        }

        ManualRunGate gate = sourcePort.manualRunGate(itemId);
        if (gate == ManualRunGate.FINALIZED
                || gate == ManualRunGate.IN_PROGRESS
                || gate == ManualRunGate.ALREADY_READY) {
            return;
        }

        if (!examAiSettingsPort.essayDraftEnabled(source.examId())) {
            sink.recordAutoDecision(itemId, DraftAutoDecision.SKIPPED_EXAM_OFF);
            return;
        }

        StoredAiConfig config = configRepository.load();
        boolean mainReady = config.enabled()
                && ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN);
        if (!mainReady) {
            sink.recordAutoDecision(itemId, DraftAutoDecision.SKIPPED_AI_PAUSED);
            return;
        }

        if (!mediaSupport.areMediaReadable(source.media(), config)) {
            sink.recordAutoDecision(itemId, DraftAutoDecision.SKIPPED_MEDIA);
            return;
        }

        if (!sink.recordAutoDecision(itemId, DraftAutoDecision.REQUESTED)) {
            return;
        }
        AiBlockState state = aiTaskService.requestOrRead(taskSpec, context);
        if (state instanceof AiBlockState.Generating) {
            sink.markGenerating(itemId, resultKey);
        }
    }
}
