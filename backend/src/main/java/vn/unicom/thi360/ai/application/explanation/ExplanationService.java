package vn.unicom.thi360.ai.application.explanation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.ai.application.explanation.ExplanationEligibilityEvaluator.CachedMediaChecker;
import vn.unicom.thi360.ai.application.task.AiTaskService;
import vn.unicom.thi360.ai.application.task.AiTaskService.CreateGate;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.domain.AiBlockState;
import vn.unicom.thi360.ai.domain.ConnectionRole;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.domain.StoredAiConfig;
import vn.unicom.thi360.ai.infrastructure.AiConfigRepository;
import vn.unicom.thi360.ai.infrastructure.AiMediaTextRepository;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AttemptView;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Eligibility;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.ExplanationSource;
import vn.unicom.thi360.commerce.spi.EntitlementBenefits;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.UserDirectory;
import vn.unicom.thi360.identity.spi.UserDirectory.UserDetailSummary;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort;
import vn.unicom.thi360.questionbank.spi.QuestionAssetContentPort.AssetContent;
import vn.unicom.thi360.shared.api.ConflictException;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserProvider;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.web.LocaleConfig;

@Service
public class ExplanationService {

    public static final String BENEFIT_AI_EXPLANATION = "aiExplanation";

    public record ItemState(UUID itemId, AiBlockState state) {}

    public record AttemptExplanations(UUID attemptId, String locale, List<ItemState> items) {}

    private final CurrentUserProvider currentUserProvider;
    private final UserDirectory userDirectory;
    private final ExplanationSourcePort explanationSourcePort;
    private final EntitlementPort entitlementPort;
    private final AiConfigRepository configRepository;
    private final AiMediaTextRepository mediaTextRepository;
    private final QuestionAssetContentPort assetContentPort;
    private final AiTaskService aiTaskService;
    private final ExplanationTaskSpec taskSpec;

    public ExplanationService(
            CurrentUserProvider currentUserProvider,
            UserDirectory userDirectory,
            ExplanationSourcePort explanationSourcePort,
            EntitlementPort entitlementPort,
            AiConfigRepository configRepository,
            AiMediaTextRepository mediaTextRepository,
            QuestionAssetContentPort assetContentPort,
            AiTaskService aiTaskService,
            ExplanationTaskSpec taskSpec) {
        this.currentUserProvider = Objects.requireNonNull(currentUserProvider);
        this.userDirectory = Objects.requireNonNull(userDirectory);
        this.explanationSourcePort = Objects.requireNonNull(explanationSourcePort);
        this.entitlementPort = Objects.requireNonNull(entitlementPort);
        this.configRepository = Objects.requireNonNull(configRepository);
        this.mediaTextRepository = Objects.requireNonNull(mediaTextRepository);
        this.assetContentPort = Objects.requireNonNull(assetContentPort);
        this.aiTaskService = Objects.requireNonNull(aiTaskService);
        this.taskSpec = Objects.requireNonNull(taskSpec);
    }

