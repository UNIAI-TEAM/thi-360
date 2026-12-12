package vn.unicom.thi360.ai.application.essay;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.ai.api.EssayAiDraftRunResponse;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.EssayDraftSourcePort;
import vn.unicom.thi360.attempt.spi.ManualRunGate;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.NotFoundException;

@Service
public class EssayDraftRunService {

    public static final String ERROR_NOT_RUNNABLE = "AI_DRAFT_NOT_RUNNABLE";
    public static final String AUDIT_ACTION_RUN_REQUESTED = "ESSAY_AI_DRAFT_RUN_REQUESTED";

    private final EssayDraftSourcePort sourcePort;
    private final EssayDraftSink sink;
    private final ExamAiSettingsPort examAiSettingsPort;
    private final AiConfigRepository configRepository;
    private final EssayDraftMediaSupport mediaSupport;
    private final AiTaskService aiTaskService;
    private final EssayDraftTaskSpec taskSpec;
    private final AuditRecorder auditRecorder;

    public EssayDraftRunService(
            EssayDraftSourcePort sourcePort,
            EssayDraftSink sink,
            ExamAiSettingsPort examAiSettingsPort,
            AiConfigRepository configRepository,
            EssayDraftMediaSupport mediaSupport,
            AiTaskService aiTaskService,
            EssayDraftTaskSpec taskSpec,
            AuditRecorder auditRecorder) {
        this.sourcePort = Objects.requireNonNull(sourcePort);
        this.sink = Objects.requireNonNull(sink);
        this.examAiSettingsPort = Objects.requireNonNull(examAiSettingsPort);
        this.configRepository = Objects.requireNonNull(configRepository);
        this.mediaSupport = Objects.requireNonNull(mediaSupport);
        this.aiTaskService = Objects.requireNonNull(aiTaskService);
        this.taskSpec = Objects.requireNonNull(taskSpec);
        this.auditRecorder = Objects.requireNonNull(auditRecorder);
    }

    @Transactional
    public EssayAiDraftRunResponse run(UUID itemId) {
        ManualRunGate gate = sourcePort.manualRunGate(itemId);
        if (gate != ManualRunGate.RUNNABLE) {
            throw new ConflictException(ERROR_NOT_RUNNABLE, null);
        }

        EssayDraftSource source = sourcePort.load(itemId)
                .orElseThrow(() -> new NotFoundException("GRADING_ITEM_NOT_FOUND", null));

        if (!examAiSettingsPort.essayDraftEnabled(source.examId())) {
            throw new ConflictException(ERROR_NOT_RUNNABLE, null);
        }

        StoredAiConfig config = configRepository.load();
        boolean mainReady = config.enabled()
                && ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN);
        if (!mainReady) {
            throw new ConflictException(ERROR_NOT_RUNNABLE, null);
        }

        if (!mediaSupport.areMediaReadable(source.media(), config)) {
            throw new ConflictException(ERROR_NOT_RUNNABLE, null);
        }

        EssayDraftContext context = new EssayDraftContext(source, null);
        String resultKey = taskSpec.resultKey(context);
        AiBlockState state = aiTaskService.requestOrRead(taskSpec, context);
        if (!(state instanceof AiBlockState.Generating)) {
            throw new ConflictException(ERROR_NOT_RUNNABLE, null);
        }

        sink.markGenerating(itemId, resultKey);
        auditRecorder.record(AuditEvent.builder("ai", AUDIT_ACTION_RUN_REQUESTED)
                .target("ATTEMPT_ITEM", itemId.toString(), null)
                .after(Map.of("examId", source.examId().toString(), "state", "GENERATING"))
                .build());
        return new EssayAiDraftRunResponse("GENERATING");
    }
}
