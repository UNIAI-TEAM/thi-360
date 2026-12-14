package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.ExamScoringStore;
import vn.unicom.thi360.exam.domain.scoring.ScoringCatalog;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

@Transactional
class ExamTemplateTotalsIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private ExamScoringStore scoringStore;

    @Test
    void everyStoredTemplateMatchesItsFixture() throws Exception {
        JsonNode expected;
        try (var input = getClass().getResourceAsStream("/templates/expected-totals.json")) {
            assertThat(input).isNotNull();
            expected = mapper.readTree(input);
        }
        Set<String> expectedCodes = new HashSet<>();
        expected.fieldNames().forEachRemaining(expectedCodes::add);
        var rows = jdbc.queryForList("""
                select code, kind_code, scope, part_code, subject_code, build_mode, is_default,
                       timing, duration_minutes, structure::text as document from exam.exam_template
                where build_mode = 'STANDARD'
                """);
        assertThat(rows).extracting(row -> row.get("code")).containsExactlyInAnyOrderElementsOf(expectedCodes);
        for (var row : rows) {
            String code = (String) row.get("code");
            JsonNode fixture = expected.path(code);
            assertThat(row.get("kind_code")).as(code).isEqualTo(fixture.path("examKind").asText());
            assertThat(row.get("scope")).as(code).isEqualTo(fixture.path("scope").asText());
            assertThat(row.get("part_code")).as(code).isEqualTo(fixture.path("partCode").asText(null));
            assertThat(row.get("subject_code")).as(code).isEqualTo(fixture.path("subjectCode").asText(null));
            assertThat(row.get("build_mode")).as(code).isEqualTo(fixture.path("buildMode").asText());
            assertThat(row.get("is_default")).as(code).isEqualTo(fixture.path("isDefault").asBoolean());
            JsonNode parts = mapper.readTree((String) row.get("document")).path("parts");
            for (JsonNode part : parts) {
                var single = mapper.createArrayNode().add(part);
                for (Totals path : pathTotals(single, (String) row.get("kind_code"))) {
                    if (path.questions() == 0) continue;
                    if (part.hasNonNull("questionCount")) {
                        assertThat(path.questions()).as("%s part declared count", code)
                                .isEqualTo(part.path("questionCount").asInt());
                    }
                    if (part.hasNonNull("questionCountRequired")) {
                        assertThat(path.questions()).as("%s part required count", code)
                                .isEqualTo(part.path("questionCountRequired").asInt());
                    }
                    if (part.hasNonNull("maxPoints") && path.points() != null) {
                        assertThat(path.points()).as("%s part points", code)
                                .isEqualByComparingTo(part.path("maxPoints").decimalValue());
                    }
                }
            }
            Integer minutes = null;
            for (JsonNode part : parts) {
                if (part.hasNonNull("durationMinutes")) {
                    minutes = (minutes == null ? 0 : minutes) + part.path("durationMinutes").asInt();
                }
            }
            if (fixture.hasNonNull("questions") || fixture.hasNonNull("maxPoints")) {
                List<Totals> paths = pathTotals(parts, (String) row.get("kind_code"));
                assertThat(paths).as("%s paths", code).isNotEmpty();
                for (Totals path : paths) {
                    if (fixture.hasNonNull("questions")) {
                        assertThat(path.questions()).as("%s path questions", code)
                                .isEqualTo(fixture.path("questions").asInt());
                    }
                    if (fixture.hasNonNull("maxPoints")) {
                        assertThat(path.points()).as("%s path points", code).isNotNull();
                        assertThat(path.points()).as("%s path points", code)
                                .isEqualByComparingTo(fixture.path("maxPoints").decimalValue());
                    }
                }
            }
            Integer duration = "SHARED".equals(row.get("timing")) ? (Integer) row.get("duration_minutes") : minutes;
            Integer expectedDuration = fixture.hasNonNull("durationMinutes") ? fixture.path("durationMinutes").asInt() : null;
            assertThat(duration).as("%s duration", code).isEqualTo(expectedDuration);
        }
    }

    @Test
    void thptqgSplitSubjectsUseRequiredPartsAndTrueFalseScoring() throws Exception {
        Map<String, List<Integer>> counts = Map.ofEntries(
                Map.entry("MATH", List.of(12, 4, 6)),
                Map.entry("PHYSICS", List.of(18, 4, 6)), Map.entry("CHEMISTRY", List.of(18, 4, 6)),
                Map.entry("BIOLOGY", List.of(18, 4, 6)), Map.entry("GEOGRAPHY", List.of(18, 4, 6)),
                Map.entry("HISTORY", List.of(24, 4)), Map.entry("ECON_LAW", List.of(24, 4)),
                Map.entry("TECH_INDUSTRY", List.of(24, 4)), Map.entry("TECH_AGRICULTURE", List.of(24, 4)));
        for (var entry : counts.entrySet()) {
            String code = "THPTQG_" + entry.getKey() + "_2025";
            var row = jdbc.queryForMap("SELECT timing, duration_minutes, structure::text AS doc FROM exam.exam_template WHERE code=?", code);
            assertThat(row.get("timing")).as(code).isEqualTo("SHARED");
            assertThat(row.get("duration_minutes")).as(code).isEqualTo(entry.getKey().equals("MATH") ? 90 : 50);
            JsonNode parts = mapper.readTree((String) row.get("doc")).path("parts");
            assertThat(parts.size()).as(code).isEqualTo(entry.getValue().size());
            for (int i = 0; i < parts.size(); i++) {
                assertThat(parts.get(i).path("questionCount").asInt()).as(code).isEqualTo(entry.getValue().get(i));
                String expectedPoints = i == 1 ? "4" : i == 0
                        ? entry.getValue().get(0) == 12 ? "3" : entry.getValue().get(0) == 18 ? "4.5" : "6"
                        : entry.getKey().equals("MATH") ? "3" : "1.5";
                assertThat(parts.get(i).path("maxPoints").decimalValue()).as(code)
                        .isEqualByComparingTo(expectedPoints);
                // Every part is answered in full and shares the subject clock.
                assertThat(parts.get(i).path("participation").path("mode").asText()).as(code).isEqualTo("ALL");
                assertThat(parts.get(i).path("questionCountOnPaper").asInt()).as(code).isEqualTo(entry.getValue().get(i));
                assertThat(parts.get(i).path("questionCountRequired").asInt()).as(code).isEqualTo(entry.getValue().get(i));
                assertThat(parts.get(i).hasNonNull("durationMinutes")).as("%s part %d duration", code, i).isFalse();
            }
            JsonNode tf = parts.get(1).path("sections").get(0).path("blocks").get(0);
            assertThat(tf.path("itemShape").path("statements").asInt()).as(code).isEqualTo(4);
            assertThat(tf.path("expectedScoring").path("trueFalseMethod").asText()).as(code).isEqualTo("COUNT_TABLE");
            assertThat(tf.path("expectedScoring").path("trueFalseTable").toString()).as(code)
                    .isEqualTo("[0.1,0.25,0.5,1]");
        }
    }

    @Test
    void thptqgLiteratureHasNoDefaultRowConditions() throws Exception {
        var row = jdbc.queryForMap("SELECT structure::text AS doc FROM exam.exam_template WHERE code='THPTQG_LITERATURE_2025'");
        JsonNode reading = mapper.readTree((String) row.get("doc")).path("parts").get(0)
                .path("sections").get(0).path("blocks").get(0);
        // UNI-1759: row-list templates carry no default row-level matrix or tag conditions.
        // UNI-3111 (BA 1797): ESSAY is no longer allowed as a QUESTION_SET child; Reading uses standalone ESSAY rows.
        assertThat(reading.path("matrix").isMissingNode() || reading.path("matrix").isNull()).isTrue();
        assertThat(reading.path("tagCodes")).isEmpty();
        assertThat(reading.path("questionType").asText()).isEqualTo("ESSAY");
        assertThat(reading.path("questionCount").asInt()).isEqualTo(5);
        assertThat(reading.path("setCount").isNull() || reading.path("setCount").isMissingNode()).isTrue();
        assertThat(reading.path("childAnswerType").isNull() || reading.path("childAnswerType").isMissingNode()).isTrue();
    }

    @Test
    void vactFullContainsFiveSectionsAndReferenceDistributions() throws Exception {
        var row = jdbc.queryForMap("SELECT timing, duration_minutes, max_score, structure::text AS doc FROM exam.exam_template WHERE code='VACT_FULL'");
        assertThat(row.get("timing")).isEqualTo("SHARED");
        assertThat(row.get("duration_minutes")).isEqualTo(150);
        assertThat((BigDecimal) row.get("max_score")).isEqualByComparingTo("1200");
        JsonNode parts = mapper.readTree((String) row.get("doc")).path("parts");
        assertThat(parts.size()).isEqualTo(3);
        assertThat(parts.get(0).path("questionCount").asInt()).isEqualTo(60);
        assertThat(parts.get(1).path("questionCount").asInt()).isEqualTo(30);
        assertThat(parts.get(2).path("questionCount").asInt()).isEqualTo(30);
        List<JsonNode> sections = new ArrayList<>();
        for (JsonNode part : parts) part.path("sections").forEach(sections::add);
        assertThat(sections).hasSize(5);
        assertThat(sections.stream().map(s -> s.path("questionCount").asInt()).toList())
                .containsExactly(30, 30, 30, 12, 18);
        assertThat(sections.stream().map(s -> s.path("subjectCode").asText()).toList())
                .containsExactly("VIETNAMESE", "ANH", "TOAN", "SCIENTIFIC_THINKING", "SCIENTIFIC_THINKING");
        JsonNode vietnamese = sections.get(0);
        assertThat(vietnamese.path("topicQuotas").size()).isEqualTo(8);
        for (JsonNode quota : vietnamese.path("topicQuotas")) {
            assertThat(quota.path("enforcement").asText()).isEqualTo("REFERENCE");
            assertThat(quota.path("nodeIds").isEmpty()).isTrue();
        }
        int[] quotaCounts = {5, 2, 1, 7, 4, 3, 5, 3};
        String[] quotaLevels = {"NB", "TH", "NB", "TH", "VD", "TH", "TH", "VD"};
        for (int i = 0; i < quotaCounts.length; i++) {
            JsonNode quota = vietnamese.path("topicQuotas").get(i);
            assertThat(quota.path("count").asInt()).isEqualTo(quotaCounts[i]);
            assertThat(quota.path("difficultyCodes").get(0).asText()).isEqualTo(quotaLevels[i]);
        }
        // uniworkos 1766: V-ACT English moved its reference difficulty matrix to section level (no grade row) and dropped
        // default row matrix/tags so it opens in the matrix form like the other V-ACT subjects.
        JsonNode english = sections.get(1);
        JsonNode englishBlocks = english.path("blocks");
        assertThat(englishBlocks.size()).isEqualTo(5);
        for (JsonNode block : englishBlocks) {
            assertThat(block.path("matrix").isMissingNode() || block.path("matrix").isNull()).isTrue();
            assertThat(block.path("tagCodes")).isEmpty();
        }
        assertThat(english.path("matrix").path("byGrade")).isEmpty();
        assertMatrix(english.path("matrix").path("byDifficulty"), List.of("NB", "TH", "VD"), List.of(6, 16, 8));
        for (int i : new int[]{0, 1, 2, 3, 4}) {
            JsonNode matrix = sections.get(i).path("matrix");
            assertThat(matrix.path("difficultyEnforcement").asText()).as("section %d", i).isEqualTo("REFERENCE");
            assertThat(matrix.path("unit").asText()).as("section %d", i).isEqualTo("COUNT");
        }
        assertThat(sections.get(2).path("matrix").path("gradeEnforcement").asText()).isEqualTo("REFERENCE");
        assertMatrix(vietnamese.path("matrix").path("byDifficulty"), List.of("NB", "TH", "VD"), List.of(6, 17, 7));
        assertMatrix(sections.get(2).path("matrix").path("byGrade"), List.of("G10", "G11", "G12", "GRADE_MIXED"), List.of(12, 9, 8, 1));
        assertMatrix(sections.get(2).path("matrix").path("byDifficulty"), List.of("NB", "TH", "VD"), List.of(4, 10, 16));
        assertMatrix(sections.get(3).path("matrix").path("byDifficulty"), List.of("NB", "TH", "VD"), List.of(1, 4, 7));
        assertMatrix(sections.get(4).path("matrix").path("byDifficulty"), List.of("NB", "TH", "VD"), List.of(4, 9, 5));
    }

    @Test
    void bcaEnglishTemplatesUseSectionMatrixWithoutDefaultRowConditions() throws Exception {
        // uniworkos 1729: BCA English keeps its reference difficulty matrix at section level (no grade row)
        // and drops default row matrix/tags so it opens in the matrix form like the other BCA subjects.
        Set<String> checked = new HashSet<>();
        for (var row : jdbc.queryForList("""
                select code, structure::text as doc from exam.exam_template
                where kind_code = 'BCA' and build_mode = 'STANDARD'
                """)) {
            String code = (String) row.get("code");
            for (JsonNode part : mapper.readTree((String) row.get("doc")).path("parts")) {
                for (JsonNode section : part.path("sections")) {
                    if (!"ANH".equals(section.path("subjectCode").asText())) continue;
                    checked.add(code);
                    assertThat(section.path("questionCount").asInt()).as(code).isEqualTo(20);
                    JsonNode blocks = section.path("blocks");
                    assertThat(blocks.size()).as(code).isEqualTo(5);
                    for (JsonNode block : blocks) {
                        assertThat(block.path("matrix").isMissingNode() || block.path("matrix").isNull()).as(code).isTrue();
                        assertThat(block.path("tagCodes")).as(code).isEmpty();
                        assertThat(block.path("requiredPointsPerQuestion").decimalValue()).as(code)
                                .isEqualByComparingTo("0.75");
                    }
                    JsonNode matrix = section.path("matrix");
                    assertThat(matrix.path("unit").asText()).as(code).isEqualTo("COUNT");
                    assertThat(matrix.path("gradeEnforcement").asText()).as(code).isEqualTo("REFERENCE");
                    assertThat(matrix.path("difficultyEnforcement").asText()).as(code).isEqualTo("REFERENCE");
                    assertThat(matrix.path("byGrade")).as(code).isEmpty();
                    assertMatrix(matrix.path("byDifficulty"), List.of("NB", "TH", "VD", "VDC"), List.of(3, 9, 8, 0));
                }
            }
        }
        assertThat(checked).containsExactlyInAnyOrder("BCA_FULL", "BCA_PART_TN_BAT_BUOC", "BCA_SUBJECT_ANH");
    }

    @Test
    void hsaScienceChoicesUseFixedSeventeenQuestionMatrices() throws Exception {
        Map<String, List<Integer>> grades = Map.of(
                "LY", List.of(5, 6, 6), "HOA", List.of(2, 8, 7), "SINH", List.of(3, 5, 9),
                "SU", List.of(2, 5, 10), "DIA", List.of(2, 4, 11));
        Map<String, List<Integer>> difficulties = Map.of(
                "LY", List.of(3, 1, 13), "HOA", List.of(4, 5, 8), "SINH", List.of(7, 7, 3),
                "SU", List.of(7, 8, 2), "DIA", List.of(5, 9, 3));
        Set<String> templates = new HashSet<>();
        for (var row : jdbc.queryForList("select code, structure::text as document from exam.exam_template where kind_code = 'HSA' and build_mode = 'STANDARD'")) {
            String code = (String) row.get("code");
            for (JsonNode part : mapper.readTree((String) row.get("document")).path("parts")) {
                for (JsonNode option : part.path("options")) {
                    if (!"SUBJECT_CHOICE".equals(option.path("kind").asText())
                            || !List.of(17, 17, 16).equals(mapper.convertValue(option.path("countsByPick"),
                                    new com.fasterxml.jackson.core.type.TypeReference<List<Integer>>() { }))) continue;
                    templates.add(code);
                    Set<String> subjects = new HashSet<>();
                    for (JsonNode section : option.path("sections")) {
                        String subject = section.path("subjectCode").asText();
                        assertThat(subjects.add(subject)).as("%s duplicate subject", code).isTrue();
                        assertThat(grades).containsKey(subject);
                        assertThat(section.path("questionCount").asInt()).as("%s %s", code, subject).isEqualTo(17);
                        List<Integer> counts = new ArrayList<>();
                        for (JsonNode block : section.path("blocks")) counts.add(block.path("questionCount").asInt(-1));
                        assertThat(counts).as("%s %s group counts", code, subject).containsExactlyElementsOf(
                                Set.of("SU", "DIA").contains(subject) ? List.of(14, 3) : List.of(13, 3, 1));
                        JsonNode matrix = section.path("matrix");
                        assertThat(matrix.path("unit").asText()).isEqualTo("COUNT");
                        assertMatrix(matrix.path("byGrade"), List.of("G10", "G11", "G12"), grades.get(subject));
                        assertMatrix(matrix.path("byDifficulty"), List.of("NB", "TH", "VD"), difficulties.get(subject));
                    }
                    assertThat(subjects).containsExactlyInAnyOrderElementsOf(grades.keySet());
                }
            }
        }
        assertThat(templates).containsExactlyInAnyOrder("HSA_FULL", "HSA_PART_SCIENCE");
    }

    private void assertMatrix(JsonNode values, List<String> codes, List<Integer> counts) {
        assertThat(values.size()).isEqualTo(codes.size());
        for (int i = 0; i < codes.size(); i++) {
            assertThat(values.get(i).path("code").asText()).isEqualTo(codes.get(i));
            assertThat(values.get(i).path("value").asInt()).isEqualTo(counts.get(i));
        }
    }

    @Test
    void preservedAndRequirementScalesAndClocksAreIndependentOfFixtures() {
        for (var row : jdbc.queryForList("""
                select code, kind_code, scope, part_code, subject_code, max_score, duration_minutes
                from exam.exam_template where build_mode = 'STANDARD'
                """)) {
            String code = (String) row.get("code");
            String kind = (String) row.get("kind_code");
            if ("THPTQG".equals(kind)) {
                int duration = code.equals("THPTQG_MATH_2025") ? 90
                        : code.equals("THPTQG_LITERATURE_2025") ? 120 : 50;
                assertThat(row.get("duration_minutes")).as("%s clock", code).isEqualTo(duration);
                assertThat((BigDecimal) row.get("max_score")).as("%s scale", code).isEqualByComparingTo("10");
            } else if ("VACT_FULL".equals(code)) {
                assertThat(row.get("duration_minutes")).isEqualTo(150);
                assertThat((BigDecimal) row.get("max_score")).isEqualByComparingTo("1200");
            } else if ("SP2E".equals(kind)) {
                String scale = "SP2E_VAN_2026".equals(code) ? "5" : "10";
                assertThat((BigDecimal) row.get("max_score")).as("%s scale", code).isEqualByComparingTo(scale);
            } else if ("SPT".equals(kind)) {
                String subject = (String) row.get("subject_code");
                String scale = switch (subject) {
                    case "VAN" -> "5";
                    case "DIA" -> "8";
                    case "TOAN", "SINH", "SU", "INFORMATICS" -> "10";
                    default -> "9";
                };
                assertThat((BigDecimal) row.get("max_score")).as("%s scale", code).isEqualByComparingTo(scale);
            } else if (Set.of("HSA", "QDA", "BCA").contains(kind)) {
                String scope = (String) row.get("scope");
                String subject = (String) row.get("subject_code");
                String part = (String) row.get("part_code");
                int scale;
                if ("BCA".equals(kind)) {
                    if ("FULL".equals(scope)) scale = 100;
                    else if ("PART".equals(scope)) scale = switch (part) {
                        case "VAN_TU_LUAN" -> 25;
                        case "TN_BAT_BUOC" -> 60;
                        case "TN_TU_CHON" -> 15;
                        default -> throw new AssertionError("Unknown BCA part: " + part);
                    };
                    else scale = switch (subject) {
                        case "VAN" -> 25;
                        case "TOAN" -> 35;
                        case "SU" -> 10;
                        case "ANH", "LY", "HOA", "SINH", "DIA" -> 15;
                        default -> throw new AssertionError("Unknown BCA subject: " + subject);
                    };
                } else if ("FULL".equals(scope)) scale = 150;
                else if ("SUBJECT".equals(scope) && Set.of("LY", "HOA", "SINH", "SU", "DIA").contains(subject)) {
                    scale = "HSA".equals(kind) ? 17 : 25;
                } else scale = 50;
                assertThat((BigDecimal) row.get("max_score")).as("%s scale", code)
                        .isEqualByComparingTo(BigDecimal.valueOf(scale));
            }
        }
    }


    @Test
    void qdaMathPartMatchesRequirementTableIndependently() throws Exception {
        assertFull("QDA_PART_MATH", 50, "50", 80);
    }

    @Test
    void fullExamDeclaredTotalsMatchRequirementTable() throws Exception {
        assertFull("BCA_FULL", 81, "100", 180);
        assertFull("QDA_FULL", 150, "150", 195);
        assertFull("HSA_FULL", 150, "150", 195);
        assertFull("HSA_PART_MATH", 50, "50", 75);
        assertFull("HSA_PART_LITERATURE", 50, "50", 60);
        assertFull("HSA_PART_SCIENCE", 50, "50", 60);
    }

    private void assertFull(String code, int questions, String points, int minutes) throws Exception {
        var row = jdbc.queryForMap("select timing, duration_minutes, max_score, structure::text as document from exam.exam_template where code = ?", code);
        JsonNode parts = mapper.readTree((String) row.get("document")).path("parts");
        assertThat(parts).as(code).isNotEmpty();
        int count = 0;
        int partMinutes = 0;
        BigDecimal score = BigDecimal.ZERO;
        for (JsonNode part : parts) {
            count += part.path("questionCountRequired").asInt();
            score = score.add(part.path("maxPoints").decimalValue());
            partMinutes += part.path("durationMinutes").asInt();
        }
        assertThat(count).as("%s required questions", code).isEqualTo(questions);
        assertThat(score).as("%s points", code).isEqualByComparingTo(points);
        assertThat((BigDecimal) row.get("max_score")).as("%s stored scale", code).isEqualByComparingTo(points);
        int duration = "SHARED".equals(row.get("timing")) ? ((Number) row.get("duration_minutes")).intValue() : partMinutes;
        assertThat(duration).as("%s minutes", code).isEqualTo(minutes);
    }

    @Test
    void sptV1TotalsIncludeActiveEssayAndLeaveDurationOpen() throws Exception {
        // Requirement table §2.5 + D-13 (UNI-3254): essay blocks are active and use SPT's ScoringCatalog default (1 pt/q).
        // Each entry is {totalQuestions, objectiveDeclaredPoints, totalPointsWithDefaultEssay}.
        Map<String, int[]> expected = Map.ofEntries(
                Map.entry("SPT_MATH_2025", new int[]{25, 7, 10}),
                Map.entry("SPT_LY_2025", new int[]{21, 7, 9}),
                Map.entry("SPT_HOA_2025", new int[]{27, 8, 9}),
                Map.entry("SPT_VAN_2025", new int[]{12, 3, 5}),
                Map.entry("SPT_ANH_2025", new int[]{33, 8, 9}),
                Map.entry("SPT_SINH_2025", new int[]{22, 7, 10}),
                Map.entry("SPT_SU_2025", new int[]{25, 7, 10}),
                Map.entry("SPT_DIA_2025", new int[]{20, 7, 8}),
                Map.entry("SPT_ECON_LAW_2025", new int[]{21, 7, 9}),
                Map.entry("SPT_TECH_INDUSTRY_2025", new int[]{24, 7, 9}),
                Map.entry("SPT_TECH_AGRICULTURE_2025", new int[]{24, 7, 9}));
        for (var entry : expected.entrySet()) {
            var row = jdbc.queryForMap("select duration_minutes, max_score, structure::text as document from exam.exam_template where code = ?", entry.getKey());
            assertThat(row.get("duration_minutes")).as("%s duration", entry.getKey()).isNull();
            assertThat((BigDecimal) row.get("max_score")).as("%s max_score", entry.getKey())
                    .isEqualByComparingTo(BigDecimal.valueOf(entry.getValue()[2]));
            JsonNode parts = mapper.readTree((String) row.get("document")).path("parts");
            for (JsonNode part : parts) {
                assertThat(part.path("durationMinutes").isMissingNode() || part.path("durationMinutes").isNull())
                        .as("%s part duration", entry.getKey()).isTrue();
            }
            Totals actual = totals(parts, "SPT");
            assertThat(actual.questions()).as("%s questions", entry.getKey()).isEqualTo(entry.getValue()[0]);
            assertThat(actual.declaredPoints()).as("%s objective declared points", entry.getKey())
                    .isEqualByComparingTo(BigDecimal.valueOf(entry.getValue()[1]));
            assertThat(actual.points()).as("%s total points with D-13 essay default", entry.getKey())
                    .isEqualByComparingTo(BigDecimal.valueOf(entry.getValue()[2]));
        }
    }

    @Test
    void sp2e2026SubjectTotalsMatchRequirementTable() throws Exception {
        Map<String, int[]> expected = Map.of(
                "SP2E_MATH_2026", new int[]{40, 90, 100},
                "SP2E_LY_2026", new int[]{28, 60, 100},
                "SP2E_HOA_2026", new int[]{28, 60, 100},
                "SP2E_SINH_2026", new int[]{28, 60, 100},
                "SP2E_SU_2026", new int[]{32, 60, 100},
                "SP2E_DIA_2026", new int[]{28, 60, 100},
                "SP2E_ANH_2026", new int[]{50, 60, 100},
                "SP2E_ECON_LAW_2026", new int[]{32, 60, 100});
        for (var entry : expected.entrySet()) {
            var row = jdbc.queryForMap("select duration_minutes, structure::text as document from exam.exam_template where code = ?", entry.getKey());
            assertThat(row.get("duration_minutes")).as("%s duration", entry.getKey()).isEqualTo(entry.getValue()[1]);
            Totals actual = totals(mapper.readTree((String) row.get("document")).path("parts"));
            assertThat(actual.questions()).as("%s questions", entry.getKey()).isEqualTo(entry.getValue()[0]);
            assertThat(actual.points()).as("%s raw points", entry.getKey())
                    .isEqualByComparingTo(BigDecimal.valueOf(entry.getValue()[2], 1));
        }
    }

    @Test
    void sp2e2026HistoryScoresPerStatementAndEconomicsByTheCountTable() throws Exception {
        for (String code : List.of("SP2E_SU_2026", "SP2E_ECON_LAW_2026")) {
            var row = jdbc.queryForMap("SELECT expert_note, structure::text AS document FROM exam.exam_template WHERE code=?", code);
            assertThat(row.get("expert_note")).isNotNull();
            JsonNode parts = mapper.readTree((String) row.get("document")).path("parts");
            JsonNode block = parts.get(1).path("sections").get(0).path("blocks").get(0);
            assertThat(block.path("questionCount").asInt()).isEqualTo(6);
            assertThat(block.path("itemShape").path("statements").asInt()).isEqualTo(4);
            assertThat(block.path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo("0.8");
            if ("SP2E_SU_2026".equals(code)) {
                assertThat(block.path("expectedScoring").path("trueFalseMethod").asText()).isEqualTo("PER_STATEMENT");
            } else {
                // UNI-3077 (BA 08/12): the THPTQG count table, 0 / 0,08 / 0,2 / 0,4 / 0,8 on 0,8 per question.
                assertThat(block.path("expectedScoring").path("trueFalseMethod").asText()).isEqualTo("COUNT_TABLE");
                assertThat(block.path("expectedScoring").path("trueFalseTable").toString())
                        .isEqualTo("[0.1,0.25,0.5,1]");
            }
            assertThat(parts.get(0).path("maxPoints").decimalValue()).isEqualByComparingTo("5.2");
            assertThat(parts.get(1).path("maxPoints").decimalValue()).isEqualByComparingTo("4.8");
        }
    }

    @Test
    void pathTotalsEnumerateSubjectPicksAndBranchesWithEssayBlocks() throws Exception {
        JsonNode parts = mapper.readTree("""
                [
                  {"participation":{"mode":"CHOICE","choose":1},"options":[
                    {"kind":"SUBJECT_CHOICE","chooseSubjects":2,"countsByPick":[2,1],"sections":[
                      {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]},
                      {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]},
                      {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]}
                    ]}
                  ]},
                  {"participation":{"mode":"CHOICE","choose":1},"options":[
                    {"kind":"BRANCH","blocks":[{"questionType":"TRUE_FALSE","questionCount":1,"requiredPointsPerQuestion":1}]},
                    {"kind":"BRANCH","blocks":[{"questionType":"TRUE_FALSE","questionCount":1,"requiredPointsPerQuestion":1}]}
                  ],"sections":[{"blocks":[{"questionType":"ESSAY","questionCount":1,"requiredPointsPerQuestion":1}]}]}
                ]
                """);
        List<Totals> paths = pathTotals(parts, "HSA");
        assertThat(paths).hasSize(12);
        assertThat(paths).allSatisfy(path -> {
            assertThat(path.questions()).isEqualTo(5);
            assertThat(path.points()).isEqualByComparingTo("5");
        });
    }

    @Test
    void subjectChoiceTrimsOneSingleQuestion() throws Exception {
        JsonNode option = mapper.readTree("""
                {"kind":"SUBJECT_CHOICE","chooseSubjects":2,"countsByPick":[2,1],"sections":[
                  {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]},
                  {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]},
                  {"blocks":[{"questionType":"SINGLE_CHOICE","questionCount":2,"requiredPointsPerQuestion":1}]}
                ]}
                """);
        assertThat(optionTotals(option)).hasSize(6).allSatisfy(path -> {
            assertThat(path.questions()).isEqualTo(3);
            assertThat(path.points()).isEqualByComparingTo("3");
        });
    }

    @Test
    void informaticsTotalsApplyToEachBranch() throws Exception {
        assertInformaticsBranches("SPT_INFORMATICS_2025", "SPT", 25, "7", "10", 1);
        assertInformaticsBranches("THPTQG_INFORMATICS_2025", "THPTQG", 28, "10", "10", 2);
    }

    private void assertInformaticsBranches(String code, String kind, int questions, String declaredPoints,
            String totalPoints, int branchTrueFalse)
            throws Exception {
        String json = jdbc.queryForObject(
                "select structure::text from exam.exam_template where code = ?", String.class, code);
        JsonNode parts = mapper.readTree(json).path("parts");
        var common = mapper.createArrayNode();
        List<JsonNode> branches = new ArrayList<>();
        for (JsonNode part : parts) {
            common.add(part.path("sections"));
            for (JsonNode option : part.path("options")) {
                if ("BRANCH".equals(option.path("kind").asText())) branches.add(option);
            }
        }
        assertThat(branches).as("%s branches", code).hasSize(2);
        for (JsonNode branch : branches) {
            var selected = mapper.createArrayNode().add(common).add(branch);
            Totals actual = totals(selected, kind);
            assertThat(actual.questions()).as("%s %s questions", code, branch.path("code").asText())
                    .isEqualTo(questions);
            assertThat(actual.declaredPoints()).as("%s %s declared points", code, branch.path("code").asText())
                    .isEqualByComparingTo(declaredPoints);
            assertThat(actual.points()).as("%s %s total points", code, branch.path("code").asText())
                    .isEqualByComparingTo(totalPoints);
            List<JsonNode> blocks = new ArrayList<>();
            collectBlocks(branch, blocks);
            int trueFalse = blocks.stream().filter(b -> "TRUE_FALSE".equals(b.path("questionType").asText()))
                    .mapToInt(b -> b.path("questionCount").asInt()).sum();
            assertThat(trueFalse).as("%s true/false questions in %s", code, branch.path("code").asText())
                    .isEqualTo(branchTrueFalse);
        }
    }

    @Test
    void defaultSp2eLiteratureCreatesAnExamWithThirtyOneQuestionsAndTenPoints() throws Exception {
        var rows = jdbc.queryForList("""
                select code from exam.exam_template where kind_code = 'SP2E' and scope = 'SUBJECT'
                and subject_code = 'VAN' and build_mode = 'STANDARD' and is_default
                """, String.class);
        assertThat(rows).hasSize(1);
        String body = "{\"kind\":\"SP2E\",\"scope\":\"SUBJECT\",\"subjectCode\":\"VAN\","
                + "\"name\":\"Literature\",\"durationMinutes\":60,\"code\":\"T-"
                + UUID.randomUUID().toString().substring(0, 8) + "\"}";
        JsonNode exam = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY)).header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        assertThat(exam.path("templateCode").asText()).isEqualTo(rows.getFirst());
        Totals totals = totals(exam.path("parts"));
        assertThat(totals.questions()).isEqualTo(31);
        assertThat(totals.points()).isEqualByComparingTo("10");
    }

    private record Totals(int questions, BigDecimal declaredPoints, BigDecimal points) { }

    private List<Totals> pathTotals(JsonNode parts, String kind) {
        List<Totals> paths = List.of(new Totals(0, BigDecimal.ZERO, BigDecimal.ZERO));
        for (JsonNode part : parts) {
            Totals common = totals(part.path("sections"), kind);
            List<Totals> alternatives;
            if (part.hasNonNull("codeSource")) {
                assertThat(part.path("options")).as("code source cannot also declare options").isEmpty();
                alternatives = codeSourceTotals(part, kind);
            } else if (!part.path("options").isEmpty()) {
                List<List<Totals>> options = new ArrayList<>();
                for (JsonNode option : part.path("options")) options.add(optionTotals(option, kind));
                int choose = "CHOICE".equals(part.path("participation").path("mode").asText())
                        ? part.path("participation").path("choose").asInt() : options.size();
                alternatives = new ArrayList<>();
                chooseOptions(options, 0, choose, new Totals(0, BigDecimal.ZERO, BigDecimal.ZERO), alternatives);
            } else {
                alternatives = List.of(new Totals(0, BigDecimal.ZERO, BigDecimal.ZERO));
            }
            assertThat(alternatives).as("%s part alternatives", kind).isNotEmpty();
            List<Totals> next = new ArrayList<>();
            for (Totals prior : paths) for (Totals alternative : alternatives) {
                next.add(add(add(prior, common), alternative));
            }
            paths = next;
        }
        return paths;
    }

    private List<Totals> codeSourceTotals(JsonNode part, String kind) {
        String branch = part.path("codeSource").path("branch").asText(null);
        var rows = jdbc.queryForList("""
                select v.id, s.code as subject_code
                from catalog.combination_version v
                join catalog.catalog_item k on k.id = v.exam_item_id
                join catalog.combination_subject cs on cs.combination_version_id = v.id
                join catalog.catalog_item s on s.id = cs.subject_item_id
                where k.code = ? and v.is_current and (cast(? as text) is null or v.branch = ?)
                order by v.id, cs.position
                """, kind, branch, branch);
        Map<Object, Totals> combinations = new LinkedHashMap<>();
        for (var row : rows) {
            String subjectCode = (String) row.get("subject_code");
            JsonNode subject = null;
            for (JsonNode candidate : part.path("subjectPool")) {
                if (subjectCode.equals(candidate.path("subjectCode").asText())) subject = candidate;
            }
            assertThat(subject).as("%s %s subject pool", kind, subjectCode).isNotNull();
            combinations.merge(row.get("id"), totals(subject, kind), this::add);
        }
        assertThat(combinations).as("%s catalog combinations, branch %s", kind, branch).isNotEmpty();
        return new ArrayList<>(combinations.values());
    }

    private List<Totals> optionTotals(JsonNode option) {
        return optionTotals(option, null);
    }

    private List<Totals> optionTotals(JsonNode option, String kind) {
        if (!"SUBJECT_CHOICE".equals(option.path("kind").asText())) return List.of(totals(option, kind));
        int choose = option.path("chooseSubjects").asInt();
        JsonNode counts = option.path("countsByPick");
        assertThat(counts.size()).as("subject-choice counts").isEqualTo(choose);
        List<Totals> result = new ArrayList<>();
        chooseSubjects(option.path("sections"), counts, new boolean[option.path("sections").size()],
                0, new Totals(0, BigDecimal.ZERO, BigDecimal.ZERO), result, kind);
        return result;
    }

    private void chooseSubjects(JsonNode sections, JsonNode counts, boolean[] used, int position,
            Totals current, List<Totals> result, String kind) {
        if (position == counts.size()) {
            result.add(current);
            return;
        }
        for (int i = 0; i < sections.size(); i++) {
            if (used[i]) continue;
            JsonNode section = sections.get(i);
            int selected = counts.get(position).asInt();
            List<JsonNode> blocks = new ArrayList<>();
            collectBlocks(section, blocks);
            Totals configured = totals(section, kind);
            assertThat(selected).isBetween(0, configured.questions());
            BigDecimal declared = configured.declaredPoints();
            BigDecimal points = configured.points();
            if (points != null && selected != configured.questions()) {
                Set<BigDecimal> rates = new HashSet<>();
                for (JsonNode block : blocks) {
                    if (block.hasNonNull("requiredPointsPerQuestion")) {
                        rates.add(block.path("requiredPointsPerQuestion").decimalValue().stripTrailingZeros());
                    }
                }
                assertThat(rates).as("subject-choice reduction requires a uniform point value").hasSize(1);
                BigDecimal reduced = rates.iterator().next().multiply(BigDecimal.valueOf(selected));
                declared = reduced;
                points = reduced;
            }
            used[i] = true;
            chooseSubjects(sections, counts, used, position + 1, add(current, new Totals(selected, declared, points)), result, kind);
            used[i] = false;
        }
    }

    private void chooseOptions(List<List<Totals>> options, int start, int remaining,
            Totals current, List<Totals> result) {
        if (remaining == 0) {
            result.add(current);
            return;
        }
        for (int i = start; i <= options.size() - remaining; i++) {
            for (Totals choice : options.get(i)) chooseOptions(options, i + 1, remaining - 1,
                    add(current, choice), result);
        }
    }

    private Totals add(Totals left, Totals right) {
        return new Totals(left.questions() + right.questions(),
                left.declaredPoints() == null || right.declaredPoints() == null ? null
                        : left.declaredPoints().add(right.declaredPoints()),
                left.points() == null || right.points() == null ? null : left.points().add(right.points()));
    }

    private Totals totals(JsonNode parts) {
        return totals(parts, null);
    }

    private Totals totals(JsonNode parts, String kind) {
        List<JsonNode> blocks = new ArrayList<>();
        collectBlocks(parts, blocks);
        int questions = 0;
        BigDecimal declared = BigDecimal.ZERO;
        BigDecimal effective = BigDecimal.ZERO;
        ScoringCatalog catalog = kind == null ? null : scoringStore.scoringCatalog();
        for (JsonNode block : blocks) {
            assertThat(block.hasNonNull("questionCount")
                    || (block.hasNonNull("setCount") && block.hasNonNull("setSize")))
                    .as("count for %s", block).isTrue();
            if (block.hasNonNull("questionCount") && block.hasNonNull("setCount") && block.hasNonNull("setSize")) {
                assertThat(block.path("questionCount").asInt()).as("set cardinality for %s", block)
                        .isEqualTo(block.path("setCount").asInt() * block.path("setSize").asInt());
            }
            int count = block.hasNonNull("questionCount") ? block.path("questionCount").asInt()
                    : block.path("setCount").asInt() * block.path("setSize").asInt();
            questions += count;
            if (block.hasNonNull("requiredPointsPerQuestion")) {
                BigDecimal blockPts = block.path("requiredPointsPerQuestion").decimalValue()
                        .multiply(BigDecimal.valueOf(count));
                if (declared != null) declared = declared.add(blockPts);
                if (effective != null) effective = effective.add(blockPts);
            } else if ("ESSAY".equals(block.path("questionType").asText()) && catalog != null) {
                ScoringCatalog.ResolvedDefault resolved = catalog.resolve(kind, QuestionType.ESSAY);
                BigDecimal defaultPts = resolved == null || resolved.rule() == null ? null
                        : resolved.rule().maxPerQuestion(null);
                assertThat(defaultPts).as("ScoringCatalog default ESSAY points for %s", kind).isNotNull();
                if (effective != null) effective = effective.add(defaultPts.multiply(BigDecimal.valueOf(count)));
            } else {
                declared = null;
                effective = null;
            }
        }
        return new Totals(questions, declared, effective);
    }

    private void collectBlocks(JsonNode node, List<JsonNode> blocks) {
        if (node.isObject()) {
            if (node.has("questionType")) blocks.add(node);
            else node.elements().forEachRemaining(child -> collectBlocks(child, blocks));
        } else if (node.isArray()) {
            node.forEach(child -> collectBlocks(child, blocks));
        }
    }

    /**
     * The audio, typed child and option-count conditions a template declares (spec H38, H39, R-131) are readable and
     * consistent in every stored template: a section's audio requirement is one of the three values, an option count
     * belongs to a choice question or to a set of choice children, and typed child conditions of a mixed set tile the
     * positions 1 to setSize without a uniform child type.
     */
    @Test
    void declaredAudioChildTypeAndOptionConditionsAreConsistentInEveryTemplate() throws Exception {
        var rows = jdbc.queryForList("SELECT code, structure::text AS document FROM exam.exam_template "
                + "WHERE build_mode = 'STANDARD' ORDER BY code");
        int audioSections = 0;
        int optionBlocks = 0;
        for (var row : rows) {
            String code = (String) row.get("code");
            List<JsonNode> sections = new ArrayList<>();
            collectSections(mapper.readTree((String) row.get("document")), sections);
            for (JsonNode section : sections) {
                if (section.hasNonNull("audioRequirement")) {
                    audioSections++;
                    assertThat(section.get("audioRequirement").asText()).as(code)
                            .isIn("ANY", "REQUIRED", "FORBIDDEN");
                }
                for (JsonNode block : section.path("blocks")) {
                    String type = block.path("questionType").asText("");
                    if (block.path("itemShape").hasNonNull("options")) {
                        optionBlocks++;
                        assertThat(block.path("itemShape").get("options").asInt()).as(code).isPositive();
                        boolean choice = type.equals("SINGLE_CHOICE") || type.equals("MULTIPLE_CHOICE");
                        boolean choiceSet = type.equals("QUESTION_SET") && (block.path("childAnswerType").asText("")
                                .endsWith("_CHOICE") || block.path("childConditions").size() > 0);
                        assertThat(choice || choiceSet).as("%s %s options need a choice question", code,
                                block.path("name").asText()).isTrue();
                    }
                    List<JsonNode> typed = new ArrayList<>();
                    block.path("childConditions").forEach(condition -> {
                        if (condition.hasNonNull("answerType")) typed.add(condition);
                    });
                    if (typed.isEmpty()) continue;
                    assertThat(type).as(code).isEqualTo("QUESTION_SET");
                    assertThat(block.hasNonNull("childAnswerType")).as(code + " mixed set").isFalse();
                    int next = 1;
                    for (JsonNode condition : typed) {
                        assertThat(condition.path("from").asInt()).as(code).isEqualTo(next);
                        next = condition.path("to").asInt() + 1;
                    }
                    assertThat(next - 1).as(code).isEqualTo(block.path("setSize").asInt());
                }
            }
        }
        assertThat(audioSections).as("H-SCA English declares an audio requirement per part").isGreaterThanOrEqualTo(2);
        assertThat(optionBlocks).as("H-SCA declares four-option blocks").isPositive();
    }

    private void collectSections(JsonNode node, List<JsonNode> sections) {
        if (node.isObject()) {
            if (node.has("blocks")) sections.add(node);
            node.elements().forEachRemaining(child -> collectSections(child, sections));
        } else if (node.isArray()) {
            node.forEach(child -> collectSections(child, sections));
        }
    }
}
