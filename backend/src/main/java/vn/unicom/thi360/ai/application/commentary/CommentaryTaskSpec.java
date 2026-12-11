package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.task.TaskSpec;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.MediaTexts;
import vn.unicom.thi360.ai.domain.ModelRequest;
import vn.unicom.thi360.ai.domain.StoredAiOutput;
import vn.unicom.thi360.ai.domain.TaskFeature;
import vn.unicom.thi360.ai.domain.TaskRow;
import vn.unicom.thi360.ai.domain.UsageFeature;
import vn.unicom.thi360.ai.infrastructure.AiOutputRepository;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.audit.spi.AiTask;

@Component
public class CommentaryTaskSpec implements TaskSpec<CommentaryContext, CommentaryOutput> {

    private final CommentaryContextBuilder contextBuilder;
    private final CommentaryPromptBuilder promptBuilder;
    private final CommentarySchemaValidator schemaValidator;

    public CommentaryTaskSpec(
            CommentaryContextBuilder contextBuilder,
            CommentaryPromptBuilder promptBuilder,
            ObjectMapper objectMapper) {
        this.contextBuilder = Objects.requireNonNull(contextBuilder);
        this.promptBuilder = Objects.requireNonNull(promptBuilder);
        this.schemaValidator = new CommentarySchemaValidator(objectMapper);
    }

    @Override
    public TaskFeature feature() {
        return TaskFeature.STRENGTH_WEAKNESS;
    }

    @Override
    public AiTask.Feature aiTaskFeature() {
        return AiTask.Feature.STRENGTH_WEAKNESS;
    }

    @Override
    public UsageFeature usageFeature() {
        return UsageFeature.ANALYSIS;
    }

    @Override
    public String resultKey(CommentaryContext context) {
        return context.resultKey();
    }

    @Override
    public String fingerprint(CommentaryContext context) {
        return context.fingerprint();
    }

    @Override
    public String scopeKey(CommentaryContext context) {
        return context.scopeKey();
    }

    @Override
    public UUID ownerId(CommentaryContext context) {
        return context.ownerId();
    }

    @Override
    public String locale(CommentaryContext context) {
        return context.locale();
    }

    @Override
    public Map<String, Object> subject(CommentaryContext context) {
        Map<String, Object> subject = new LinkedHashMap<>();
        subject.put("examKindCode", context.scope().examKindCode());
        if (context.scope().subjectItemId() != null) {
            subject.put("subjectItemId", context.scope().subjectItemId().toString());
        }
        subject.put("range", context.scope().range().name());
        subject.put("attemptCount", context.basis().attemptCount());
        subject.put("ruleVersion", context.basis().ruleVersion());
        return subject;
    }

    @Override
    public int schemaVersion() {
        return CommentaryOutput.SCHEMA_VERSION;
    }

    @Override
    public int promptVersion() {
        return CommentaryOutput.PROMPT_VERSION;
    }

    @Override
    public Optional<CommentaryContext> loadContext(TaskRow row) {
        Optional<AnalysisScope> scopeOpt = parseScope(row.subject());
        if (row.ownerId() == null || row.fingerprint() == null || scopeOpt.isEmpty()) {
            return Optional.empty();
        }
        CommentaryContext context = contextBuilder.build(row.ownerId(), scopeOpt.get(), row.locale());
        if (context.basis().attemptCount() == 0 || !row.fingerprint().equals(context.fingerprint())) {
            return Optional.empty();
        }
        return Optional.of(context);
    }

    @Override
    public ModelRequest buildRequest(CommentaryContext context, MediaTexts mediaTexts) {
        return promptBuilder.build(context);
    }

    @Override
    public ParseResult<CommentaryOutput> parse(CommentaryContext context, String rawText) {
        return schemaValidator.parse(context, rawText);
    }

    @Override
    public Map<String, Object> toContentMap(CommentaryOutput output) {
        return output.toContentMap();
    }

