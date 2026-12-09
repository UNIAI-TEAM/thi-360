package vn.unicom.thi360.ai.application.explanation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.ExpectedPart;
import vn.unicom.thi360.ai.application.explanation.ExplanationContext.PartStatus;
import vn.unicom.thi360.ai.application.explanation.ExplanationOutput.ContentConflict;
import vn.unicom.thi360.ai.application.explanation.ExplanationOutput.PartExplanation;
import vn.unicom.thi360.ai.application.task.TaskSpec.ParseResult;
import vn.unicom.thi360.ai.domain.ContentGuard;
import vn.unicom.thi360.attempt.spi.ExplanationSourcePort.Outcome;

public final class ExplanationSchemaValidator {

    private static final Set<String> ALLOWED_TOP_KEYS = Set.of(
            "outcome",
            "whyCorrect",
            "whyChosenWrong",
            "parts",
            "basis",
            "howToStart",
            "howToSolve",
            "contentConflict");
    private static final Set<String> ALLOWED_PART_KEYS = Set.of("label", "status", "note");
    private static final Set<String> ALLOWED_CONFLICT_KEYS = Set.of("present", "description");

    private final ObjectMapper objectMapper;

    public ExplanationSchemaValidator(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper);
    }

    public ParseResult<ExplanationOutput> parse(ExplanationContext context, String rawText) {
        Objects.requireNonNull(context, "context must not be null");
        if (rawText == null || rawText.isBlank()) {
            return new ParseResult.Invalid<>("blank output");
        }
        String unwrapped = stripCodeFence(rawText.trim());
        JsonNode root;
        try {
            root = objectMapper.readTree(unwrapped);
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

        Outcome expectedOutcome = context.outcome();
        if (expectedOutcome == null || expectedOutcome == Outcome.PENDING_REVIEW) {
            return new ParseResult.Invalid<>("context outcome is not explainable");
        }
        String rawOutcome = readOptionalString(root, "outcome");
        if (rawOutcome == null) {
            return new ParseResult.Invalid<>("missing outcome");
        }
        Outcome parsedOutcome;
        try {
            parsedOutcome = Outcome.valueOf(rawOutcome.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return new ParseResult.Invalid<>("invalid outcome: " + rawOutcome);
        }
        if (parsedOutcome != expectedOutcome) {
            return new ParseResult.Invalid<>("outcome mismatch: expected " + expectedOutcome + ", got " + parsedOutcome);
        }

        String whyCorrect = readOptionalNonBlankString(root, "whyCorrect");
        if (hasInvalidStringField(root, "whyCorrect")) {
            return new ParseResult.Invalid<>("whyCorrect must be string");
        }
        String whyChosenWrong = readOptionalNonBlankString(root, "whyChosenWrong");
        if (hasInvalidStringField(root, "whyChosenWrong")) {
            return new ParseResult.Invalid<>("whyChosenWrong must be string");
        }
        String basis = readOptionalNonBlankString(root, "basis");
        if (hasInvalidStringField(root, "basis")) {
            return new ParseResult.Invalid<>("basis must be string");
        }
        String howToStart = readOptionalNonBlankString(root, "howToStart");
        if (hasInvalidStringField(root, "howToStart")) {
            return new ParseResult.Invalid<>("howToStart must be string");
        }
        String howToSolve = readOptionalNonBlankString(root, "howToSolve");
        if (hasInvalidStringField(root, "howToSolve")) {
            return new ParseResult.Invalid<>("howToSolve must be string");
        }

        switch (expectedOutcome) {
            case WRONG -> {
                if (whyCorrect == null) {
                    return new ParseResult.Invalid<>("WRONG requires whyCorrect");
                }
                if (whyChosenWrong == null) {
                    return new ParseResult.Invalid<>("WRONG requires whyChosenWrong");
                }
            }
            case CORRECT -> {
                if (basis == null) {
                    return new ParseResult.Invalid<>("CORRECT requires basis");
                }
                if (whyChosenWrong != null) {
                    return new ParseResult.Invalid<>("CORRECT must not contain whyChosenWrong");
                }
            }
            case BLANK -> {
                if (howToStart == null) {
                    return new ParseResult.Invalid<>("BLANK requires howToStart");
                }
                if (howToSolve == null) {
                    return new ParseResult.Invalid<>("BLANK requires howToSolve");
                }
                if (whyChosenWrong != null) {
                    return new ParseResult.Invalid<>("BLANK must not contain whyChosenWrong");
                }
            }
            case PARTIAL -> {
                if (!root.has("parts") || !root.get("parts").isArray() || root.get("parts").isEmpty()) {
                    return new ParseResult.Invalid<>("PARTIAL requires non-empty parts");
                }
            }
            case PENDING_REVIEW -> {
                return new ParseResult.Invalid<>("PENDING_REVIEW is not explainable");
            }
        }

        List<ExpectedPart> expectedParts = context.expectedParts();
        List<PartExplanation> parsedParts = List.of();
        JsonNode partsNode = root.get("parts");
        if (partsNode != null && !partsNode.isNull()) {
            if (!partsNode.isArray()) {
                return new ParseResult.Invalid<>("parts must be array");
            }
            if (!partsNode.isEmpty()) {
                if (expectedParts.isEmpty()) {
                    return new ParseResult.Invalid<>("parts not allowed for single-part item");
                }
                ParseResult<List<PartExplanation>> partsResult = parseAndValidateParts(partsNode, expectedParts);
                if (partsResult instanceof ParseResult.Invalid<List<PartExplanation>> invalid) {
                    return new ParseResult.Invalid<>(invalid.reason());
                }
                parsedParts = ((ParseResult.Valid<List<PartExplanation>>) partsResult).output();
            } else if (expectedOutcome == Outcome.PARTIAL) {
                return new ParseResult.Invalid<>("PARTIAL requires non-empty parts");
            }
        } else if (expectedOutcome == Outcome.PARTIAL) {
            return new ParseResult.Invalid<>("PARTIAL requires parts");
        }

        JsonNode conflictNode = root.get("contentConflict");
        if (conflictNode == null || !conflictNode.isObject()) {
            return new ParseResult.Invalid<>("missing contentConflict object");
        }
        for (Iterator<String> it = conflictNode.fieldNames(); it.hasNext(); ) {
            String field = it.next();
            if (!ALLOWED_CONFLICT_KEYS.contains(field)) {
                return new ParseResult.Invalid<>("unexpected contentConflict field: " + field);
            }
        }
        JsonNode presentNode = conflictNode.get("present");
        if (presentNode == null || !presentNode.isBoolean()) {
            return new ParseResult.Invalid<>("contentConflict.present must be boolean");
        }
        boolean present = presentNode.asBoolean();
        if (hasInvalidStringField(conflictNode, "description")) {
            return new ParseResult.Invalid<>("contentConflict.description must be string");
        }
        String conflictDescription = readOptionalNonBlankString(conflictNode, "description");
        if (present && conflictDescription == null) {
            return new ParseResult.Invalid<>("contentConflict.description is required when present is true");
        }
        ContentConflict contentConflict = new ContentConflict(present, present ? conflictDescription : null);

        ExplanationOutput output = new ExplanationOutput(
                parsedOutcome,
                whyCorrect,
                whyChosenWrong,
                parsedParts,
                basis,
                howToStart,
                howToSolve,
                contentConflict);

        if (!ContentGuard.isSafeContent(output.toContentMap())) {
            return new ParseResult.Invalid<>("unsafe html or url in explanation content");
        }
        return new ParseResult.Valid<>(output);
    }

    private static ParseResult<List<PartExplanation>> parseAndValidateParts(
            JsonNode partsNode, List<ExpectedPart> expectedParts) {
        Map<String, PartStatus> expectedByLabel = new LinkedHashMap<>();
        for (ExpectedPart expected : expectedParts) {
            expectedByLabel.put(expected.label(), expected.status());
        }
        Map<String, PartExplanation> seen = new LinkedHashMap<>();
        for (JsonNode entry : partsNode) {
            if (entry == null || !entry.isObject()) {
                return new ParseResult.Invalid<>("part entry must be object");
            }
            for (Iterator<String> it = entry.fieldNames(); it.hasNext(); ) {
                String field = it.next();
                if (!ALLOWED_PART_KEYS.contains(field)) {
                    return new ParseResult.Invalid<>("unexpected part field: " + field);
                }
            }
            String label = readOptionalNonBlankString(entry, "label");
            String statusRaw = readOptionalNonBlankString(entry, "status");
            String note = readOptionalNonBlankString(entry, "note");
            if (label == null || statusRaw == null || note == null) {
                return new ParseResult.Invalid<>("part requires non-blank label, status, and note");
            }
            PartStatus status;
            try {
                status = PartStatus.valueOf(statusRaw.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                return new ParseResult.Invalid<>("invalid part status: " + statusRaw);
            }
            PartStatus expectedStatus = expectedByLabel.get(label);
            if (expectedStatus == null) {
                return new ParseResult.Invalid<>("unknown part label: " + label);
            }
            if (expectedStatus != status) {
                return new ParseResult.Invalid<>(
                        "part status mismatch for " + label + ": expected " + expectedStatus + ", got " + status);
            }
            if (seen.put(label, new PartExplanation(label, status, note)) != null) {
                return new ParseResult.Invalid<>("duplicate part label: " + label);
            }
        }
        if (seen.size() != expectedByLabel.size()) {
            return new ParseResult.Invalid<>("parts missing expected labels");
        }
        List<PartExplanation> ordered = new ArrayList<>(expectedParts.size());
        for (ExpectedPart expected : expectedParts) {
            ordered.add(seen.get(expected.label()));
        }
        return new ParseResult.Valid<>(ordered);
    }

    private static boolean hasInvalidStringField(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        return node != null && !node.isNull() && !node.isTextual();
    }

    private static String readOptionalString(JsonNode parent, String field) {
        JsonNode node = parent.get(field);
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        return node.asText();
    }

    private static String readOptionalNonBlankString(JsonNode parent, String field) {
        String value = readOptionalString(parent, field);
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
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
