package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.TargetKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.NotEnoughDataNote;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.PriorityItem;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.StrengthItem;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ContentGuard;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;

public final class CommentarySchemaValidator {

    private static final Pattern CODE_FENCE =
            Pattern.compile("^```(?:json)?\\s*\\R([\\s\\S]*?)\\R```\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_TOKEN =
            Pattern.compile("(?<![\\p{L}\\d])(-?\\d+(?:[.,]\\d+)?)(%)?(?![\\p{L}\\d])");
    private static final Pattern FRACTION =
            Pattern.compile("(?<![\\p{L}\\d])(\\d+)\\s*/\\s*(\\d+)(?![\\p{L}\\d])");

    private final ObjectMapper objectMapper;

    public CommentarySchemaValidator(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public ParseResult<CommentaryOutput> parse(CommentaryContext context, String rawText) {
        Objects.requireNonNull(context, "context must not be null");
        if (rawText == null || rawText.isBlank()) {
            return new ParseResult.Invalid<>("blank commentary response");
        }

        String cleaned = stripCodeFence(rawText.trim());
        JsonNode root;
        try {
            root = objectMapper.readTree(cleaned);
        } catch (Exception ex) {
            return new ParseResult.Invalid<>("invalid JSON: " + ex.getMessage());
        }
        if (root == null || !root.isObject()) {
            return new ParseResult.Invalid<>("root must be JSON object");
        }

        String summary = requireSafeNonBlank(root, "summary");
        if (summary == null) {
            return new ParseResult.Invalid<>("missing or unsafe summary");
        }

        Map<TargetKey, FocusTarget> expectedFocus = new HashMap<>();
        for (FocusTargetContext fc : context.focusTargets()) {
            expectedFocus.put(fc.targetKey(), fc.target());
        }
        Map<TargetKey, StrengthTarget> expectedStrength = new HashMap<>();
        for (StrengthTarget st : context.strengthTargets()) {
            expectedStrength.put(new TargetKey(st.kind(), CommentaryContext.targetId(st)), st);
        }
        Integer rangeDays = rangeDays(context.scope().range());

        List<PriorityItem> priorities = new ArrayList<>();
        JsonNode prioritiesNode = root.get("priorities");
        if (prioritiesNode != null && !prioritiesNode.isNull()) {
            if (!prioritiesNode.isArray()) {
                return new ParseResult.Invalid<>("priorities must be an array");
            }
            Set<TargetKey> seen = new HashSet<>();
            for (JsonNode item : prioritiesNode) {
                if (!item.isObject()) {
                    return new ParseResult.Invalid<>("priority item must be an object");
                }
                TargetKey key = parseTargetKey(item);
                if (key == null || !expectedFocus.containsKey(key) || !seen.add(key)) {
                    return new ParseResult.Invalid<>("priority targetId invalid, duplicate, or not in NEEDS_WORK list");
                }
                String focus = requireSafeNonBlank(item, "focus");
                String evidence = requireSafeNonBlank(item, "evidence");
                String observation = requireSafeNonBlank(item, "observation");
                String whyPriority = requireSafeNonBlank(item, "whyPriority");
                String nextAction = requireSafeNonBlank(item, "nextAction");
                String selfCheck = requireSafeNonBlank(item, "selfCheck");
                if (focus == null || evidence == null || observation == null
                        || whyPriority == null || nextAction == null || selfCheck == null) {
                    return new ParseResult.Invalid<>("priority item missing required safe field");
                }
                FocusTarget target = expectedFocus.get(key);
                if (!isValidFocusEvidence(evidence, target, rangeDays)) {
                    return new ParseResult.Invalid<>("priority evidence numbers do not match target " + key.id());
                }
                priorities.add(new PriorityItem(
                        key.kind().name(),
                        key.id(),
                        focus,
                        evidence,
                        observation,
                        whyPriority,
                        nextAction,
                        selfCheck));
            }
        }
        if (priorities.size() != expectedFocus.size()) {
            return new ParseResult.Invalid<>(
                    "priority count mismatch: expected " + expectedFocus.size() + " got " + priorities.size());
        }

        List<StrengthItem> strengths = new ArrayList<>();
        JsonNode strengthsNode = root.get("strengths");
        if (strengthsNode != null && !strengthsNode.isNull()) {
            if (!strengthsNode.isArray()) {
                return new ParseResult.Invalid<>("strengths must be an array");
            }
            Set<TargetKey> seen = new HashSet<>();
            for (JsonNode item : strengthsNode) {
                if (!item.isObject()) {
                    return new ParseResult.Invalid<>("strength item must be an object");
                }
                TargetKey key = parseTargetKey(item);
                if (key == null || !expectedStrength.containsKey(key) || !seen.add(key)) {
                    return new ParseResult.Invalid<>("strength targetId invalid, duplicate, or not in STRENGTH list");
                }
                String focus = requireSafeNonBlank(item, "focus");
                String evidence = requireSafeNonBlank(item, "evidence");
                String keepUpAction = requireSafeNonBlank(item, "keepUpAction");
                if (focus == null || evidence == null || keepUpAction == null) {
                    return new ParseResult.Invalid<>("strength item missing required safe field");
                }
                StrengthTarget target = expectedStrength.get(key);
                if (!isValidStrengthEvidence(evidence, target, rangeDays)) {
                    return new ParseResult.Invalid<>("strength evidence numbers do not match target " + key.id());
                }
                strengths.add(new StrengthItem(
                        key.kind().name(),
                        key.id(),
                        focus,
                        evidence,
                        keepUpAction));
            }
        }
        if (strengths.size() != expectedStrength.size()) {
            return new ParseResult.Invalid<>(
                    "strength count mismatch: expected " + expectedStrength.size() + " got " + strengths.size());
        }

        NotEnoughDataNote notEnoughData = null;
        JsonNode nedNode = root.get("notEnoughData");
        if (nedNode != null && !nedNode.isNull()) {
            if (!nedNode.isObject()) {
                return new ParseResult.Invalid<>("notEnoughData must be an object");
            }
            String whatIsMissing = requireSafeNonBlank(nedNode, "whatIsMissing");
            String recommendedNextStep = requireSafeNonBlank(nedNode, "recommendedNextStep");
            if (whatIsMissing == null || recommendedNextStep == null) {
                return new ParseResult.Invalid<>("notEnoughData missing required safe field");
            }
            notEnoughData = new NotEnoughDataNote(whatIsMissing, recommendedNextStep);
        }
        if (context.requiresNotEnoughDataNote() && notEnoughData == null) {
            return new ParseResult.Invalid<>("notEnoughData is required for NOT_ENOUGH scope");
        }

        CommentaryOutput output = new CommentaryOutput(summary, priorities, strengths, notEnoughData);
        if (!ContentGuard.isSafeContent(output.toContentMap())) {
            return new ParseResult.Invalid<>("unsafe content detected");
        }
        return new ParseResult.Valid<>(output);
    }

    static boolean isValidFocusEvidence(String evidence, FocusTarget target, Integer rangeDays) {
        Set<Integer> allowed = new LinkedHashSet<>();
        allowed.add(target.correctCount());
        allowed.add(target.sampleQuestionCount());
        allowed.add(target.sampleAttemptCount());
        if (target.partialCount() > 0) {
            allowed.add(target.partialCount());
            allowed.add(target.correctCount() + target.partialCount());
        }
        if (target.wrongCount() > 0) {
            allowed.add(target.wrongCount());
        }
        int blankCount = target.sampleQuestionCount()
                - target.correctCount()
                - target.partialCount()
                - target.wrongCount();
        if (blankCount > 0) {
            allowed.add(blankCount);
        }
        if (rangeDays != null) {
            allowed.add(rangeDays);
        }

        Set<Integer> allowedNumerators = new LinkedHashSet<>();
        allowedNumerators.add(target.correctCount());
        allowedNumerators.add(target.correctCount() + target.partialCount());
        if (target.partialCount() > 0) {
            allowedNumerators.add(target.partialCount());
        }
        if (target.wrongCount() > 0) {
            allowedNumerators.add(target.wrongCount());
        }
        if (blankCount > 0) {
            allowedNumerators.add(blankCount);
        }

        List<Double> allowedPercentages = new ArrayList<>();
        if (target.sampleQuestionCount() > 0) {
            double denom = target.sampleQuestionCount();
            allowedPercentages.add(target.correctCount() * 100.0 / denom);
            allowedPercentages.add((target.correctCount() + target.partialCount()) * 100.0 / denom);
            if (target.partialCount() > 0) {
                allowedPercentages.add(target.partialCount() * 100.0 / denom);
            }
            if (target.wrongCount() > 0) {
                allowedPercentages.add(target.wrongCount() * 100.0 / denom);
            }
            if (blankCount > 0) {
                allowedPercentages.add(blankCount * 100.0 / denom);
            }
        }

        return validateEvidenceNumbers(
                evidence,
                target.correctCount(),
                target.sampleQuestionCount(),
                target.sampleAttemptCount(),
                allowed,
                allowedNumerators,
                allowedPercentages);
    }

    static boolean isValidStrengthEvidence(String evidence, StrengthTarget target, Integer rangeDays) {
        Set<Integer> allowed = new LinkedHashSet<>();
        allowed.add(target.correctCount());
        allowed.add(target.sampleQuestionCount());
        allowed.add(target.sampleAttemptCount());
        if (rangeDays != null) {
            allowed.add(rangeDays);
        }

        Set<Integer> allowedNumerators = Set.of(target.correctCount());
        List<Double> allowedPercentages = target.sampleQuestionCount() > 0
                ? List.of(target.correctCount() * 100.0 / target.sampleQuestionCount())
                : List.of();

        return validateEvidenceNumbers(
                evidence,
                target.correctCount(),
                target.sampleQuestionCount(),
                target.sampleAttemptCount(),
                allowed,
                allowedNumerators,
                allowedPercentages);
    }

    private static boolean validateEvidenceNumbers(
            String evidence,
            int correctCount,
            int sampleQuestionCount,
            int sampleAttemptCount,
            Set<Integer> allowedIntegers,
            Set<Integer> allowedNumerators,
            List<Double> allowedPercentages) {
        Matcher fractionMatcher = FRACTION.matcher(evidence);
        while (fractionMatcher.find()) {
            int num = parseNonNegativeInt(fractionMatcher.group(1));
            int den = parseNonNegativeInt(fractionMatcher.group(2));
            if (den != sampleQuestionCount || !allowedNumerators.contains(num)) {
                return false;
            }
        }

        Set<Integer> seenIntegers = new HashSet<>();
        Matcher tokenMatcher = NUMBER_TOKEN.matcher(evidence);
        while (tokenMatcher.find()) {
            String rawNum = tokenMatcher.group(1);
            boolean isPercent = tokenMatcher.group(2) != null;
            if (rawNum.startsWith("-")) {
                return false;
            }
            if (isPercent) {
                double pct;
                try {
                    pct = Double.parseDouble(rawNum.replace(',', '.'));
                } catch (NumberFormatException ex) {
                    return false;
                }
                boolean matched = false;
                for (double expected : allowedPercentages) {
                    if (Math.abs(pct - expected) <= 0.51) {
                        matched = true;
                        break;
                    }
                }
                if (!matched) {
                    return false;
                }
            } else {
                if (rawNum.contains(".") || rawNum.contains(",")) {
                    return false;
                }
                int value = parseNonNegativeInt(rawNum);
                if (value < 0 || !allowedIntegers.contains(value)) {
                    return false;
                }
                seenIntegers.add(value);
            }
        }

        return seenIntegers.contains(correctCount)
                && seenIntegers.contains(sampleQuestionCount)
                && seenIntegers.contains(sampleAttemptCount);
    }

    private static int parseNonNegativeInt(String raw) {
        try {
            int value = Integer.parseInt(raw);
            return value >= 0 ? value : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static Integer rangeDays(Range range) {
        return switch (range) {
            case D30 -> 30;
            case D90 -> 90;
            case ALL -> null;
        };
    }

    private static TargetKey parseTargetKey(JsonNode node) {
        String kindRaw = requireSafeNonBlank(node, "targetKind");
        String idRaw = requireSafeNonBlank(node, "targetId");
        if (kindRaw == null || idRaw == null) {
            return null;
        }
        try {
            TargetKind kind = TargetKind.valueOf(kindRaw.trim().toUpperCase(java.util.Locale.ROOT));
            UUID id = UUID.fromString(idRaw.trim());
            return new TargetKey(kind, id);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private static String requireSafeNonBlank(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || !value.isTextual()) {
            return null;
        }
        String text = value.asText().trim();
        if (text.isEmpty() || !ContentGuard.isSafeText(text)) {
            return null;
        }
        return text;
    }

    private static String stripCodeFence(String text) {
        Matcher matcher = CODE_FENCE.matcher(text);
        if (matcher.matches()) {
            return matcher.group(1).trim();
        }
        return text;
    }
}
