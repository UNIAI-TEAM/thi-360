package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;

/** T8 AC-1, AC-4: chín mẫu TSA so với bảng R-2 và dữ liệu phụ lục của T0. */
@Transactional
class TsaTemplatesIT extends AbstractIntegrationTest {
    private static final List<String> CODES = List.of("TSA_FULL", "TSA_PART_MATH", "TSA_PART_READING",
            "TSA_PART_SCIENCE", "TSA_SUBJECT_HOA", "TSA_SUBJECT_LY", "TSA_SUBJECT_SINH", "TSA_SUBJECT_TOAN",
            "TSA_SUBJECT_VAN");

    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    @Test
    void nineStandardTemplatesAndNoReview() {
        assertThat(jdbc.queryForList("SELECT code FROM exam.exam_template WHERE kind_code = 'TSA' AND active"
                + " ORDER BY code", String.class)).containsExactlyElementsOf(CODES);
        assertThat(jdbc.queryForList("""
                SELECT code FROM exam.exam_template WHERE kind_code = 'TSA' AND build_mode = 'STANDARD'
                AND is_default
                AND timing = 'PER_PART' ORDER BY code""", String.class)).containsExactlyElementsOf(CODES);
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({
            "TSA_FULL,FULL,,,100,150", "TSA_PART_MATH,PART,MATH,,40,60", "TSA_PART_READING,PART,READING,,20,30",
            "TSA_PART_SCIENCE,PART,SCIENCE,,40,60", "TSA_SUBJECT_TOAN,SUBJECT,,TOAN,40,",
            "TSA_SUBJECT_VAN,SUBJECT,,VAN,20,", "TSA_SUBJECT_LY,SUBJECT,,LY,14,",
            "TSA_SUBJECT_HOA,SUBJECT,,HOA,13,", "TSA_SUBJECT_SINH,SUBJECT,,SINH,13,"})
    void templateAndItsExamMatchTheTable(String code, String scope, String part, String subject, int questions,
            Integer minutes) throws Exception {
        Map<String, Object> row = jdbc.queryForMap("SELECT scope, part_code, subject_code, duration_minutes,"
                + " max_score::int AS max_score FROM exam.exam_template WHERE code = ?", code);
        assertThat(row).containsEntry("scope", scope).containsEntry("part_code", part)
                .containsEntry("subject_code", subject).containsEntry("duration_minutes", minutes)
                .containsEntry("max_score", questions);
        JsonNode template = template(code);
        assertThat(sum(template, "questionCount")).isEqualTo(questions);
        assertThat(sum(template, "maxPoints")).isEqualTo(questions);
        assertThat(sum(template, "durationMinutes")).isEqualTo(minutes == null ? 0 : minutes);

        JsonNode exam = create(scope, part, subject, null);
        assertThat(exam.path("templateCode").asText()).isEqualTo(code);
        assertThat(exam.path("questionCount").asInt()).isEqualTo(questions);
        assertThat(exam.path("maxScore").decimalValue()).isEqualByComparingTo(String.valueOf(questions));
        entityManager.flush();
        assertThat(jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?", Integer.class,
                UUID.fromString(exam.path("id").asText()))).isEqualTo(minutes);
    }

    @Test
    void fullPartsAreInOrderAndScienceHasOneClock() throws Exception {
        JsonNode parts = template("TSA_FULL").path("parts");
        assertThat(list(parts)).extracting(p -> p.path("name").asText(), p -> p.path("questionCount").asInt(),
                        p -> p.path("durationMinutes").asInt())
                .containsExactly(tuple("Tư duy Toán học", 40, 60), tuple("Tư duy Đọc hiểu", 20, 30),
                        tuple("Tư duy Khoa học", 40, 60));
        for (JsonNode science : List.of(parts.get(2), template("TSA_PART_SCIENCE").path("parts").get(0))) {
            assertThat(science.path("durationMinutes").asInt()).isEqualTo(60);
            assertThat(list(science.path("sections"))).extracting(s -> s.path("subjectCode").asText(),
                            s -> s.path("questionCount").asInt(), s -> s.has("durationMinutes"))
                    .containsExactly(tuple("LY", 14, false), tuple("HOA", 13, false), tuple("SINH", 13, false));
        }
    }

