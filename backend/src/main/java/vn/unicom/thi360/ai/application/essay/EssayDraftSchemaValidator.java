package vn.unicom.thi360.ai.application.essay;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ContentGuard;
import vn.unicom.thi360.attempt.spi.DraftConfidence;
import vn.unicom.thi360.attempt.spi.DraftCriterion;
import vn.unicom.thi360.attempt.spi.EssayDraftSource;
import vn.unicom.thi360.attempt.spi.SourceCriterion;

public final class EssayDraftSchemaValidator {

    public static final int MAX_REASON_LENGTH = 500;
    public static final int MAX_SUMMARY_LENGTH = 1000;

    private static final Set<String> ALLOWED_TOP_KEYS = Set.of("criteria", "points", "summary", "confidence");
    private static final Set<String> ALLOWED_CRITERION_KEYS = Set.of("id", "points", "reason");

    private final ObjectReader jsonReader;

    public EssayDraftSchemaValidator(ObjectMapper objectMapper) {
        this.jsonReader = Objects.requireNonNull(objectMapper)
                .reader(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    }

    public ParseResult<EssayDraftOutput> parse(EssayDraftSource source, String rawText) {
        Objects.requireNonNull(source, "source must not be null");
        if (rawText == null || rawText.isBlank()) {
            return new ParseResult.Invalid<>("blank output");
        }
        String unwrapped = stripCodeFence(rawText.trim());
        JsonNode root;
        try {
            root = jsonReader.readTree(unwrapped);
        } catch (Exception ex) {
            return new ParseResult.Invalid<>("invalid json");
        }
        if (root == null || !root.isObject()) {
            return new ParseResult.Invalid<>("root must be json object");
        }
        for (Iterator<String> it = root.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            if (!ALLOWED_TOP_KEYS.contains(field)) {
                return new ParseResult.Invalid<>("unexpected field: " + field);
            }
        }

        BigDecimal unit = source.unit();
        BigDecimal pointsMax = source.pointsMax();
        BigDecimal points = readDecimal(root.get("points"));
        if (points == null) {
            return new ParseResult.Invalid<>("points must be a number");
        }
        if (points.signum() < 0 || points.compareTo(pointsMax) > 0) {
            return new ParseResult.Invalid<>("points out of range: " + points);
        }
        if (!isMultipleOf(points, unit)) {
            return new ParseResult.Invalid<>("points not a multiple of unit " + unit + ": " + points);
        }

        String summary = readRequiredText(root, "summary", MAX_SUMMARY_LENGTH);
        if (summary == null) {
            return new ParseResult.Invalid<>("summary missing, blank, or exceeds " + MAX_SUMMARY_LENGTH + " chars");
        }

        String rawConfidence = readRequiredText(root, "confidence", 16);
        if (rawConfidence == null) {
            return new ParseResult.Invalid<>("missing confidence");
        }
        DraftConfidence confidence;
        try {
            confidence = DraftConfidence.valueOf(rawConfidence.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return new ParseResult.Invalid<>("invalid confidence: " + rawConfidence);
        }

        ParseResult<List<DraftCriterion>> criteriaResult = parseCriteria(root.get("criteria"), source, points);
        if (criteriaResult instanceof ParseResult.Invalid<List<DraftCriterion>> invalid) {
            return new ParseResult.Invalid<>(invalid.reason());
        }
        List<DraftCriterion> criteria = ((ParseResult.Valid<List<DraftCriterion>>) criteriaResult).output();

        EssayDraftOutput output = new EssayDraftOutput(criteria, normalizeDecimal(points), summary, confidence);
        if (!ContentGuard.isSafeContent(output.toContentMap())) {
            return new ParseResult.Invalid<>("unsafe html or url in essay draft content");
        }
        return new ParseResult.Valid<>(output);
    }

    private ParseResult<List<DraftCriterion>> parseCriteria(
            JsonNode criteriaNode, EssayDraftSource source, BigDecimal totalPoints) {
        List<SourceCriterion> expectedCriteria = source.criteria();
        if (expectedCriteria.isEmpty()) {
            if (criteriaNode == null || criteriaNode.isNull()) {
                return new ParseResult.Valid<>(List.of());
            }
            if (!criteriaNode.isArray() || !criteriaNode.isEmpty()) {
                return new ParseResult.Invalid<>("criteria must be empty when question has no rubric");
            }
            return new ParseResult.Valid<>(List.of());
        }

        if (criteriaNode == null || !criteriaNode.isArray()) {
            return new ParseResult.Invalid<>("criteria array is required");
        }

        Map<String, SourceCriterion> expectedById = new LinkedHashMap<>(expectedCriteria.size());
        for (SourceCriterion expected : expectedCriteria) {
            expectedById.put(expected.id(), expected);
        }

        BigDecimal unit = source.unit();
        Map<String, DraftCriterion> seen = new LinkedHashMap<>(expectedCriteria.size());
        BigDecimal sum = BigDecimal.ZERO;
        for (JsonNode entry : criteriaNode) {
            if (entry == null || !entry.isObject()) {
                return new ParseResult.Invalid<>("criterion entry must be object");
            }
            for (Iterator<String> it = entry.fieldNames(); it.hasNext(); ) {
                String field = it.next();
                if (!ALLOWED_CRITERION_KEYS.contains(field)) {
                    return new ParseResult.Invalid<>("unexpected criterion field: " + field);
                }
            }
            String id = readRequiredText(entry, "id", 128);
            if (id == null) {
                return new ParseResult.Invalid<>("criterion id is required");
            }
            SourceCriterion expected = expectedById.get(id);
            if (expected == null) {
                return new ParseResult.Invalid<>("unknown criterion id: " + id);
            }
            if (seen.containsKey(id)) {
                return new ParseResult.Invalid<>("duplicate criterion id: " + id);
            }
            BigDecimal score = readDecimal(entry.get("points"));
            if (score == null) {
                return new ParseResult.Invalid<>("criterion points must be a number for " + id);
            }
            if (score.signum() < 0 || score.compareTo(expected.max()) > 0) {
                return new ParseResult.Invalid<>(
                        "criterion points out of range for " + id + ": " + score + " (max " + expected.max() + ")");
            }
            if (!isMultipleOf(score, unit)) {
                return new ParseResult.Invalid<>(
                        "criterion points not a multiple of unit " + unit + " for " + id + ": " + score);
            }
            String reason = readRequiredText(entry, "reason", MAX_REASON_LENGTH);
            if (reason == null) {
                return new ParseResult.Invalid<>(
                        "criterion reason missing, blank, or exceeds " + MAX_REASON_LENGTH + " chars for " + id);
            }
            seen.put(id, new DraftCriterion(id, normalizeDecimal(score), reason));
            sum = sum.add(score);
        }

        if (seen.size() != expectedById.size()) {
            return new ParseResult.Invalid<>("criteria missing expected ids");
        }
        if (sum.compareTo(totalPoints) != 0) {
            return new ParseResult.Invalid<>(
                    "criteria sum " + sum + " does not match points " + totalPoints);
        }

        List<DraftCriterion> ordered = new ArrayList<>(expectedCriteria.size());
        for (SourceCriterion expected : expectedCriteria) {
            ordered.add(seen.get(expected.id()));
        }
        return new ParseResult.Valid<>(ordered);
    }

    private static BigDecimal readDecimal(JsonNode node) {
        if (node == null || !node.isNumber()) {
            return null;
        }
        return node.decimalValue();
    }

    private static String readRequiredText(JsonNode parent, String field, int maxLength) {
        JsonNode node = parent.get(field);
        if (node == null || !node.isTextual()) {
            return null;
        }
        String trimmed = node.asText().trim();
        if (trimmed.isEmpty() || trimmed.length() > maxLength) {
            return null;
        }
        return trimmed;
    }

    private static boolean isMultipleOf(BigDecimal value, BigDecimal unit) {
        return value.remainder(unit).signum() == 0;
    }

    private static BigDecimal normalizeDecimal(BigDecimal value) {
        if (value.signum() == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }

    private static String stripCodeFence(String text) {
        if (!text.startsWith("```")) {
            return text;
        }
        int firstNewline = text.indexOf('\n');
        int lastFence = text.lastIndexOf("```");
        if (firstNewline > 0 && lastFence > firstNewline) {
            return text.substring(firstNewline + 1, lastFence).trim();
        }
        return text;
    }
}
