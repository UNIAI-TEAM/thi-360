package vn.unicom.thi360.ai.application.commentary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.DifficultyInfo;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.FocusTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.PreliminaryTargetContext;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.SelectedQuestion;
import vn.unicom.thi360.ai.application.commentary.CommentaryContext.TargetKey;
import vn.unicom.thi360.ai.application.commentary.CommentaryDisplayNames.PhraseMapping;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.NotEnoughDataNote;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.PreliminaryNote;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.PriorityItem;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput.StrengthItem;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ContentGuard;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.AnalysisMode;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.FocusTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.MissingStrandRefSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PracticePlanSummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.PreliminaryTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.Range;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StabilitySummary;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.StrengthTarget;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TargetKind;
import vn.unicom.thi360.attempt.spi.PracticeAnalysisPort.TrendSummary;

public final class CommentarySchemaValidator {

    private static final Pattern CODE_FENCE =
            Pattern.compile("^```(?:json)?\\s*\\R([\\s\\S]*?)\\R```\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER_TOKEN =
            Pattern.compile("(?<![\\p{L}\\d])([+\\-\u2212])?(\\d+(?:[.,]\\d+)?)(%)?(?![\\p{L}\\d])");
    private static final Pattern NOTE_NUMBER_TOKEN =
            Pattern.compile("(?<!\\d)([+\\-\u2212])?(\\d+(?:[.,]\\d+)?)(%)?(?!\\d)");
    private static final Pattern FRACTION =
            Pattern.compile("(?<![\\p{L}\\d])(\\d+)\\s*/\\s*(\\d+)(?![\\p{L}\\d])");
    private static final Pattern NOTE_FRACTION =
            Pattern.compile("(?<!\\d)(\\d+)\\s*/\\s*(\\d+)(?!\\d)");
    private static final Pattern QUESTION_ORDINAL = Pattern.compile(
            "(?iu)(?<![\\p{L}\\d])(?:câu(?:\\s+số)?|questions?|q(?=\\s*#?\\d))\\s*#?(\\d+)(?:\\s*(?:,|và|and|[-–])\\s*#?(\\d+))*");
    private static final Pattern ORDINAL_DIGITS = Pattern.compile("\\d+");
    private static final double TREND_TOLERANCE = 0.5 + 1e-9;
    private static final double NOTE_PERCENT_TOLERANCE = 1.0 + 1e-9;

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
        List<PhraseMapping> difficultyPhrases = buildDifficultyPhrases(context.difficultyStats());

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

                String practicePlan = null;
                JsonNode practicePlanNode = item.get("practicePlan");
                if (target.practicePlan() != null) {
                    practicePlan = requireSafeNonBlank(item, "practicePlan");
                    if (practicePlan == null) {
                        return new ParseResult.Invalid<>("priority item missing required safe practicePlan");
                    }
                    if (!isValidPracticePlan(practicePlan, target.practicePlan(), difficultyPhrases)) {
                        return new ParseResult.Invalid<>(
                                "priority practicePlan does not match target plan " + key.id());
                    }
                } else if (practicePlanNode != null && !practicePlanNode.isNull()) {
                    practicePlan = requireSafeNonBlank(item, "practicePlan");
                    if (practicePlan == null) {
                        return new ParseResult.Invalid<>("priority practicePlan must be a safe non-blank string");
                    }
                }

                priorities.add(new PriorityItem(
                        key.kind().name(),
                        key.id(),
                        focus,
                        evidence,
                        observation,
                        whyPriority,
                        nextAction,
                        selfCheck,
                        practicePlan));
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

        Map<TargetKey, PreliminaryTargetContext> expectedPreliminary = new LinkedHashMap<>();
        for (PreliminaryTargetContext pc : context.preliminaryTargets()) {
            expectedPreliminary.put(pc.targetKey(), pc);
        }
        Map<TargetKey, ParsedPreliminaryNote> parsedPreliminary = new HashMap<>();
        JsonNode prelimNode = root.get("preliminaryNotes");
        if (prelimNode != null && !prelimNode.isNull()) {
            if (!prelimNode.isArray()) {
                return new ParseResult.Invalid<>("preliminaryNotes must be an array");
            }
            for (JsonNode item : prelimNode) {
                if (!item.isObject()) {
                    return new ParseResult.Invalid<>("preliminaryNote item must be an object");
                }
                TargetKey key = parseTargetKey(item);
                if (key == null || !expectedPreliminary.containsKey(key) || parsedPreliminary.containsKey(key)) {
                    return new ParseResult.Invalid<>(
                            "preliminaryNote targetId invalid, duplicate, or not in preliminaryTargets");
                }
                PreliminaryTargetContext expectedCtx = expectedPreliminary.get(key);
                String group = requireSafeNonBlank(item, "group");
                if (group == null || !expectedCtx.target().group().name().equals(group.toUpperCase(Locale.ROOT))) {
                    return new ParseResult.Invalid<>("preliminaryNote group mismatch for " + key.id());
                }
                String focus = requireSafeNonBlank(item, "focus");
                String observation = requireSafeNonBlank(item, "observation");
                String nextAction = requireSafeNonBlank(item, "nextAction");
                if (focus == null || observation == null || nextAction == null) {
                    return new ParseResult.Invalid<>("preliminaryNote missing required safe field");
                }
                if (!isValidPreliminaryNoteText(observation, expectedCtx, rangeDays)) {
                    return new ParseResult.Invalid<>(
                            "preliminaryNote observation numbers not allowed for target " + key.id());
                }
                if (!isValidPreliminaryNoteText(nextAction, expectedCtx, rangeDays)) {
                    return new ParseResult.Invalid<>(
                            "preliminaryNote nextAction numbers not allowed for target " + key.id());
                }
                parsedPreliminary.put(key, new ParsedPreliminaryNote(focus, observation, nextAction));
            }
        }
        if (parsedPreliminary.size() != expectedPreliminary.size()) {
            return new ParseResult.Invalid<>(
                    "preliminaryNotes count mismatch: expected "
                            + expectedPreliminary.size()
                            + " got "
                            + parsedPreliminary.size());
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
            return new ParseResult.Invalid<>("notEnoughData is required for PRELIMINARY scope");
        }

        String trend = null;
        JsonNode trendNode = root.get("trend");
        if (trendNode != null && !trendNode.isNull()) {
            trend = requireSafeNonBlank(root, "trend");
            if (trend == null) {
                return new ParseResult.Invalid<>("trend must be a safe non-blank string");
            }
            if (!isValidTrendText(trend, context.basis().stability(), context.basis().trend())) {
                return new ParseResult.Invalid<>("trend numbers or signs do not match current scope stability/trend");
            }
        } else if (context.requiresTrend()) {
            return new ParseResult.Invalid<>("trend is required when stability or trend is evaluated");
        }

        List<PreliminaryNote> orderedNotes = new ArrayList<>(context.preliminaryTargets().size());
        for (PreliminaryTargetContext pc : context.preliminaryTargets()) {
            PreliminaryTarget target = pc.target();
            TargetKey key = pc.targetKey();
            ParsedPreliminaryNote parsed = parsedPreliminary.get(key);
            String targetName = buildPreliminaryTargetName(context.locale(), target);
            String evidence = buildPreliminaryEvidence(context.locale(), target, context.scope().range());
            orderedNotes.add(new PreliminaryNote(
                    target.kind().name(),
                    CommentaryContext.targetId(target),
                    targetName,
                    target.group().name(),
                    parsed.focus(),
                    evidence,
                    parsed.observation(),
                    parsed.nextAction()));
        }

        Boolean preliminaryFlag = context.mode() == AnalysisMode.PRELIMINARY ? Boolean.TRUE : null;
        List<PreliminaryNote> finalNotes = orderedNotes.isEmpty() ? null : List.copyOf(orderedNotes);
        CommentaryOutput output = new CommentaryOutput(
                summary, priorities, strengths, notEnoughData, trend, preliminaryFlag, finalNotes);
        if (!ContentGuard.isSafeContent(output.toContentMap())) {
            return new ParseResult.Invalid<>("unsafe content detected");
        }
        return new ParseResult.Valid<>(output);
    }

