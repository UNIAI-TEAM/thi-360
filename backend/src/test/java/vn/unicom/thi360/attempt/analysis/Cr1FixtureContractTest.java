package vn.unicom.thi360.attempt.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.application.commentary.CommentaryOutput;
import vn.unicom.thi360.attempt.analysis.api.PracticeAnalysisResponse;
import vn.unicom.thi360.attempt.api.AttemptResultResponse;

class Cr1FixtureContractTest {

    private static final String SCHEMA_REF_PREFIX = "#/components/schemas/";

    private static final Map<String, FixtureTarget> EXPECTED_FIXTURES = buildExpectedFixtures();

    private static ObjectMapper strictMapper;
    private static Path repoRoot;
    private static Path fixturesDir;
    private static JsonNode openApiSchemas;

    private record FixtureTarget(Class<?> javaType, String openApiSchemaName) {}

    private static Map<String, FixtureTarget> buildExpectedFixtures() {
        Map<String, FixtureTarget> map = new LinkedHashMap<>();
        FixtureTarget analysis = new FixtureTarget(PracticeAnalysisResponse.class, "PracticeAnalysisResponse");
        FixtureTarget result = new FixtureTarget(AttemptResultResponse.class, "AttemptResultResponse");
        FixtureTarget commentary = new FixtureTarget(CommentaryOutput.class, "CommentaryOutput");

        map.put("subject-enough.json", analysis);
        map.put("subject-missing-strand.json", analysis);
        map.put("subject-coverage-unknown.json", analysis);
        map.put("exam-missing-subject.json", analysis);
        map.put("exam-enough.json", analysis);
        map.put("no-attempts.json", analysis);
        map.put("legacy-without-cr1-fields.json", analysis);
        map.put("subject-enough-topic-missing.json", analysis);
        map.put("exam-two-subjects-missing.json", analysis);
        map.put("trend-declining-extreme.json", analysis);

        map.put("result-evaluation-full.json", result);
        map.put("result-evaluation-pending.json", result);
        map.put("result-without-evaluation.json", result);

        map.put("commentary-v2.json", commentary);
        map.put("commentary-v1-legacy.json", commentary);
        map.put("commentary-v3-preliminary.json", commentary);
        return Map.copyOf(map);
    }

    @BeforeAll
    static void setUp() throws IOException {
        strictMapper = createStrictMapper();
        repoRoot = resolveRepoRoot();
        fixturesDir = repoRoot.resolve("contracts/fixtures/cr1");
        Path openApiPath = repoRoot.resolve("packages/api-client/openapi.json");
        assertThat(openApiPath).isRegularFile();
        JsonNode openApi = strictMapper.readTree(Files.readString(openApiPath, StandardCharsets.UTF_8));
        openApiSchemas = openApi.path("components").path("schemas");
        assertThat(openApiSchemas.isObject()).isTrue();
    }

    @Test
    void directoryContainsExactSixteenExpectedFixtures() throws IOException {
        assertThat(fixturesDir).isDirectory();
        List<String> actualFiles;
        try (Stream<Path> stream = Files.list(fixturesDir)) {
            actualFiles = stream
                    .filter(Files::isRegularFile)
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();
        }
        assertThat(actualFiles).hasSize(16);
        assertThat(actualFiles).containsExactlyInAnyOrderElementsOf(EXPECTED_FIXTURES.keySet());
    }

    @Test
    void allFifteenFixturesDecodeStrictlyAndMatchOpenApiEnumsAndBounds() throws IOException {
        for (Map.Entry<String, FixtureTarget> entry : EXPECTED_FIXTURES.entrySet()) {
            String fileName = entry.getKey();
            FixtureTarget target = entry.getValue();
            String raw = readFixture(fileName);

            Object decoded = strictMapper.readValue(raw, target.javaType());
            assertThat(decoded).as("decoded %s", fileName).isNotNull();

            JsonNode tree = strictMapper.readTree(raw);
            List<String> violations = validateAgainstOpenApiSchema(tree, target.openApiSchemaName());
            assertThat(violations)
                    .as("OpenAPI schema violations for %s", fileName)
                    .isEmpty();
        }
    }

