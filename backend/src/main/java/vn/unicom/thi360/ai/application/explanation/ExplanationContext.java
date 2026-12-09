package vn.unicom.thi360.ai.application.explanation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.AssetPlace;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.ClozeBlankItem;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Eligibility;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.ExplanationSource;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.MatchingPairItem;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.MatchingSideItem;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.OptionItem;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.SourceAsset;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.StatementItem;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public record ExplanationContext(
        UUID attemptId,
        UUID itemId,
        UUID ownerId,
        String locale,
        UUID questionId,
        int questionVersionNo,
        String questionCode,
        QuestionType questionType,
        boolean eligible,
        Outcome outcome,
        String parentPassageHtml,
        String stemHtml,
        String solutionHtml,
        List<Option> options,
        List<Statement> statements,
        List<ClozeBlank> blanks,
        List<MatchingSide> matchingLeft,
        List<MatchingSide> matchingRight,
        List<MatchingPair> matchingPairs,
        List<String> expectedShortAnswers,
        String studentShortAnswer,
        String canonicalAnswerJson,
        String canonicalGradingDetailJson,
        List<Asset> assets) {

    public enum AssetCategory {
        IMAGE,
        AUDIO,
        UNSUPPORTED
    }

    public enum PartStatus {
        CORRECT,
        WRONG,
        MISSING
    }

    public record ExpectedPart(String label, PartStatus status) {}

    public record Asset(UUID assetId, AssetPlace place, String placeLabel, String mime, AssetCategory category) {
        public MediaKind mediaKind() {
            return switch (category) {
                case IMAGE -> MediaKind.IMAGE_DESCRIPTION;
                case AUDIO -> MediaKind.AUDIO_TRANSCRIPT;
                case UNSUPPORTED -> null;
            };
        }
    }

    public record Option(String label, String contentHtml, boolean correct, boolean chosen) {}

    public record Statement(
            String label, String contentHtml, Boolean expected, Boolean chosen, Boolean matched) {}

    public record ClozeBlank(
            String label, List<String> expectedAnswers, String studentAnswer, String outcome) {}

    public record MatchingSide(String label, String contentHtml) {}

    public record MatchingPair(
            String leftLabel, String expectedRightLabel, String chosenRightLabel, Boolean matched) {}

    public ExplanationContext {
        Objects.requireNonNull(attemptId, "attemptId must not be null");
        Objects.requireNonNull(itemId, "itemId must not be null");
        Objects.requireNonNull(ownerId, "ownerId must not be null");
        locale = normalizeLocale(locale);
        Objects.requireNonNull(questionId, "questionId must not be null");
        Objects.requireNonNull(questionType, "questionType must not be null");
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

    public static ExplanationContext fromSource(ExplanationSource source, String locale) {
        Objects.requireNonNull(source, "source must not be null");
        List<Option> opts = source.options().stream()
                .map(ExplanationContext::mapOption)
                .toList();
        List<Statement> stmts = source.statements().stream()
                .map(ExplanationContext::mapStatement)
                .toList();
        List<ClozeBlank> clozes = source.blanks().stream()
                .map(ExplanationContext::mapCloze)
                .toList();
        List<MatchingSide> left = source.matchingLeft().stream()
                .map(ExplanationContext::mapSide)
                .toList();
        List<MatchingSide> right = source.matchingRight().stream()
                .map(ExplanationContext::mapSide)
                .toList();
        List<MatchingPair> pairs = source.matchingPairs().stream()
                .map(ExplanationContext::mapPair)
                .toList();
        List<Asset> mappedAssets = source.assets().stream()
                .map(ExplanationContext::mapAsset)
                .toList();

        return new ExplanationContext(
                source.attemptId(),
                source.itemId(),
                source.ownerId(),
                locale,
                source.questionId(),
                source.questionVersionNo(),
                source.questionCode(),
                source.questionType(),
                source.eligibility() == Eligibility.ELIGIBLE,
                source.outcome(),
                source.parentPassageHtml(),
                source.stemHtml(),
                source.solutionHtml(),
                opts,
                stmts,
                clozes,
                left,
                right,
                pairs,
                source.expectedShortAnswers(),
                source.studentShortAnswer(),
                source.canonicalAnswerJson(),
                source.canonicalGradingDetailJson(),
                mappedAssets);
    }

    public List<ExpectedPart> expectedParts() {
        return switch (questionType) {
            case TRUE_FALSE -> statements.stream()
                    .map(s -> {
                        PartStatus status;
                        if (s.chosen() == null) {
                            status = PartStatus.MISSING;
                        } else if (Boolean.TRUE.equals(s.matched())) {
                            status = PartStatus.CORRECT;
                        } else {
                            status = PartStatus.WRONG;
                        }
                        return new ExpectedPart(s.label(), status);
                    })
                    .toList();
            case CLOZE -> blanks.stream()
                    .map(b -> {
                        PartStatus status;
                        if ("CORRECT".equals(b.outcome())) {
                            status = PartStatus.CORRECT;
                        } else if ("WRONG".equals(b.outcome())) {
                            status = PartStatus.WRONG;
                        } else {
                            status = PartStatus.MISSING;
                        }
                        return new ExpectedPart(b.label(), status);
                    })
                    .toList();
            case MATCHING -> matchingPairs.stream()
                    .map(p -> {
                        PartStatus status;
                        if (p.chosenRightLabel() == null || p.chosenRightLabel().isBlank()) {
                            status = PartStatus.MISSING;
                        } else if (Boolean.TRUE.equals(p.matched())) {
                            status = PartStatus.CORRECT;
                        } else {
                            status = PartStatus.WRONG;
                        }
                        return new ExpectedPart(p.leftLabel(), status);
                    })
                    .toList();
            case MULTIPLE_CHOICE -> {
                if (outcome != Outcome.PARTIAL) {
                    yield List.of();
                }
                List<ExpectedPart> parts = new ArrayList<>();
                for (Option opt : options) {
                    if (opt.correct() && opt.chosen()) {
                        parts.add(new ExpectedPart(opt.label(), PartStatus.CORRECT));
                    } else if (opt.correct()) {
                        parts.add(new ExpectedPart(opt.label(), PartStatus.MISSING));
                    } else if (opt.chosen()) {
                        parts.add(new ExpectedPart(opt.label(), PartStatus.WRONG));
                    }
                }
                yield List.copyOf(parts);
            }
            default -> List.of();
        };
    }

    public static AssetCategory classifyMime(String mime) {
        if (mime == null || mime.isBlank()) {
            return AssetCategory.UNSUPPORTED;
        }
        String normalized = mime.split(";")[0].trim().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("image/")) {
            return AssetCategory.IMAGE;
        }
        if (normalized.startsWith("audio/")) {
            return AssetCategory.AUDIO;
        }
        return AssetCategory.UNSUPPORTED;
    }

    public static String normalizeLocale(String locale) {
        if (locale != null && locale.trim().toLowerCase(Locale.ROOT).startsWith("en")) {
            return "en";
        }
        return "vi";
    }

    private static Option mapOption(OptionItem item) {
        return new Option(item.label(), item.contentHtml(), item.correct(), item.chosen());
    }

    private static Statement mapStatement(StatementItem item) {
        return new Statement(item.label(), item.contentHtml(), item.expected(), item.chosen(), item.matched());
    }

    private static ClozeBlank mapCloze(ClozeBlankItem item) {
        return new ClozeBlank(item.label(), item.expectedAnswers(), item.studentAnswer(), item.outcome());
    }

    private static MatchingSide mapSide(MatchingSideItem item) {
        return new MatchingSide(item.label(), item.contentHtml());
    }

    private static MatchingPair mapPair(MatchingPairItem item) {
        return new MatchingPair(
                item.leftLabel(), item.expectedRightLabel(), item.chosenRightLabel(), item.matched());
    }

    private static Asset mapAsset(SourceAsset asset) {
        return new Asset(
                asset.assetId(),
                asset.place(),
                asset.placeLabel(),
                asset.mime(),
                classifyMime(asset.mime()));
    }
}