    /** UNI-1764 (08/12): Toán là ma trận như Toán HSA; dạng, lớp, mức độ cộng từ phụ lục A, không mặc định giới hạn MAPID. */
    @ParameterizedTest
    @ValueSource(strings = {"TSA_FULL", "TSA_PART_MATH", "TSA_SUBJECT_TOAN"})
    void mathIsTheMatrixOfAppendixA(String code) throws Exception {
        JsonNode section = section(code, "TOAN");
        List<JsonNode> positions = list(resource("appendix-a.json").path("positions"));
        assertThat(positions).hasSize(40);
        assertThat(section.has("layoutMode")).isFalse();
        assertThat(section.has("topicMatrix")).isFalse();
        assertThat(section.has("mapidMode")).isFalse();
        assertThat(section.path("mapidRules")).isEmpty();
        assertThat(section.path("questionCount").asInt()).isEqualTo(40);
        assertThat(list(section.path("blocks"))).extracting(b -> b.path("name").asText(),
                        b -> b.path("questionType").asText(), b -> b.path("questionCount").asInt())
                .containsExactly(tuple("Một lựa chọn", "SINGLE_CHOICE", count(positions, "answerType", "SINGLE_CHOICE")),
                        tuple("Điền đáp án", "SHORT_ANSWER", count(positions, "answerType", "SHORT_ANSWER")),
                        tuple("Đúng/Sai", "TRUE_FALSE", count(positions, "answerType", "TRUE_FALSE")),
                        tuple("Kéo thả", "MATCHING", count(positions, "answerType", "MATCHING")));
        assertThat(list(section.path("blocks"))).extracting(b -> b.path("questionCount").asInt())
                .containsExactly(20, 11, 7, 2);
        for (JsonNode block : section.path("blocks")) {
            assertThat(block.has("positionRow")).as(code).isFalse();
            assertThat(block.hasNonNull("matrix")).as(code).isFalse();
        }
        Map<String, Integer> grades = new LinkedHashMap<>();
        Map<String, Integer> levels = new LinkedHashMap<>();
        for (JsonNode position : positions) {
            grades.merge("G" + position.path("grade").asInt(), 1, Integer::sum);
            levels.merge(position.path("difficulty").asText(), 1, Integer::sum);
        }
        assertThat(quota(section, "byGrade")).isEqualTo(grades).isEqualTo(Map.of("G10", 6, "G11", 15, "G12", 19));
        assertThat(quota(section, "byDifficulty")).isEqualTo(levels)
                .isEqualTo(Map.of("NB", 4, "TH", 17, "VD", 14, "VDC", 5));
        assertRequired(section);
    }

    /** UNI-1764 (08/12): Đọc hiểu (Ngữ văn) dùng ma trận như Toán HSA: 2 bài đọc × 10 câu con, độ khó 4/8/8, không khối lớp, không mặc định giới hạn MAPID. */
    @ParameterizedTest
    @ValueSource(strings = {"TSA_FULL", "TSA_PART_READING", "TSA_SUBJECT_VAN"})
    void readingIsTheMatrixOfTwoPassages(String code) throws Exception {
        JsonNode expected = resource("reading-positions.json");
        JsonNode section = section(code, "VAN");
        assertThat(section.has("mapidMode")).isFalse();
        assertThat(section.path("mapidRules")).isEmpty();
        assertThat(section.path("blocks")).hasSize(1);
        JsonNode block = section.path("blocks").get(0);
        assertThat(block.path("questionType").asText()).isEqualTo("QUESTION_SET");
        assertThat(block.path("setCount").asInt()).isEqualTo(expected.path("sets").asInt()).isEqualTo(2);
        assertThat(block.path("setSize").asInt()).isEqualTo(expected.path("setSize").asInt()).isEqualTo(10);
        assertThat(block.path("questionCount").asInt()).isEqualTo(20);
        assertThat(block.path("childConditions")).isEmpty();
        assertThat(quota(section, "byGrade")).isEmpty();
        assertThat(quota(section, "byDifficulty")).isEqualTo(Map.of("NB", 4, "TH", 8, "VD", 8));
        assertRequired(section);
    }

