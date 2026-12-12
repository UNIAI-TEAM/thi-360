package vn.unicom.thi360.ai.application.essay;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.task.TaskSpec;
import vn.unicom.thi360.ai.domain.Failure;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.attempt.spi.EssayDraftSink;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.EssayDraftSourcePort;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.identity.spi.GraderDirectory;
import vn.unicom.thi360.identity.spi.MaskIdentity;

@Component
public class EssayDraftTaskSpec implements TaskSpec<EssayDraftContext, EssayDraftOutput> {

    public static final int PROMPT_VERSION = 1;
    public static final int SCHEMA_VERSION = 1;

    private final EssayDraftSourcePort sourcePort;
    private final EssayDraftSink sink;
    private final GraderDirectory graderDirectory;
    private final EssayDraftSchemaValidator validator;

    public EssayDraftTaskSpec(
            EssayDraftSourcePort sourcePort,
            EssayDraftSink sink,
            GraderDirectory graderDirectory,
            ObjectMapper objectMapper) {
        this.sourcePort = Objects.requireNonNull(sourcePort);
        this.sink = Objects.requireNonNull(sink);
        this.graderDirectory = Objects.requireNonNull(graderDirectory);
        this.validator = new EssayDraftSchemaValidator(Objects.requireNonNull(objectMapper));
    }

    @Override
    public TaskFeature feature() {
        return TaskFeature.ESSAY_DRAFT;
    }

    @Override
    public AiTask.Feature aiTaskFeature() {
        return AiTask.Feature.ESSAY_DRAFT;
    }

    @Override
    public UsageFeature usageFeature() {
        return UsageFeature.ESSAY_DRAFT;
    }

    @Override
    public String resultKey(EssayDraftContext context) {
        return EssayDraftKey.resultKey(context.source(), PROMPT_VERSION, SCHEMA_VERSION);
    }

    @Override
    public String fingerprint(EssayDraftContext context) {
        return EssayDraftKey.answerDigest(context.source().answerText());
    }

    @Override
    public UUID ownerId(EssayDraftContext context) {
        return context.source().ownerId();
    }

    @Override
    public String locale(EssayDraftContext context) {
        return "vi";
    }

    @Override
    public Map<String, Object> subject(EssayDraftContext context) {
        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("itemId", context.source().itemId().toString());
        subject.put("examId", context.source().examId().toString());
        subject.put("questionVersionNo", context.source().questionVersionNo());
        return subject;
    }

    @Override
    public int schemaVersion() {
        return SCHEMA_VERSION;
    }

    @Override
    public int promptVersion() {
        return PROMPT_VERSION;
    }

    @Override
    public List<MediaAssetRef> requiredMedia(EssayDraftContext context) {
        return EssayDraftMediaSupport.toRequiredMedia(context.source().media());
    }

    @Override
    public Optional<EssayDraftContext> loadContext(TaskRow row) {
        UUID itemId = parseUuid(row.subject().get("itemId"));
        if (itemId == null) {
            return Optional.empty();
        }
        Optional<EssayDraftSource> sourceOpt = sourcePort.load(itemId);
        if (sourceOpt.isEmpty()) {
            return Optional.empty();
        }
        EssayDraftSource source = sourceOpt.get();
        MaskIdentity maskIdentity = graderDirectory.maskIdentity(source.ownerId()).orElse(null);
        return Optional.of(new EssayDraftContext(source, maskIdentity));
    }

    @Override
    public ModelRequest buildRequest(EssayDraftContext context, MediaTexts mediaTexts) {
        return EssayDraftPromptBuilder.build(context, mediaTexts);
    }

    @Override
    public ParseResult<EssayDraftOutput> parse(EssayDraftContext context, String rawText) {
        return validator.parse(context.source(), rawText);
    }

    @Override
    public Map<String, Object> toContentMap(EssayDraftOutput output) {
        return output.toContentMap();
    }

    @Override
    public boolean stillCurrent(TaskRow row) {
        UUID itemId = parseUuid(row.subject().get("itemId"));
        if (itemId == null) {
            return false;
        }
        return sourcePort.acceptsResult(itemId, row.resultKey());
    }

    @Override
    public void onPublished(TaskRow row, UUID outputId, EssayDraftOutput output) {
        UUID itemId = parseUuid(row.subject().get("itemId"));
        if (itemId == null || output == null) {
            return;
        }
        sink.publish(itemId, row.resultKey(), output.toDraftResult(), outputId);
    }

    @Override
    public void onFailed(String resultKey, Map<String, Object> subject, Failure failure) {
        UUID itemId = parseUuid(subject == null ? null : subject.get("itemId"));
        if (itemId == null || resultKey == null) {
            return;
        }
        sink.markFailed(itemId, resultKey, mapFailure(failure));
    }

    private static String mapFailure(Failure failure) {
        if (failure == null) {
            return "PROVIDER_ERROR";
        }
        return switch (failure) {
            case TIMEOUT -> "TIMEOUT";
            case PROVIDER_UNAVAILABLE -> "PROVIDER_ERROR";
            case INVALID_RESULT -> "INVALID_RESULT";
            case SOURCE_UNAVAILABLE -> "SOURCE_UNAVAILABLE";
        };
    }

    private static UUID parseUuid(Object raw) {
        if (raw instanceof UUID id) {
            return id;
        }
        if (raw instanceof String s && !s.isBlank()) {
            try {
                return UUID.fromString(s.trim());
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }
}