    @Override
    public List<UUID> citedItems(CommentaryContext context, CommentaryOutput output) {
        Set<UUID> cited = new LinkedHashSet<>();
        for (FocusTargetContext fc : context.focusTargets()) {
            for (SelectedQuestion sq : fc.selectedQuestions()) {
                cited.add(sq.item().itemId());
            }
        }
        for (PreliminaryTargetContext pc : context.preliminaryTargets()) {
            for (SelectedQuestion sq : pc.selectedQuestions()) {
                cited.add(sq.item().itemId());
            }
        }
        if (cited.isEmpty()) {
            for (BasisItem item : context.basis().validBasisItems()) {
                cited.add(item.itemId());
            }
        }
        return List.copyOf(cited);
    }

    @Override
    public boolean stillCurrent(TaskRow row) {
        if (row == null || row.ownerId() == null || row.fingerprint() == null) {
            return false;
        }
        Optional<AnalysisScope> scopeOpt = parseScope(row.subject());
        if (scopeOpt.isEmpty()) {
            return false;
        }
        CommentaryContext current = contextBuilder.build(row.ownerId(), scopeOpt.get(), row.locale());
        if (current.basis().attemptCount() == 0) {
            return false;
        }
        return row.fingerprint().equals(current.fingerprint());
    }

    @Override
    public Optional<AiBlockState.Output> findShowablePrevious(
            CommentaryContext context, AiOutputRepository outputs) {
        if (context.basis().attemptCount() == 0) {
            return Optional.empty();
        }
        Map<UUID, UUID> attemptByValidItem = new HashMap<>(context.basis().validBasisItems().size() * 2);
        for (BasisItem item : context.basis().validBasisItems()) {
            attemptByValidItem.put(item.itemId(), item.attemptId());
        }
        Set<UUID> reviewableAttempts = context.basis().reviewableAttemptIds();

        List<StoredAiOutput> candidates = outputs.findPublishedByScopeOrderByPublishedDesc(
                TaskFeature.STRENGTH_WEAKNESS, context.scopeKey());
        for (StoredAiOutput candidate : candidates) {
            if (isShowable(candidate, attemptByValidItem, reviewableAttempts)) {
                return Optional.of(new AiBlockState.Output(
                        candidate.id(),
                        candidate.createdAt(),
                        candidate.content(),
                        isUnderReview(candidate.content())));
            }
        }
        return Optional.empty();
    }

    private static boolean isShowable(
            StoredAiOutput candidate,
            Map<UUID, UUID> attemptByValidItem,
            Set<UUID> reviewableAttempts) {
        List<UUID> cited = candidate.citedItems();
        if (cited == null || cited.isEmpty()) {
            return true;
        }
        for (UUID itemId : cited) {
            UUID attemptId = attemptByValidItem.get(itemId);
            if (attemptId == null || !reviewableAttempts.contains(attemptId)) {
                return false;
            }
        }
        return true;
    }

    private static Optional<AnalysisScope> parseScope(Map<String, Object> subject) {
        if (subject == null || subject.isEmpty()) {
            return Optional.empty();
        }
        Object kindObj = subject.get("examKindCode");
        Object rangeObj = subject.get("range");
        if (!(kindObj instanceof String kind) || kind.isBlank()
                || !(rangeObj instanceof String rangeRaw) || rangeRaw.isBlank()) {
            return Optional.empty();
        }
        UUID subjectItemId = null;
        Object subjObj = subject.get("subjectItemId");
        if (subjObj instanceof UUID id) {
            subjectItemId = id;
        } else if (subjObj instanceof String text && !text.isBlank()) {
            try {
                subjectItemId = UUID.fromString(text.trim());
            } catch (IllegalArgumentException ex) {
                return Optional.empty();
            }
        }
        try {
            Range range = Range.valueOf(rangeRaw.trim().toUpperCase(Locale.ROOT));
            return Optional.of(new AnalysisScope(kind.trim().toUpperCase(Locale.ROOT), subjectItemId, range));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