    public AttemptExplanations listForAttempt(UUID attemptId) {
        UUID learnerId = requireLearner();
        String locale = currentLocale();
        AttemptView view = explanationSourcePort
                .loadAttempt(learnerId, attemptId)
                .orElseThrow(() -> new NotFoundException("ATTEMPT_NOT_FOUND", null));
        if (!view.reviewable()) {
            throw new ConflictException("REVIEW_NOT_AVAILABLE", null);
        }

        boolean hasBenefit = hasExplanationBenefit(attemptId);
        StoredAiConfig config = configRepository.load();
        boolean mainConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN);
        boolean visionConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.VISION);
        boolean sttConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.STT);
        CachedMediaChecker mediaChecker = cachingMediaChecker();

        List<ItemState> results = new ArrayList<>(view.items().size());
        for (ExplanationSource source : view.items()) {
            if (source.eligibility() == Eligibility.HIDDEN) {
                results.add(new ItemState(source.itemId(), new AiBlockState.Hidden()));
                continue;
            }
            ExplanationContext context = ExplanationContext.fromSource(source, locale);
            AiBlockState state = aiTaskService.readState(
                    taskSpec,
                    context,
                    () -> buildCreateGate(
                            context, hasBenefit, config.enabled(), mainConfigured, visionConfigured, sttConfigured, mediaChecker));
            results.add(new ItemState(source.itemId(), state));
        }
        return new AttemptExplanations(attemptId, locale, List.copyOf(results));
    }

    public AiBlockState requestExplanation(UUID attemptId, UUID itemId) {
        UUID learnerId = requireLearner();
        String locale = currentLocale();
        AttemptView view = explanationSourcePort
                .loadAttempt(learnerId, attemptId)
                .orElseThrow(() -> new NotFoundException("ATTEMPT_NOT_FOUND", null));
        if (!view.reviewable()) {
            throw new ConflictException("REVIEW_NOT_AVAILABLE", null);
        }
        ExplanationSource source = view.items().stream()
                .filter(i -> itemId.equals(i.itemId()))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("ATTEMPT_ITEM_NOT_FOUND", null));
        if (source.eligibility() == Eligibility.HIDDEN) {
            return new AiBlockState.Hidden();
        }

        ExplanationContext context = ExplanationContext.fromSource(source, locale);
        boolean hasBenefit = hasExplanationBenefit(attemptId);
        StoredAiConfig config = configRepository.load();
        boolean mainConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.MAIN);
        boolean visionConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.VISION);
        boolean sttConfigured = ExplanationEligibilityEvaluator.isConnectionConfigured(config, ConnectionRole.STT);
        CachedMediaChecker mediaChecker = cachingMediaChecker();

        AiBlockState state = aiTaskService.requestOrRead(
                taskSpec,
                context,
                () -> buildCreateGate(
                        context,
                        hasBenefit,
                        config.enabled(),
                        mainConfigured,
                        visionConfigured,
                        sttConfigured,
                        mediaChecker));
        if (state instanceof AiBlockState.NoBenefit) {
            throw new ForbiddenException("AI_BENEFIT_NOT_INCLUDED", null);
        }
        if (state instanceof AiBlockState.MediaUnsupported) {
            throw new ConflictException("AI_MEDIA_NOT_SUPPORTED", null);
        }
        return state;
    }

    private CreateGate buildCreateGate(
            ExplanationContext context,
            boolean hasBenefit,
            boolean aiEnabled,
            boolean mainConfigured,
            boolean visionConfigured,
            boolean sttConfigured,
            CachedMediaChecker mediaChecker) {
        ExplanationEligibility eligibility = ExplanationEligibilityEvaluator.evaluate(
                new ExplanationEligibilityEvaluator.Input(
                        context.eligible(),
                        false,
                        hasBenefit,
                        aiEnabled,
                        mainConfigured,
                        visionConfigured,
                        sttConfigured,
                        context.assets()),
                mediaChecker);
        return switch (eligibility) {
            case CREATABLE, READABLE -> new CreateGate.Allowed();
            case HIDDEN -> new CreateGate.Denied(new AiBlockState.Hidden());
            case NO_BENEFIT -> new CreateGate.Denied(new AiBlockState.NoBenefit());
            case MEDIA_UNSUPPORTED -> new CreateGate.Denied(new AiBlockState.MediaUnsupported());
            case PAUSED -> new CreateGate.Denied(new AiBlockState.Paused());
        };
    }

    private CachedMediaChecker cachingMediaChecker() {
        Map<String, Boolean> cache = new HashMap<>();
        return (assetId, kind) -> cache.computeIfAbsent(
                assetId + "|" + kind.name(), ignored -> hasCachedMediaText(assetId, kind));
    }

    private boolean hasCachedMediaText(UUID assetId, MediaKind kind) {
        try {
            Optional<AssetContent> loaded = assetContentPort.loadContent(assetId);
            if (loaded.isEmpty() || loaded.get().content() == null || loaded.get().content().length == 0) {
                return false;
            }
            String digest = MediaStepCoordinator.mediaDigest(loaded.get().content(), kind);
            return mediaTextRepository.find(assetId, digest, kind).isPresent();
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private boolean hasExplanationBenefit(UUID attemptId) {
        try {
            EntitlementBenefits entitlement = entitlementPort.benefitsOf(attemptId);
            if (entitlement == null || entitlement.benefits() == null) {
                return false;
            }
            return Boolean.TRUE.equals(entitlement.benefits().get(BENEFIT_AI_EXPLANATION));
        } catch (NotFoundException ex) {
            return false;
        }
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

    private static String currentLocale() {
        return ExplanationContext.normalizeLocale(LocaleConfig.currentLocale().getLanguage());
    }
}