    @Test
    void fixturesCarryExpectedAcNumbersAndLegacyCompatibility() throws IOException {
        PracticeAnalysisResponse subjectEnough =
                strictMapper.readValue(readFixture("subject-enough.json"), PracticeAnalysisResponse.class);
        assertThat(subjectEnough.topicStats().getFirst().correctCount()).isEqualTo(18);
        assertThat(subjectEnough.topicStats().getFirst().sampleQuestionCount()).isEqualTo(25);
        assertThat(subjectEnough.topicStats().getFirst().level().code()).isEqualTo("FAIR");
        assertThat(subjectEnough.focusItems().getFirst().practicePlan().kind()).isEqualTo("PRACTICE");
        assertThat(subjectEnough.focusItems().getFirst().practicePlan().questionCount()).isEqualTo(10);
        assertThat(subjectEnough.focusItems().getFirst().practicePlan().levelCode()).isEqualTo("TH");
        assertThat(subjectEnough.focusItems().getFirst().practicePlan().questionTypes())
                .containsExactly("SHORT_ANSWER");
        assertThat(subjectEnough.stability().stdDevPoints()).isEqualTo(11.2);
        assertThat(subjectEnough.trend().deltaPoints()).isEqualTo(20.0);

        PracticeAnalysisResponse extreme =
                strictMapper.readValue(readFixture("trend-declining-extreme.json"), PracticeAnalysisResponse.class);
        assertThat(extreme.stability().code()).isEqualTo("ERRATIC");
        assertThat(extreme.stability().stdDevPoints()).isEqualTo(50.0);
        assertThat(extreme.trend().code()).isEqualTo("DECLINING");
        assertThat(extreme.trend().deltaPoints()).isEqualTo(-100.0);

        PracticeAnalysisResponse legacy =
                strictMapper.readValue(readFixture("legacy-without-cr1-fields.json"), PracticeAnalysisResponse.class);
        assertThat(legacy.level()).isNull();
        assertThat(legacy.examLevel()).isNull();
        assertThat(legacy.questionTypeStats()).isNull();
        assertThat(legacy.difficultyStats()).isNull();
        assertThat(legacy.stability()).isNull();
        assertThat(legacy.trend()).isNull();
        assertThat(legacy.practicePlan()).isNull();

        AttemptResultResponse rushB =
                strictMapper.readValue(readFixture("result-evaluation-full.json"), AttemptResultResponse.class);
        assertThat(rushB.evaluation()).isNotNull();
        assertThat(rushB.evaluation().level().code()).isEqualTo("VERY_WEAK");
        assertThat(rushB.evaluation().rate()).isEqualTo(0.06);
        assertThat(rushB.evaluation().correct()).isEqualTo(3);
        assertThat(rushB.evaluation().wrong()).isEqualTo(9);
        assertThat(rushB.evaluation().blank()).isEqualTo(38);

        AttemptResultResponse pending =
                strictMapper.readValue(readFixture("result-evaluation-pending.json"), AttemptResultResponse.class);
        assertThat(pending.evaluation()).isNotNull();
        assertThat(pending.evaluation().level().code()).isEqualTo("FAIR");
        assertThat(pending.evaluation().pendingReview()).isEqualTo(2);

        AttemptResultResponse withoutEval =
                strictMapper.readValue(readFixture("result-without-evaluation.json"), AttemptResultResponse.class);
        assertThat(withoutEval.evaluation()).isNull();

        CommentaryOutput v2 =
                strictMapper.readValue(readFixture("commentary-v2.json"), CommentaryOutput.class);
        assertThat(v2.trend()).isNotBlank();
        assertThat(v2.priorities().getFirst().practicePlan()).isNotBlank();

        CommentaryOutput v1 =
                strictMapper.readValue(readFixture("commentary-v1-legacy.json"), CommentaryOutput.class);
        assertThat(v1.trend()).isNull();
        assertThat(v1.priorities().getFirst().practicePlan()).isNull();

        CommentaryOutput v3 =
                strictMapper.readValue(readFixture("commentary-v3-preliminary.json"), CommentaryOutput.class);
        assertThat(v3.preliminary()).isTrue();
        assertThat(v3.preliminaryNotes()).hasSize(2);
        assertThat(v3.preliminaryNotes().getFirst().group()).isEqualTo("LOWER");
        assertThat(v3.preliminaryNotes().get(1).group()).isEqualTo("HIGHER");
        assertThat(v3.notEnoughData()).isNotNull();
    }

