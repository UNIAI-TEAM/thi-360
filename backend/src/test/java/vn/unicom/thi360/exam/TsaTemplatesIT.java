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
                AND is_default AND publishable AND NOT fixed_counts AND NOT fixed_block_counts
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

    @ParameterizedTest
    @ValueSource(strings = {"TSA_FULL", "TSA_PART_MATH"})
    void mathRowsMatchEveryCellOfAppendixA(String code) throws Exception {
        JsonNode section = section(code, "TOAN");
        assertThat(section.path("layoutMode").asText()).isEqualTo("POSITION");
        assertThat(section.path("mapidMode").asText()).isEqualTo("MATRIX");
        assertThat(section.hasNonNull("matrix")).isFalse();
        Map<String, JsonNode> rules = new LinkedHashMap<>();
        section.path("mapidRules").forEach(rule -> rules.put(rule.path("groupId").asText(), rule));
        JsonNode positions = resource("appendix-a.json").path("positions");
        assertThat(positions).hasSize(40);
        assertThat(section.path("blocks")).hasSize(40);
        assertThat(section.path("mapidRules")).hasSize(40);
        for (int i = 0; i < 40; i++) {
            JsonNode expected = positions.get(i);
            JsonNode block = section.path("blocks").get(i);
            JsonNode rule = rules.get(block.path("id").asText());
            String at = code + " vị trí " + expected.path("position").asInt();
            assertThat(expected.path("position").asInt()).isEqualTo(i + 1);
            assertThat(block.path("name").asText()).as(at).isEqualTo(expected.path("content").asText());
            assertThat(block.path("topicLabel").asText()).as(at).isEqualTo(expected.hasNonNull("group")
                    ? expected.path("group").asText() : expected.path("topic").asText());
            assertThat(block.path("questionType").asText()).as(at).isEqualTo(expected.path("answerType").asText());
            assertThat(block.path("questionCount").asInt()).as(at).isEqualTo(1);
            assertThat(block.path("positionRow").asBoolean()).as(at).isTrue();
            assertThat(quota(block, "byGrade")).as(at).isEqualTo(Map.of("G" + expected.path("grade").asInt(), 1));
            assertThat(quota(block, "byDifficulty")).as(at)
                    .isEqualTo(Map.of(expected.path("difficulty").asText(), 1));
            assertThat(rule).as(at).isNotNull();
            assertThat(rule.path("type").asText()).as(at).isEqualTo("SOURCE");
            assertThat(codes(rule)).as(at).isEqualTo(texts(expected.path("mapid")));
        }
    }

    @Test
    void mathSubjectIsTheCustomLayout() throws Exception {
        JsonNode section = section("TSA_SUBJECT_TOAN", "TOAN");
        assertThat(section.path("layoutMode").asText()).isEqualTo("CUSTOM");
        assertThat(section.path("mapidRules")).isEmpty();
        assertThat(list(section.path("blocks"))).extracting(b -> b.path("name").asText(),
                        b -> b.path("questionType").asText(), b -> b.path("questionCount").asInt())
                .containsExactly(tuple("Một lựa chọn", "SINGLE_CHOICE", 20), tuple("Điền đáp án", "SHORT_ANSWER", 11),
                        tuple("Đúng/Sai", "TRUE_FALSE", 7), tuple("Kéo thả", "MATCHING", 2));
        assertThat(quota(section, "byGrade")).isEqualTo(Map.of("G10", 6, "G11", 15, "G12", 19));
        assertThat(quota(section, "byDifficulty")).isEqualTo(Map.of("NB", 4, "TH", 17, "VD", 14, "VDC", 5));
        assertRequired(section);
    }

    @ParameterizedTest
    @ValueSource(strings = {"TSA_FULL", "TSA_PART_READING", "TSA_SUBJECT_VAN"})
    void readingMatchesTheTenPositions(String code) throws Exception {
        JsonNode expected = resource("reading-positions.json");
        JsonNode section = section(code, "VAN");
        assertThat(section.path("mapidMode").asText()).isEqualTo("MATRIX");
        assertThat(section.path("blocks")).hasSize(1);
        JsonNode block = section.path("blocks").get(0);
        assertThat(block.path("questionType").asText()).isEqualTo("QUESTION_SET");
        assertThat(block.path("setCount").asInt()).isEqualTo(expected.path("sets").asInt()).isEqualTo(2);
        assertThat(block.path("setSize").asInt()).isEqualTo(expected.path("setSize").asInt()).isEqualTo(10);
        assertThat(block.path("questionCount").asInt()).isEqualTo(20);
        assertThat(list(block.path("childConditions"))).extracting(c -> c.path("from").asInt(),
                        c -> c.path("to").asInt(), c -> c.path("label").asText(), c -> c.path("answerType").asText(),
                        c -> c.path("difficultyCode").asText(), c -> c.path("nodeIds").size())
                .containsExactlyElementsOf(list(expected.path("positions")).stream().map(p -> tuple(
                        p.path("position").asInt(), p.path("position").asInt(), p.path("skill").asText(),
                        p.path("answerType").asText(), p.path("difficulty").asText(), 0)).toList());
        assertThat(section.path("mapidRules")).hasSize(1);
        JsonNode rule = section.path("mapidRules").get(0);
        assertThat(rule.path("type").asText()).isEqualTo("SOURCE");
        assertThat(rule.path("groupId").asText()).isEqualTo(block.path("id").asText());
        assertThat(codes(rule)).containsExactly(resource("appendix-b.json").path("readingSource").asText());
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({
            "TSA_FULL,LY,11,14,5/5/4,3/5/6", "TSA_FULL,HOA,13,13,3/5/5,3/6/4", "TSA_FULL,SINH,11,13,3/3/7,3/6/4",
            "TSA_PART_SCIENCE,LY,11,14,5/5/4,3/5/6", "TSA_PART_SCIENCE,HOA,13,13,3/5/5,3/6/4",
            "TSA_PART_SCIENCE,SINH,11,13,3/3/7,3/6/4", "TSA_SUBJECT_LY,LY,11,14,5/5/4,3/5/6",
            "TSA_SUBJECT_HOA,HOA,13,13,3/5/5,3/6/4", "TSA_SUBJECT_SINH,SINH,11,13,3/3/7,3/6/4"})
    void scienceMatchesEveryCellOfAppendixB(String code, String subject, int rowCount, int questions, String grades,
            String levels) throws Exception {
        JsonNode section = section(code, subject);
        assertThat(section.path("mapidMode").asText()).isEqualTo("ALL");
        assertThat(section.path("mapidRules")).isEmpty();
        assertThat(section.path("blocks")).hasSize(1);
        JsonNode block = section.path("blocks").get(0);
        assertThat(block.path("questionType").asText()).isEqualTo("QUESTION_SET");
        assertThat(block.path("questionCount").asInt()).isEqualTo(questions);
        assertThat(block.path("setCountRange")).isEqualTo(mapper.readTree("{\"min\":3,\"max\":3}"));
        assertThat(block.path("setSizeRange")).isEqualTo(mapper.readTree("{\"min\":4,\"max\":5}"));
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

        List<JsonNode> expected = list(resource("appendix-b.json").path("rows")).stream()
                .filter(row -> subject.equals(row.path("subject").asText())).toList();
        assertThat(expected).hasSize(rowCount);
        assertThat(section.path("topicMatrix")).hasSize(rowCount);
        for (int i = 0; i < rowCount; i++) {
            JsonNode want = expected.get(i);
            JsonNode row = section.path("topicMatrix").get(i);
            String at = code + " " + want.path("topic").asText();
            assertThat(row.path("name").asText()).as(at).isEqualTo(want.path("topic").asText());
            assertThat(row.path("gradeCode").asText()).as(at).isEqualTo("G" + want.path("grade").asInt());
            assertThat(row.path("enforcement").asText()).as(at).isEqualTo("REQUIRED");
            assertThat(codes(row)).as(at).isEqualTo(texts(want.path("mapid")));
            Map<String, Integer> cells = new LinkedHashMap<>();
            row.path("cells").forEach(cell ->
                    cells.put(cell.path("difficultyCode").asText(), cell.path("count").asInt()));
            for (String level : List.of("NB", "TH", "VD")) {
                assertThat(cells.getOrDefault(level, 0)).as(at + " " + level).isEqualTo(want.path(level).asInt());
            }
            assertThat(cells.keySet()).as(at).isSubsetOf("NB", "TH", "VD");
        }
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
        // 27 dòng Một lựa chọn, Đúng/Sai mỗi mẫu Toán theo vị trí, 2 ở mẫu tùy chỉnh, 9 vị trí mỗi mẫu Đọc hiểu.
        assertThat(shaped).isEqualTo(2 * 27 + 2 + 3 * 9);
    }

    @Test
    void storedTemplatesHoldNoNodeOfAnyEnvironment() {
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM exam.exam_template t, jsonb_path_query(t.structure, '$.**.nodeIds[*]') n
                WHERE t.kind_code = 'TSA'""", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM exam.exam_template t, jsonb_path_query(t.structure, '$.**.unresolved[*]') n
                WHERE t.kind_code = 'TSA' AND coalesce(n->>'name', '') = ''""", Integer.class)).isZero();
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

    private static List<String> codes(JsonNode holder) {
        return list(holder.path("unresolved")).stream().map(node -> node.path("code").asText()).toList();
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