    private record ParsedPreliminaryNote(String focus, String observation, String nextAction) {}

    private record IntSpan(int start, int end) {}

    private record BasisTextNumbers(
            Set<String> fractions,
            Set<Double> unsignedNumbers,
            Set<Double> signedNumbers,
            Set<Double> percentNumbers) {}

    public static String buildPreliminaryTargetName(String locale, PreliminaryTarget target) {
        if (target.kind() == TargetKind.TOPIC) {
            String topicName = CommentaryContextBuilder.pickName(locale, target.topicNameVi(), target.topicNameEn());
            if (!topicName.isBlank()) {
                return topicName;
            }
        }
        return CommentaryContextBuilder.pickName(locale, target.subjectNameVi(), target.subjectNameEn());
    }

    public static String buildPreliminaryEvidence(String locale, PreliminaryTarget target, Range range) {
        int pct = target.sampleQuestionCount() > 0
                ? (int) Math.round(target.correctCount() * 100.0 / target.sampleQuestionCount())
                : 0;
        if ("en".equals(locale)) {
            StringBuilder sb = new StringBuilder();
            sb.append(target.correctCount())
                    .append('/')
                    .append(target.sampleQuestionCount())
                    .append(" correct (")
                    .append(pct)
                    .append("%)");
            boolean hasDetail = false;
            if (target.partialCount() > 0) {
                sb.append(", ").append(target.partialCount()).append(" partial");
                hasDetail = true;
            }
            if (target.wrongCount() > 0) {
                sb.append(", ").append(target.wrongCount()).append(" wrong");
                hasDetail = true;
            }
            sb.append(hasDetail ? ", across " : " across ")
                    .append(target.sampleAttemptCount())
                    .append(target.sampleAttemptCount() == 1 ? " attempt" : " attempts");
            if (range == Range.D30) {
                sb.append(" in the last 30 days");
            } else if (range == Range.D90) {
                sb.append(" in the last 90 days");
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Đúng ")
                .append(target.correctCount())
                .append('/')
                .append(target.sampleQuestionCount())
                .append(" câu (")
                .append(pct)
                .append("%)");
        boolean hasDetail = false;
        if (target.partialCount() > 0) {
            sb.append(", đúng một phần ").append(target.partialCount()).append(" câu");
            hasDetail = true;
        }
        if (target.wrongCount() > 0) {
            sb.append(", sai ").append(target.wrongCount()).append(" câu");
            hasDetail = true;
        }
        sb.append(hasDetail ? ", qua " : " qua ")
                .append(target.sampleAttemptCount())
                .append(" lượt làm");
        if (range == Range.D30) {
            sb.append(" trong 30 ngày");
        } else if (range == Range.D90) {
            sb.append(" trong 90 ngày");
        }
        return sb.toString();
    }

    static boolean isValidPreliminaryNoteText(
            String text, PreliminaryTargetContext targetCtx, Integer rangeDays) {
        PreliminaryTarget target = targetCtx.target();

        Set<Integer> allowedIntegers = new LinkedHashSet<>();
        allowedIntegers.add(target.correctCount());
        allowedIntegers.add(target.sampleQuestionCount());
        allowedIntegers.add(target.sampleAttemptCount());
        if (target.partialCount() > 0) {
            allowedIntegers.add(target.partialCount());
            allowedIntegers.add(target.correctCount() + target.partialCount());
        }
        if (target.wrongCount() > 0) {
            allowedIntegers.add(target.wrongCount());
        }
        if (rangeDays != null) {
            allowedIntegers.add(rangeDays);
        }

        Set<Integer> allowedNumerators = new LinkedHashSet<>();
        allowedNumerators.add(target.correctCount());
        if (target.partialCount() > 0) {
            allowedNumerators.add(target.partialCount());
            allowedNumerators.add(target.correctCount() + target.partialCount());
        }
        if (target.wrongCount() > 0) {
            allowedNumerators.add(target.wrongCount());
        }

        List<Double> allowedPercentages = new ArrayList<>();
        if (target.sampleQuestionCount() > 0) {
            double denom = target.sampleQuestionCount();
            allowedPercentages.add(target.correctCount() * 100.0 / denom);
            if (target.partialCount() > 0) {
                allowedPercentages.add(target.partialCount() * 100.0 / denom);
                allowedPercentages.add((target.correctCount() + target.partialCount()) * 100.0 / denom);
            }
            if (target.wrongCount() > 0) {
                allowedPercentages.add(target.wrongCount() * 100.0 / denom);
            }
        }

        BasisTextNumbers basisNumbers = extractBasisTextNumbers(targetCtx.selectedQuestions());

        Matcher fractionMatcher = NOTE_FRACTION.matcher(text);
        while (fractionMatcher.find()) {
            int num = parseNonNegativeInt(fractionMatcher.group(1));
            int den = parseNonNegativeInt(fractionMatcher.group(2));
            boolean statFraction = den == target.sampleQuestionCount() && allowedNumerators.contains(num);
            boolean basisFraction = basisNumbers.fractions().contains(num + "/" + den);
            if (!statFraction && !basisFraction) {
                return false;
            }
        }

        List<IntSpan> ordinalSpans = findQuestionOrdinalSpans(text, targetCtx.selectedQuestions().size());

        Matcher tokenMatcher = NOTE_NUMBER_TOKEN.matcher(text);
        while (tokenMatcher.find()) {
            int numStart = tokenMatcher.start(2);
            int numEnd = tokenMatcher.end(2);
            if (isInsideAnySpan(numStart, numEnd, ordinalSpans)) {
                continue;
            }

            String rawSign = tokenMatcher.group(1);
            String effectiveSign = rawSign;
            if (rawSign != null && isBinaryOperatorSign(text, tokenMatcher.start(1))) {
                effectiveSign = null;
            }
            String rawNum = tokenMatcher.group(2);
            boolean isPercent = tokenMatcher.group(3) != null;

            double value;
            try {
                value = Double.parseDouble(rawNum.replace(',', '.'));
            } catch (NumberFormatException ex) {
                return false;
            }

            if (isPercent) {
                if (effectiveSign != null) {
                    return false;
                }
                boolean matched = false;
                for (double expected : allowedPercentages) {
                    if (Math.abs(value - Math.round(expected)) <= NOTE_PERCENT_TOLERANCE
                            || Math.abs(value - expected) <= NOTE_PERCENT_TOLERANCE) {
                        matched = true;
                        break;
                    }
                }
                if (!matched && containsApprox(basisNumbers.percentNumbers(), value)) {
                    matched = true;
                }
                if (!matched) {
                    return false;
                }
            } else if (effectiveSign != null) {
                double signedValue = "+".equals(effectiveSign) ? value : -value;
                if (!containsApprox(basisNumbers.signedNumbers(), signedValue)) {
                    return false;
                }
            } else {
                boolean matched = false;
                if (!rawNum.contains(".") && !rawNum.contains(",")) {
                    int intVal = parseNonNegativeInt(rawNum);
                    if (intVal >= 0 && allowedIntegers.contains(intVal)) {
                        matched = true;
                    }
                }
                if (!matched && containsApprox(basisNumbers.unsignedNumbers(), value)) {
                    matched = true;
                }
                if (!matched) {
                    return false;
                }
            }
        }

        return true;
    }

    private static BasisTextNumbers extractBasisTextNumbers(List<SelectedQuestion> selectedQuestions) {
        if (selectedQuestions == null || selectedQuestions.isEmpty()) {
            return new BasisTextNumbers(Set.of(), Set.of(), Set.of(), Set.of());
        }
        Set<String> fractions = new HashSet<>();
        Set<Double> unsignedNumbers = new HashSet<>();
        Set<Double> signedNumbers = new HashSet<>();
        Set<Double> percentNumbers = new HashSet<>();

        List<String> snippets = new ArrayList<>();
        for (SelectedQuestion sq : selectedQuestions) {
            if (sq.renderedText() != null && !sq.renderedText().isBlank()) {
                snippets.add(sq.renderedText());
            }
            snippets.addAll(sq.item().leafNamesVi());
            snippets.addAll(sq.item().leafNamesEn());
        }

        for (String snippet : snippets) {
            if (snippet == null || snippet.isBlank()) {
                continue;
            }
            Matcher fm = NOTE_FRACTION.matcher(snippet);
            while (fm.find()) {
                int num = parseNonNegativeInt(fm.group(1));
                int den = parseNonNegativeInt(fm.group(2));
                if (num >= 0 && den >= 0) {
                    fractions.add(num + "/" + den);
                }
            }
            Matcher nm = NOTE_NUMBER_TOKEN.matcher(snippet);
            while (nm.find()) {
                String rawSign = nm.group(1);
                String rawNum = nm.group(2);
                boolean isPercent = nm.group(3) != null;
                double val;
                try {
                    val = Double.parseDouble(rawNum.replace(',', '.'));
                } catch (NumberFormatException ex) {
                    continue;
                }
                unsignedNumbers.add(val);
                if (isPercent) {
                    percentNumbers.add(val);
                }
                if (rawSign != null && !isBinaryOperatorSign(snippet, nm.start(1))) {
                    signedNumbers.add("+".equals(rawSign) ? val : -val);
                }
            }
        }
        return new BasisTextNumbers(fractions, unsignedNumbers, signedNumbers, percentNumbers);
    }

    private static List<IntSpan> findQuestionOrdinalSpans(String text, int maxOrdinal) {
        if (maxOrdinal <= 0) {
            return List.of();
        }
        List<IntSpan> spans = new ArrayList<>();
        Matcher m = QUESTION_ORDINAL.matcher(text);
        while (m.find()) {
            String segment = text.substring(m.start(), m.end());
            Matcher dm = ORDINAL_DIGITS.matcher(segment);
            while (dm.find()) {
                int val = parseNonNegativeInt(dm.group());
                if (val >= 1 && val <= maxOrdinal) {
                    spans.add(new IntSpan(m.start() + dm.start(), m.start() + dm.end()));
                }
            }
        }
        return spans;
    }

    private static boolean isInsideAnySpan(int start, int end, List<IntSpan> spans) {
        for (IntSpan span : spans) {
            if (start >= span.start() && end <= span.end()) {
                return true;
            }
        }
        return false;
    }

    private static boolean isBinaryOperatorSign(String text, int signIndex) {
        if (signIndex <= 0) {
            return false;
        }
        char prev = text.charAt(signIndex - 1);
        return Character.isLetterOrDigit(prev) || prev == ')' || prev == ']' || prev == '}';
    }

    private static boolean containsApprox(Set<Double> values, double target) {
        for (double v : values) {
            if (Math.abs(v - target) <= 1e-9) {
                return true;
            }
        }
        return false;
    }

    static boolean isValidPracticePlan(
            String text,
            PracticePlanSummary plan,
            List<PhraseMapping> difficultyPhrases) {
        Set<Integer> allowedNumbers = new LinkedHashSet<>();
        if (plan.questionCount() != null) {
            allowedNumbers.add(plan.questionCount());
        }
        if (plan.missingQuestions() != null && plan.missingQuestions() > 0) {
            allowedNumbers.add(plan.missingQuestions());
        }
        if (plan.missingAttempts() != null && plan.missingAttempts() > 0) {
            allowedNumbers.add(plan.missingAttempts());
        }
        if (plan.missingStrands() != null) {
            for (MissingStrandRefSummary ms : plan.missingStrands()) {
                if (ms.missingCount() > 0) {
                    allowedNumbers.add(ms.missingCount());
                }
            }
        }

        Matcher tokenMatcher = NUMBER_TOKEN.matcher(text);
        while (tokenMatcher.find()) {
            String sign = tokenMatcher.group(1);
            String rawNum = tokenMatcher.group(2);
            boolean isPercent = tokenMatcher.group(3) != null;
            if (sign != null || isPercent || rawNum.contains(".") || rawNum.contains(",")) {
                return false;
            }
            int value = parseNonNegativeInt(rawNum);
            if (value < 0 || !allowedNumbers.contains(value)) {
                return false;
            }
        }

        String allowedLevel = plan.levelCode() == null || plan.levelCode().isBlank()
                ? null
                : plan.levelCode().trim().toUpperCase(Locale.ROOT);
        Set<String> mentionedDifficulties = findMentionedCodes(text, difficultyPhrases);
        for (String mentioned : mentionedDifficulties) {
            if (!mentioned.equals(allowedLevel)) {
                return false;
            }
        }

        Set<String> allowedTypes = new HashSet<>();
        if (plan.questionTypes() != null) {
            for (String t : plan.questionTypes()) {
                if (t != null && !t.isBlank()) {
                    allowedTypes.add(t.trim().toUpperCase(Locale.ROOT));
                }
            }
        }
        Set<String> mentionedTypes = findMentionedCodes(text, CommentaryDisplayNames.QUESTION_TYPE_PHRASES);
        for (String mentioned : mentionedTypes) {
            if (!allowedTypes.contains(mentioned)) {
                return false;
            }
        }
        return true;
    }

    static boolean isValidTrendText(String trendText, StabilitySummary stability, TrendSummary trend) {
        Set<Integer> allowedAttempts = new LinkedHashSet<>();
        if (stability != null && stability.attemptCount() > 0) {
            allowedAttempts.add(stability.attemptCount());
        }
        if (trend != null && trend.attemptCount() > 0) {
            allowedAttempts.add(trend.attemptCount());
        }

        Double stdDev = (stability != null && !CommentaryContext.NOT_ENOUGH_CODE.equals(stability.code()))
                ? stability.stdDevPoints()
                : null;
        Double delta = (trend != null && !CommentaryContext.NOT_ENOUGH_CODE.equals(trend.code()))
                ? trend.deltaPoints()
                : null;

        Matcher matcher = NUMBER_TOKEN.matcher(trendText);
        while (matcher.find()) {
            String sign = matcher.group(1);
            String rawNum = matcher.group(2);
            boolean isPercent = matcher.group(3) != null;

            double magnitude;
            try {
                magnitude = Double.parseDouble(rawNum.replace(',', '.'));
            } catch (NumberFormatException ex) {
                return false;
            }

            boolean matched = false;
            if (sign == null && !isPercent && !rawNum.contains(".") && !rawNum.contains(",")) {
                int asInt = parseNonNegativeInt(rawNum);
                if (asInt >= 0 && allowedAttempts.contains(asInt)) {
                    matched = true;
                }
            }
            if (!matched && sign == null && stdDev != null) {
                if (Math.abs(magnitude - stdDev) <= TREND_TOLERANCE) {
                    matched = true;
                }
            }
            if (!matched && delta != null) {
                if (matchesDelta(sign, magnitude, delta)) {
                    matched = true;
                }
            }
            if (!matched) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesDelta(String sign, double magnitude, double delta) {
        if (Math.abs(magnitude - Math.abs(delta)) > TREND_TOLERANCE) {
            return false;
        }
        if (sign == null) {
            return true;
        }
        if ("+".equals(sign)) {
            return delta > 0.0;
        }
        if ("-".equals(sign) || "\u2212".equals(sign)) {
            return delta < 0.0;
        }
        return false;
    }

    private static List<PhraseMapping> buildDifficultyPhrases(List<DifficultyInfo> difficultyStats) {
        if (difficultyStats == null || difficultyStats.isEmpty()) {
            return CommentaryDisplayNames.DIFFICULTY_PHRASES;
        }
        List<PhraseMapping> merged = new ArrayList<>(CommentaryDisplayNames.DIFFICULTY_PHRASES);
        for (DifficultyInfo info : difficultyStats) {
            if (info.levelCode() != null && !info.levelCode().isBlank()
                    && info.displayName() != null && !info.displayName().isBlank()) {
                merged.add(new PhraseMapping(
                        info.levelCode().trim().toUpperCase(Locale.ROOT),
                        info.displayName().trim().toLowerCase(Locale.ROOT)));
            }
        }
        merged.sort(Comparator.comparingInt((PhraseMapping m) -> m.phrase().length()).reversed());
        return merged;
    }

    private static Set<String> findMentionedCodes(String text, List<PhraseMapping> orderedPhrases) {
        Set<String> found = new LinkedHashSet<>();
        String working = text.toLowerCase(Locale.ROOT);
        // Longest-first masking prevents shorter prefixes (e.g. "Vận dụng") from matching inside longer ones ("Vận dụng cao").
        for (PhraseMapping mapping : orderedPhrases) {
            Pattern p = Pattern.compile("(?<![\\p{L}\\d])" + Pattern.quote(mapping.phrase()) + "(?![\\p{L}\\d])");
            Matcher m = p.matcher(working);
            if (m.find()) {
                found.add(mapping.code());
                working = m.replaceAll(mr -> " ".repeat(mr.end() - mr.start()));
            }
        }
        return found;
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
            String sign = tokenMatcher.group(1);
            String rawNum = tokenMatcher.group(2);
            boolean isPercent = tokenMatcher.group(3) != null;
            if (sign != null) {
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
            TargetKind kind = TargetKind.valueOf(kindRaw.trim().toUpperCase(Locale.ROOT));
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