    @Test
    void openApiSchemaAllowsNegativeDeltaPointsAndTypedQuestionTypesItems() {
        JsonNode deltaPoints = openApiSchemas
                .path("PracticeAnalysisTrend")
                .path("properties")
                .path("deltaPoints");
        assertThat(deltaPoints.path("minimum").asDouble()).isLessThanOrEqualTo(-100.0);
        assertThat(deltaPoints.path("maximum").asDouble()).isGreaterThanOrEqualTo(100.0);

        JsonNode questionTypesItems = openApiSchemas
                .path("PracticeAnalysisPracticePlan")
                .path("properties")
                .path("questionTypes")
                .path("items");
        assertThat(questionTypesItems.path("type").asText()).isEqualTo("string");
        assertThat(questionTypesItems.path("enum").isArray()).isTrue();
        assertThat(questionTypesItems.path("enum")).hasSize(7);
    }

    @Test
    void rejectsWrongScalarTypesObjectAsArrayMalformedNestedStructureAndUnknownProperties() throws IOException {
        ObjectNode numberAsString = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) numberAsString.get("stability")).put("stdDevPoints", "11.2");
        assertThatThrownBy(() -> strictMapper.treeToValue(numberAsString, PracticeAnalysisResponse.class))
                .isInstanceOf(IOException.class);
        assertThat(validateAgainstOpenApiSchema(numberAsString, "PracticeAnalysisResponse")).isNotEmpty();

        ObjectNode intAsString = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) intAsString.get("focusItems").get(0).get("practicePlan")).put("questionCount", "10");
        assertThatThrownBy(() -> strictMapper.treeToValue(intAsString, PracticeAnalysisResponse.class))
                .isInstanceOf(IOException.class);
        assertThat(validateAgainstOpenApiSchema(intAsString, "PracticeAnalysisResponse")).isNotEmpty();

        ObjectNode objectAsArray = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        objectAsArray.set("level", strictMapper.createArrayNode());
        assertThatThrownBy(() -> strictMapper.treeToValue(objectAsArray, PracticeAnalysisResponse.class))
                .isInstanceOf(IOException.class);
        assertThat(validateAgainstOpenApiSchema(objectAsArray, "PracticeAnalysisResponse")).isNotEmpty();

        ObjectNode malformedNested = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ArrayNode qtStats = strictMapper.createArrayNode();
        qtStats.add("not-an-object");
        malformedNested.set("questionTypeStats", qtStats);
        assertThatThrownBy(() -> strictMapper.treeToValue(malformedNested, PracticeAnalysisResponse.class))
                .isInstanceOf(IOException.class);
        assertThat(validateAgainstOpenApiSchema(malformedNested, "PracticeAnalysisResponse")).isNotEmpty();

        ObjectNode evalWithWilson = (ObjectNode) strictMapper.readTree(readFixture("result-evaluation-full.json"));
        ((ObjectNode) evalWithWilson.get("evaluation").get("level")).put("wilsonLower", 0.01);
        assertThatThrownBy(() -> strictMapper.treeToValue(evalWithWilson, AttemptResultResponse.class))
                .isInstanceOf(IOException.class);
    }

    @Test
    void rejectsOutOfSchemaEnumValuesAcrossAllCr1Schemas() throws IOException {
        ObjectNode badPlanKind = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badPlanKind.get("focusItems").get(0).get("practicePlan")).put("kind", "SAI");
        assertThat(validateAgainstOpenApiSchema(badPlanKind, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("practicePlan.kind") && msg.contains("SAI"));

        ObjectNode badLevelCode = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badLevelCode.get("level")).put("code", "GREAT");
        assertThat(validateAgainstOpenApiSchema(badLevelCode, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("$.level.code") && msg.contains("GREAT"));

        ObjectNode badStabilityCode = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badStabilityCode.get("stability")).put("code", "WILD");
        assertThat(validateAgainstOpenApiSchema(badStabilityCode, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("$.stability.code") && msg.contains("WILD"));

        ObjectNode badTrendCode = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badTrendCode.get("trend")).put("code", "ROCKET");
        assertThat(validateAgainstOpenApiSchema(badTrendCode, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("$.trend.code") && msg.contains("ROCKET"));

        ObjectNode badDifficultyCode = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badDifficultyCode.get("difficultyStats").get(0)).put("levelCode", "EASY");
        assertThat(validateAgainstOpenApiSchema(badDifficultyCode, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("difficultyStats[0].levelCode") && msg.contains("EASY"));

        ObjectNode badQuestionType = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ((ObjectNode) badQuestionType.get("questionTypeStats").get(0)).put("questionType", "QUESTION_SET");
        assertThat(validateAgainstOpenApiSchema(badQuestionType, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("questionTypeStats[0].questionType") && msg.contains("QUESTION_SET"));

        ObjectNode badPlanQuestionType = (ObjectNode) strictMapper.readTree(readFixture("subject-enough.json"));
        ArrayNode badTypes = strictMapper.createArrayNode().add("QUESTION_SET");
        ((ObjectNode) badPlanQuestionType.get("focusItems").get(0).get("practicePlan")).set("questionTypes", badTypes);
        assertThat(validateAgainstOpenApiSchema(badPlanQuestionType, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("questionTypes[0]") && msg.contains("QUESTION_SET"));

        ObjectNode badMissingReason = (ObjectNode) strictMapper.readTree(readFixture("exam-missing-subject.json"));
        ((ObjectNode) badMissingReason.get("examLevel").get("missingSubjects").get(0)).put("reason", "SKIPPED");
        assertThat(validateAgainstOpenApiSchema(badMissingReason, "PracticeAnalysisResponse"))
                .anyMatch(msg -> msg.contains("missingSubjects[0].reason") && msg.contains("SKIPPED"));

        ObjectNode badEvalLevel = (ObjectNode) strictMapper.readTree(readFixture("result-evaluation-full.json"));
        ((ObjectNode) badEvalLevel.get("evaluation").get("level")).put("code", "GREAT");
        assertThat(validateAgainstOpenApiSchema(badEvalLevel, "AttemptResultResponse"))
                .anyMatch(msg -> msg.contains("$.evaluation.level.code") && msg.contains("GREAT"));
    }

    private static List<String> validateAgainstOpenApiSchema(JsonNode value, String rootSchemaName) {
        JsonNode rootSchema = openApiSchemas.get(rootSchemaName);
        assertThat(rootSchema).as("OpenAPI schema %s must exist", rootSchemaName).isNotNull();
        List<String> violations = new ArrayList<>();
        validateNode(value, rootSchema, "$", violations);
        return violations;
    }

    private static void validateNode(JsonNode value, JsonNode schema, String path, List<String> violations) {
        if (value == null || value.isNull()) {
            return;
        }
        JsonNode resolved = resolveSchema(schema);
        if (resolved == null || !resolved.isObject()) {
            return;
        }

        JsonNode typeNode = resolved.get("type");
        if (typeNode != null && typeNode.isTextual()) {
            String expectedType = typeNode.asText();
            switch (expectedType) {
                case "object" -> {
                    if (!value.isObject()) {
                        violations.add(path + ": expected object, got " + value.getNodeType());
                        return;
                    }
                }
                case "array" -> {
                    if (!value.isArray()) {
                        violations.add(path + ": expected array, got " + value.getNodeType());
                        return;
                    }
                }
                case "string" -> {
                    if (!value.isTextual()) {
                        violations.add(path + ": expected string, got " + value.getNodeType());
                        return;
                    }
                }
                case "boolean" -> {
                    if (!value.isBoolean()) {
                        violations.add(path + ": expected boolean, got " + value.getNodeType());
                        return;
                    }
                }
                case "integer" -> {
                    if (!value.isIntegralNumber()) {
                        violations.add(path + ": expected integer, got " + value.getNodeType());
                        return;
                    }
                }
                case "number" -> {
                    if (!value.isNumber()) {
                        violations.add(path + ": expected number, got " + value.getNodeType());
                        return;
                    }
                }
                default -> {}
            }
        }

        JsonNode enumNode = resolved.get("enum");
        if (enumNode != null && enumNode.isArray()) {
            if (!value.isTextual()) {
                violations.add(path + ": expected enum string, got " + value.getNodeType());
                return;
            }
            Set<String> allowed = new java.util.LinkedHashSet<>();
            for (JsonNode item : enumNode) {
                if (item.isTextual()) {
                    allowed.add(item.asText());
                }
            }
            if (!allowed.contains(value.asText())) {
                violations.add(path + ": value '" + value.asText() + "' not in enum " + allowed);
            }
        }

        if (value.isNumber()) {
            double numeric = value.asDouble();
            JsonNode minNode = resolved.get("minimum");
            if (minNode != null && minNode.isNumber() && numeric < minNode.asDouble()) {
                violations.add(path + ": value " + numeric + " < minimum " + minNode.asDouble());
            }
            JsonNode maxNode = resolved.get("maximum");
            if (maxNode != null && maxNode.isNumber() && numeric > maxNode.asDouble()) {
                violations.add(path + ": value " + numeric + " > maximum " + maxNode.asDouble());
            }
        }

        if (value.isObject()) {
            JsonNode props = resolved.get("properties");
            JsonNode additionalProps = resolved.get("additionalProperties");
            value.properties().forEach(entry -> {
                String fieldName = entry.getKey();
                JsonNode fieldValue = entry.getValue();
                if (props != null && props.has(fieldName)) {
                    validateNode(fieldValue, props.get(fieldName), path + "." + fieldName, violations);
                } else if (additionalProps != null && additionalProps.isObject()) {
                    if (!isBareObjectSchema(additionalProps)) {
                        validateNode(fieldValue, additionalProps, path + "." + fieldName, violations);
                    }
                } else if (props != null && props.isObject() && additionalProps == null) {
                    violations.add(path + "." + fieldName + ": unknown property not in schema");
                }
            });
        } else if (value.isArray()) {
            JsonNode itemsSchema = resolved.get("items");
            if (itemsSchema != null) {
                for (int i = 0; i < value.size(); i++) {
                    validateNode(value.get(i), itemsSchema, path + "[" + i + "]", violations);
                }
            }
        }
    }

    private static boolean isBareObjectSchema(JsonNode schema) {
        return schema.isObject() && schema.size() == 1 && "object".equals(schema.path("type").asText());
    }

    private static JsonNode resolveSchema(JsonNode schema) {
        JsonNode current = schema;
        int depth = 0;
        while (current != null && current.isObject() && current.has("$ref") && depth < 10) {
            String ref = current.path("$ref").asText();
            if (!ref.startsWith(SCHEMA_REF_PREFIX)) {
                break;
            }
            current = openApiSchemas.get(ref.substring(SCHEMA_REF_PREFIX.length()));
            depth++;
        }
        return current;
    }

    private static String readFixture(String fileName) throws IOException {
        return Files.readString(fixturesDir.resolve(fileName), StandardCharsets.UTF_8);
    }

    private static ObjectMapper createStrictMapper() {
        JsonMapper mapper = JsonMapper.builder()
                .findAndAddModules()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .build();
        for (LogicalType type : List.of(LogicalType.Integer, LogicalType.Float, LogicalType.Boolean)) {
            mapper.coercionConfigFor(type)
                    .setCoercion(CoercionInputShape.String, CoercionAction.Fail)
                    .setCoercion(CoercionInputShape.EmptyString, CoercionAction.Fail);
        }
        return mapper;
    }

    private static Path resolveRepoRoot() {
        Path current = Path.of("").toAbsolutePath().normalize();
        while (current != null) {
            if (Files.isRegularFile(current.resolve("packages/api-client/openapi.json"))
                    && Files.isDirectory(current.resolve("contracts"))) {
                return current;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate repository root from " + Path.of("").toAbsolutePath());
    }
}
