package vn.unicom.thi360.ai.application.commentary;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskService.CreateGate;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.ValidationException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.LocaleConfig;

@Service
public class CommentaryService {

    public static final String BENEFIT_NOT_INCLUDED_CODE = "AI_BENEFIT_NOT_INCLUDED";

    public record CommentaryView(String fingerprint, String locale, AiBlockState state) {}

    private final CurrentUserProvider currentUserProvider;
    private final UserDirectory userDirectory;
    private final CommentaryContextBuilder contextBuilder;
    private final CommentaryTaskSpec taskSpec;
    private final AiTaskService taskService;

    public CommentaryService(
            CurrentUserProvider currentUserProvider,
            UserDirectory userDirectory,
            CommentaryContextBuilder contextBuilder,
            CommentaryTaskSpec taskSpec,
            AiTaskService taskService) {
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.contextBuilder = Objects.requireNonNull(contextBuilder);
        this.taskSpec = Objects.requireNonNull(taskSpec);
        this.taskService = Objects.requireNonNull(taskService);
    }

    public CommentaryView readForCurrentLearner(String kind, UUID subjectItemId, String rangeRaw) {
        UUID ownerId = requireLearner();
        AnalysisScope scope = parseScope(kind, subjectItemId, rangeRaw);
        String locale = currentLocaleCode();

        CommentaryContext context = contextBuilder.build(ownerId, scope, locale);
        if (context.basis().attemptCount() == 0) {
            return new CommentaryView(
                    context.fingerprint(),
                    context.locale(),
                    new AiBlockState.NotEnoughData(List.of("NO_SCORED_ATTEMPTS")));
        }

        Supplier<CreateGate> createGate = createGateFor(context);
        AiBlockState state = taskService.readState(taskSpec, context, createGate);
        return new CommentaryView(context.fingerprint(), context.locale(), state);
    }

    public CommentaryView requestForCurrentLearner(String kind, UUID subjectItemId, String rangeRaw) {
        UUID ownerId = requireLearner();
        AnalysisScope scope = parseScope(kind, subjectItemId, rangeRaw);
        String locale = currentLocaleCode();

        CommentaryContext context = contextBuilder.build(ownerId, scope, locale);
        if (context.basis().attemptCount() == 0) {
            return new CommentaryView(
                    context.fingerprint(),
                    context.locale(),
                    new AiBlockState.NotEnoughData(List.of("NO_SCORED_ATTEMPTS")));
        }

        if (!context.basis().hasStrengthWeaknessBenefit()) {
            AiBlockState currentState = taskService.readState(
                    taskSpec, context, () -> new CreateGate.Denied(new AiBlockState.NoBenefit()));
            if (currentState instanceof AiBlockState.Ready) {
                return new CommentaryView(context.fingerprint(), context.locale(), currentState);
            }
            throw new ForbiddenException(
                    BENEFIT_NOT_INCLUDED_CODE,
                    "Strength/weakness AI benefit is not included for this analysis scope");
        }

        AiBlockState state = taskService.requestOrRead(taskSpec, context, CreateGate.Allowed::new);
        return new CommentaryView(context.fingerprint(), context.locale(), state);
    }

    private Supplier<CreateGate> createGateFor(CommentaryContext context) {
        if (context.basis().hasStrengthWeaknessBenefit()) {
            return CreateGate.Allowed::new;
        }
        return () -> new CreateGate.Denied(new AiBlockState.NoBenefit());
    }

    private UUID requireLearner() {
        CurrentUser user = currentUserProvider.requireCurrentUser();
        if (user.realm() != Realm.APP || user.access() != Access.EXAM) {
            throw new ForbiddenException("ATTEMPT_ACCESS_FORBIDDEN", null);
        }
        UserDetailSummary account = userDirectory
                .findDetailById(user.id())
                .orElseThrow(() -> new ForbiddenException("ATTEMPT_ACCESS_FORBIDDEN", null));
        if (account.deleted() || account.platformAdmin() || !"ACTIVE".equals(account.status())) {
            throw new ForbiddenException("ATTEMPT_ACCESS_FORBIDDEN", null);
        }
        return user.id();
    }

    private static AnalysisScope parseScope(String kind, UUID subjectItemId, String rangeRaw) {
        if (kind == null || kind.isBlank()) {
            throw new ValidationException("EXAM_KIND_REQUIRED", "Exam kind is required", List.of());
        }
        Range range = parseRange(rangeRaw);
        return new AnalysisScope(kind.trim().toUpperCase(Locale.ROOT), subjectItemId, range);
    }

    private static Range parseRange(String raw) {
        if (raw == null || raw.isBlank()) {
            return Range.D90;
        }
        try {
            return Range.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("INVALID_ANALYSIS_RANGE", "Unsupported range: " + raw, List.of());
        }
    }

    private static String currentLocaleCode() {
        Locale locale = LocaleConfig.currentLocale();
        return CommentaryContextBuilder.normalizeLocale(locale != null ? locale.getLanguage() : "vi");
    }
}
