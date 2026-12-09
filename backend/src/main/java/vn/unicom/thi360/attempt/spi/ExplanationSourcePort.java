package vn.unicom.thi360.attempt.spi;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public interface ExplanationSourcePort {

    enum Eligibility {
        ELIGIBLE,
        HIDDEN
    }

    enum Outcome {
        CORRECT,
        PARTIAL,
        WRONG,
        BLANK,
        PENDING_REVIEW
    }

    enum AssetPlace {
        PARENT_PASSAGE,
        STEM,
        OPTION,
        STATEMENT,
        MATCHING_LEFT,
        MATCHING_RIGHT,
        SOLUTION,
        ATTACHMENT,
        PARENT_ATTACHMENT
    }

    record SourceAsset(UUID assetId, AssetPlace place, String placeLabel, String mime) {
        public SourceAsset {
            Objects.requireNonNull(assetId, "assetId must not be null");
            Objects.requireNonNull(place, "place must not be null");
        }
    }

    record OptionItem(String id, String label, String contentHtml, boolean correct, boolean chosen) {
        public OptionItem {
            Objects.requireNonNull(label, "label must not be null");
        }
    }

    record StatementItem(
            String id,
            String label,
            String contentHtml,
            Boolean expected,
            Boolean chosen,
            Boolean matched) {
        public StatementItem {
            Objects.requireNonNull(label, "label must not be null");
        }
    }

    record ClozeBlankItem(
            String id,
            String label,
            List<String> expectedAnswers,
            String studentAnswer,
            String outcome) {
        public ClozeBlankItem {
            Objects.requireNonNull(label, "label must not be null");
            expectedAnswers = expectedAnswers == null ? List.of() : List.copyOf(expectedAnswers);
        }
    }

    record MatchingSideItem(String id, String label, String contentHtml) {
        public MatchingSideItem {
            Objects.requireNonNull(label, "label must not be null");
        }
    }

    record MatchingPairItem(
            String leftLabel,
            String expectedRightLabel,
            String chosenRightLabel,
            Boolean matched) {
        public MatchingPairItem {
            Objects.requireNonNull(leftLabel, "leftLabel must not be null");
        }
    }

    record ExplanationSource(
            UUID attemptId,
            UUID itemId,
            UUID ownerId,
            UUID questionId,
            int questionVersionNo,
            String questionCode,
            QuestionType questionType,
            Eligibility eligibility,
            Outcome outcome,
            String parentPassageHtml,
            String stemHtml,
            String solutionHtml,
            List<OptionItem> options,
            List<StatementItem> statements,
            List<ClozeBlankItem> blanks,
            List<MatchingSideItem> matchingLeft,
            List<MatchingSideItem> matchingRight,
            List<MatchingPairItem> matchingPairs,
            List<String> expectedShortAnswers,
            String studentShortAnswer,
            String canonicalAnswerJson,
            String canonicalGradingDetailJson,
            List<SourceAsset> assets) {
        public ExplanationSource {
            Objects.requireNonNull(attemptId, "attemptId must not be null");
            Objects.requireNonNull(itemId, "itemId must not be null");
            Objects.requireNonNull(ownerId, "ownerId must not be null");
            Objects.requireNonNull(questionId, "questionId must not be null");
            Objects.requireNonNull(questionType, "questionType must not be null");
            Objects.requireNonNull(eligibility, "eligibility must not be null");
            options = options == null ? List.of() : List.copyOf(options);
            statements = statements == null ? List.of() : List.copyOf(statements);
            blanks = blanks == null ? List.of() : List.copyOf(blanks);
            matchingLeft = matchingLeft == null ? List.of() : List.copyOf(matchingLeft);
            matchingRight = matchingRight == null ? List.of() : List.copyOf(matchingRight);
            matchingPairs = matchingPairs == null ? List.of() : List.copyOf(matchingPairs);
            expectedShortAnswers = expectedShortAnswers == null ? List.of() : List.copyOf(expectedShortAnswers);
            canonicalAnswerJson = canonicalAnswerJson == null ? "" : canonicalAnswerJson;
            canonicalGradingDetailJson = canonicalGradingDetailJson == null ? "" : canonicalGradingDetailJson;
            assets = assets == null ? List.of() : List.copyOf(assets);
        }
    }

    record AttemptView(UUID attemptId, boolean reviewable, List<ExplanationSource> items) {
        public AttemptView {
            Objects.requireNonNull(attemptId, "attemptId must not be null");
            items = items == null ? List.of() : List.copyOf(items);
        }
    }

    Optional<AttemptView> loadAttempt(UUID owner, UUID attemptId);

    Optional<ExplanationSource> load(UUID owner, UUID attemptId, UUID itemId);
}
