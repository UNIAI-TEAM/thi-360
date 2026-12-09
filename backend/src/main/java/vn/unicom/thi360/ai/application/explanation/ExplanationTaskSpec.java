package vn.unicom.thi360.ai.application.explanation;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Asset;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.AssetCategory;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.Option;
import vn.unicom.thi360.ai.application.task.TaskSpec;
import vn.unicom.thi360.ai.domain.MediaAssetRef;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Eligibility;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.ExplanationSource;
import vn.unicom.thi360.audit.spi.AiTask;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake;
import vn.unicom.thi360.support.intake.spi.QuestionConflictIntake.QuestionConflict;

@Component
public class ExplanationTaskSpec implements TaskSpec<ExplanationContext, ExplanationOutput> {

    public static final int SCHEMA_VERSION = 1;
    public static final int PROMPT_VERSION = 1;

    private final ExplanationSourcePort explanationSourcePort;
    private final ExplanationSchemaValidator schemaValidator;
    private final ObjectProvider<QuestionConflictIntake> questionConflictIntakeProvider;

    public ExplanationTaskSpec(
            ExplanationSourcePort explanationSourcePort,
            ObjectMapper objectMapper,
            ObjectProvider<QuestionConflictIntake> questionConflictIntakeProvider) {
        this.explanationSourcePort = Objects.requireNonNull(explanationSourcePort);
        this.schemaValidator = new ExplanationSchemaValidator(Objects.requireNonNull(objectMapper));
        this.questionConflictIntakeProvider = Objects.requireNonNull(questionConflictIntakeProvider);
    }

    @Override
    public TaskFeature feature() {
        return TaskFeature.EXPLANATION;
    }

    @Override
    public AiTask.Feature aiTaskFeature() {
        return AiTask.Feature.EXPLANATION;
    }

    @Override
    public UsageFeature usageFeature() {
        return UsageFeature.EXPLANATION;
    }

    @Override
    public String resultKey(ExplanationContext context) {
        return ExplanationKey.resultKey(context);
    }

    @Override
    public String fingerprint(ExplanationContext context) {
        return ExplanationKey.fingerprint(context);
    }

    @Override
    public UUID ownerId(ExplanationContext context) {
        return context.ownerId();
    }

    @Override
    public String locale(ExplanationContext context) {
        return context.locale();
    }

    @Override
    public Map<String, Object> subject(ExplanationContext context) {
        boolean english = "en".equals(context.locale());
        Map<String, Object> question = new LinkedHashMap<>();
        question.put("questionId", context.questionId().toString());
        question.put("versionNo", context.questionVersionNo());
        if (context.questionCode() != null && !context.questionCode().isBlank()) {
            question.put("questionCode", context.questionCode());
        }
        String stemPlain = ExplanationPromptBuilder.htmlToPlainText(context.stemHtml(), null, english);
        if (!stemPlain.isEmpty()) {
            question.put("stem", stemPlain);
        }
        if (!context.options().isEmpty()) {
            List<Map<String, Object>> optionsList = new ArrayList<>(context.options().size());
            for (Option option : context.options()) {
                Map<String, Object> optMap = new LinkedHashMap<>();
                optMap.put("label", option.label());
                optMap.put("text", ExplanationPromptBuilder.htmlToPlainText(option.contentHtml(), null, english));
                optMap.put("correct", option.correct());
                optMap.put("chosen", option.chosen());
                optionsList.add(optMap);
            }
            question.put("options", optionsList);
        }
        if (context.outcome() != null) {
            question.put("outcome", context.outcome().name());
        }
        String learnerAnswer = ExplanationPromptBuilder.formatLearnerAnswerSummary(context);
        if (learnerAnswer != null && !learnerAnswer.isBlank()) {
            question.put("learnerAnswer", learnerAnswer);
        }
        String correctAnswer = ExplanationPromptBuilder.formatCorrectAnswerSummary(context);
        if (correctAnswer != null && !correctAnswer.isBlank()) {
            question.put("correctAnswer", correctAnswer);
        }

        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("attemptId", context.attemptId().toString());
        subject.put("itemId", context.itemId().toString());
        subject.put("question", question);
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
    public List<MediaAssetRef> requiredMedia(ExplanationContext context) {
        Set<MediaAssetRef> refs = new LinkedHashSet<>();
        for (Asset asset : context.assets()) {
            if (asset.category() != AssetCategory.UNSUPPORTED) {
                refs.add(new MediaAssetRef(asset.assetId(), asset.mediaKind()));
            }
        }
        return List.copyOf(refs);
    }

    @Override
    public Optional<ExplanationContext> loadContext(TaskRow row) {
        UUID ownerId = row.ownerId();
        UUID attemptId = parseUuid(row.subject().get("attemptId"));
        UUID itemId = parseUuid(row.subject().get("itemId"));
        if (ownerId == null || attemptId == null || itemId == null) {
            return Optional.empty();
        }
        Optional<ExplanationSource> sourceOpt = explanationSourcePort.load(ownerId, attemptId, itemId);
        if (sourceOpt.isEmpty() || sourceOpt.get().eligibility() != Eligibility.ELIGIBLE) {
            return Optional.empty();
        }
        return Optional.of(ExplanationContext.fromSource(sourceOpt.get(), row.locale()));
    }

    @Override
    public ModelRequest buildRequest(ExplanationContext context, MediaTexts mediaTexts) {
        return ExplanationPromptBuilder.build(context, mediaTexts);
    }

    @Override
    public ParseResult<ExplanationOutput> parse(ExplanationContext context, String rawText) {
        return schemaValidator.parse(context, rawText);
    }

    @Override
    public Map<String, Object> toContentMap(ExplanationOutput output) {
        return output.toContentMap();
    }

    @Override
    public boolean stillCurrent(TaskRow row) {
        UUID ownerId = row.ownerId();
        UUID attemptId = parseUuid(row.subject().get("attemptId"));
        UUID itemId = parseUuid(row.subject().get("itemId"));
        if (ownerId == null || attemptId == null || itemId == null) {
            return false;
        }
        Optional<ExplanationSource> currentOpt = explanationSourcePort.load(ownerId, attemptId, itemId);
        if (currentOpt.isEmpty()) {
            return false;
        }
        ExplanationSource current = currentOpt.get();
        if (current.eligibility() != Eligibility.ELIGIBLE) {
            return false;
        }
        ExplanationContext currentCtx = ExplanationContext.fromSource(current, row.locale());
        return ExplanationKey.resultKey(currentCtx).equals(row.resultKey());
    }

    @Override
    public void onPublished(TaskRow row, UUID outputId, ExplanationOutput output) {
        if (output == null || !output.contentConflict().present()) {
            return;
        }
        QuestionConflictIntake intake = questionConflictIntakeProvider.getIfAvailable();
        if (intake == null) {
            return;
        }
        Map<String, Object> subject = row.subject();
        Object nested = subject.get("question");
        Map<?, ?> qMap = nested instanceof Map<?, ?> map ? map : subject;
        UUID questionId = parseUuid(qMap.get("questionId"));
        int versionNo = parseInt(qMap.get("versionNo"));
        if (questionId == null || versionNo <= 0) {
            return;
        }
        intake.report(new QuestionConflict(
                questionId, versionNo, output.contentConflict().description(), outputId));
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

    private static int parseInt(Object raw) {
        if (raw instanceof Number n) {
            return n.intValue();
        }
        if (raw instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
        return 0;
    }
}