    /** UNI-1764 (08/12): mỗi môn khoa học là ma trận như Toán HSA, ba chùm cỡ cố định, không mặc định giới hạn MAPID. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "TSA_FULL,LY,14,5/5/4,3/5/6", "TSA_FULL,HOA,13,3/5/5,3/6/4", "TSA_FULL,SINH,13,3/3/7,3/6/4",
            "TSA_PART_SCIENCE,LY,14,5/5/4,3/5/6", "TSA_PART_SCIENCE,HOA,13,3/5/5,3/6/4",
            "TSA_PART_SCIENCE,SINH,13,3/3/7,3/6/4", "TSA_SUBJECT_LY,LY,14,5/5/4,3/5/6",
            "TSA_SUBJECT_HOA,HOA,13,3/5/5,3/6/4", "TSA_SUBJECT_SINH,SINH,13,3/3/7,3/6/4"})
    void scienceIsTheMatrixOfAppendixB(String code, String subject, int questions, String grades, String levels)
            throws Exception {
        JsonNode section = section(code, subject);
        assertThat(section.has("mapidMode")).isFalse();
        assertThat(section.path("mapidRules")).isEmpty();
        assertThat(section.has("topicMatrix")).isFalse();
        int sets = 0;
        int total = 0;
        for (JsonNode block : section.path("blocks")) {
            assertThat(block.path("questionType").asText()).isEqualTo("QUESTION_SET");
            assertThat(block.has("setCountRange") || block.has("setSizeRange")).isFalse();
            assertThat(block.path("setSize").asInt()).isBetween(3, 5);
            assertThat(block.path("questionCount").asInt())
                    .isEqualTo(block.path("setCount").asInt() * block.path("setSize").asInt());
            assertThat(block.hasNonNull("childAnswerType")).isFalse();
            sets += block.path("setCount").asInt();
            total += block.path("questionCount").asInt();
        }
        assertThat(sets).isEqualTo(3);
        assertThat(total).isEqualTo(questions).isEqualTo(section.path("questionCount").asInt());
        assertThat(quota(section, "byGrade")).isEqualTo(split(grades, "G10", "G11", "G12"));
        assertThat(quota(section, "byDifficulty")).isEqualTo(split(levels, "NB", "TH", "VD"));
        assertRequired(section);
        assertThat(section.path("answerQuotas").path("unit").asText()).isEqualTo("COUNT");
        assertThat(section.path("answerQuotas").path("items")).hasSize(1);
        JsonNode numeric = section.path("answerQuotas").path("items").get(0);
        assertThat(numeric.path("answerType").asText()).isEqualTo("SHORT_ANSWER");
        assertThat(numeric.path("operator").asText()).isEqualTo("AT_LEAST");
        assertThat(numeric.path("value").asInt()).isEqualTo(1);
        assertThat(texts(numeric.path("answerFormats"))).containsExactlyInAnyOrder("INTEGER", "DECIMAL", "FRACTION");
    }

    @Test
    void everyQuestionIsOnePointAndCarriesTheShapeOfItsType() throws Exception {
        int shaped = 0;
        for (String code : CODES) {
            for (JsonNode part : template(code).path("parts")) {
                for (JsonNode section : part.path("sections")) {
                    for (JsonNode block : section.path("blocks")) {
                        assertThat(block.path("requiredPointsPerQuestion").decimalValue()).as(code)
                                .isEqualByComparingTo("1");
                        shaped += assertShape(code, block, block.path("questionType").asText());
                        for (JsonNode child : block.path("childConditions")) {
                            shaped += assertShape(code, child, child.path("answerType").asText());
                        }
                    }
                }
            }
        }
        // Dòng Một lựa chọn và Đúng/Sai của ba mẫu có Toán.
        assertThat(shaped).isEqualTo(3 * 2);
    }

    @Test
    void storedTemplatesHoldNoDefaultMapidOrExpertNote() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM exam.exam_template t, jsonb_path_query(t.structure, '$.**.nodeIds[*]') n
                WHERE t.kind_code = 'TSA'""", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM exam.exam_template t, jsonb_path_query(t.structure, '$.**.unresolved[*]') n
                WHERE t.kind_code = 'TSA'""", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM exam.exam_template t
                WHERE t.kind_code = 'TSA' AND t.expert_note IS NOT NULL""", Integer.class)).isZero();
    }

    /** AC-4 (TSA AC 7): bài đã sửa không ảnh hưởng mẫu hay bài tạo sau. */
    @Test
    void editingOneExamLeavesTheNextFullExamAtTheDefault() throws Exception {
        JsonNode before = structure(create("FULL", null, null, null).path("id").asText()).path("parts");
        JsonNode edited = create("FULL", null, null, null);
        String id = edited.path("id").asText();
        JsonNode current = structure(id);
        JsonNode parts = current.path("parts").deepCopy();
        ((ObjectNode) parts.get(1)).put("name", "Đọc hiểu đã sửa");
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), UUID.fromString(id),
                current.path("revision").asLong(), parts).andExpect(status().isOk());
        assertThat(structure(id).path("parts").get(1).path("name").asText()).isEqualTo("Đọc hiểu đã sửa");
        JsonNode after = structure(create("FULL", null, null, null).path("id").asText()).path("parts");
        assertThat(after).isEqualTo(before);
        assertThat(after).hasSize(3);
    }

    private int assertShape(String code, JsonNode holder, String type) {
        JsonNode shape = holder.path("itemShape");
        if ("SINGLE_CHOICE".equals(type)) {
            assertThat(ints(shape.path("optionsIn"))).as(code).containsExactly(4);
            return 1;
        }
        if ("TRUE_FALSE".equals(type)) {
            assertThat(ints(shape.path("statementsIn"))).as(code).containsExactly(3, 4);
            return 1;
        }
        return 0;
    }

    private static int count(List<JsonNode> items, String field, String value) {
        return (int) items.stream().filter(item -> value.equals(item.path(field).asText())).count();
    }

    private void assertRequired(JsonNode section) {
        assertThat(section.path("matrix").path("gradeEnforcement").asText()).isEqualTo("REQUIRED");
        assertThat(section.path("matrix").path("difficultyEnforcement").asText()).isEqualTo("REQUIRED");
    }

    private JsonNode template(String code) throws Exception {
        return mapper.readTree(jdbc.queryForObject("SELECT structure::text FROM exam.exam_template WHERE code = ?",
                String.class, code));
    }

    private JsonNode section(String code, String subject) throws Exception {
        for (JsonNode part : template(code).path("parts")) {
            for (JsonNode section : part.path("sections")) {
                if (subject.equals(section.path("subjectCode").asText())) return section;
            }
        }
        throw new AssertionError(code + " has no section " + subject);
    }

    private JsonNode resource(String name) throws Exception {
        try (var input = getClass().getResourceAsStream("/tsa/" + name)) {
            return mapper.readTree(input);
        }
    }

    private JsonNode create(String scope, String part, String subject, String mode) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("kind", "TSA").put("scope", scope).put("name", "TSA T8")
                .put("code", "T8-" + UUID.randomUUID().toString().substring(0, 8));
        if (part != null) body.put("partCode", part);
        if (subject != null) body.put("subjectCode", subject);
        if (mode != null) body.put("buildMode", mode);
        return mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams").with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private JsonNode structure(String id) throws Exception {
        return mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", id)
                        .with(asUser(Permissions.EXAM_VIEW))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }

    private static int sum(JsonNode template, String field) {
        return list(template.path("parts")).stream().mapToInt(part -> part.path(field).asInt()).sum();
    }

    private static Map<String, Integer> quota(JsonNode holder, String dimension) {
        Map<String, Integer> result = new LinkedHashMap<>();
        holder.path("matrix").path(dimension)
                .forEach(item -> result.put(item.path("code").asText(), item.path("value").asInt()));
        return result;
    }

    private static Map<String, Integer> split(String counts, String... codes) {
        Map<String, Integer> result = new LinkedHashMap<>();
        String[] values = counts.split("/");
        for (int i = 0; i < codes.length; i++) result.put(codes[i], Integer.parseInt(values[i]));
        return result;
    }

    private static List<String> texts(JsonNode array) {
        return list(array).stream().map(JsonNode::asText).toList();
    }

    private static List<Integer> ints(JsonNode array) {
        return list(array).stream().map(JsonNode::asInt).toList();
    }

    private static List<JsonNode> list(JsonNode array) {
        return new ArrayList<>(StreamSupport.stream(array.spliterator(), false).toList());
    }
}
