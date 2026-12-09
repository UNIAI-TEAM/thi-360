package vn.unicom.thi360.ai.application.commentary;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisBasis;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisScope;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.BasisItem;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;

public record CommentaryContext(
        UUID ownerId,
        AnalysisScope scope,
        String locale,
        AnalysisBasis basis,
        List<FocusTargetContext> focusTargets,
        List<StrengthTarget> strengthTargets,
        String scopeKey,
        String fingerprint,
        String resultKey) {

    public CommentaryContext {
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(locale, "locale must not be null");
        Objects.requireNonNull(basis, "basis must not be null");
        focusTargets = focusTargets == null ? List.of() : List.copyOf(focusTargets);
        strengthTargets = strengthTargets == null ? List.of() : List.copyOf(strengthTargets);
        Objects.requireNonNull(scopeKey, "scopeKey must not be null");
        Objects.requireNonNull(fingerprint, "fingerprint must not be null");
        Objects.requireNonNull(resultKey, "resultKey must not be null");
    }

    public record TargetKey(TargetKind kind, UUID id) {
        public TargetKey {
            Objects.requireNonNull(kind, "kind must not be null");
            Objects.requireNonNull(id, "id must not be null");
        }
    }

    public record MediaTextKey(UUID assetId, String contentDigest, MediaKind kind) {
        public MediaTextKey {
            Objects.requireNonNull(assetId, "assetId must not be null");
            Objects.requireNonNull(contentDigest, "contentDigest must not be null");
            Objects.requireNonNull(kind, "kind must not be null");
        }
    }

    public record SelectedQuestion(
            BasisItem item,
            String renderedText,
            List<MediaTextKey> mediaTextKeys) {
        public SelectedQuestion {
            Objects.requireNonNull(item, "item must not be null");
            renderedText = renderedText == null ? "" : renderedText;
            mediaTextKeys = mediaTextKeys == null ? List.of() : List.copyOf(mediaTextKeys);
        }
    }

    public record FocusTargetContext(
            FocusTarget target,
            List<SelectedQuestion> selectedQuestions) {
        public FocusTargetContext {
            Objects.requireNonNull(target, "target must not be null");
            selectedQuestions = selectedQuestions == null ? List.of() : List.copyOf(selectedQuestions);
        }

        public TargetKey targetKey() {
            return new TargetKey(target.kind(), targetId(target));
        }
    }

    public static UUID targetId(FocusTarget target) {
        return target.kind() == TargetKind.TOPIC && target.topicItemId() != null
                ? target.topicItemId()
                : target.subjectItemId();
    }

    public static UUID targetId(StrengthTarget target) {
        return target.kind() == TargetKind.TOPIC && target.topicItemId() != null
                ? target.topicItemId()
                : target.subjectItemId();
    }

    public static String scopeKeyOf(UUID ownerId, AnalysisScope scope, String locale) {
        String subjectPart = scope.subjectItemId() == null ? "ALL" : scope.subjectItemId().toString();
        return "commentary:"
                + ownerId
                + ":"
                + scope.examKindCode()
                + ":"
                + subjectPart
                + ":"
                + scope.range().name()
                + ":"
                + locale;
    }

    public static String resultKeyOf(String scopeKey, String fingerprint) {
        return scopeKey + ":" + fingerprint;
    }

    public boolean requiresNotEnoughDataNote() {
        if (!focusTargets.isEmpty() || !strengthTargets.isEmpty()) {
            return false;
        }
        if (basis.scopeLabel() != null) {
            return basis.scopeLabel().code()
                    == vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.LabelCode.NOT_ENOUGH;
        }
        return false;
    }
}
