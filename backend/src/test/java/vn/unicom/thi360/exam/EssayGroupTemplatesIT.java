package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * UNI-3254 AC-2 (ĐT 77), AC-3 (ĐT 78), AC-4 (ĐT 88 phần mẫu): các nhóm tự luận từng mang {@code omitted: true}
 * nay là nhóm bình thường trên DB chạy đủ chuỗi Flyway migration.
 */
@Transactional
class EssayGroupTemplatesIT extends AbstractIntegrationTest {
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager entityManager;

    /**
     * AC-2 (ĐT 77): bài tạo từ VSAT_SUBJECT_VAN có phần Viết 1 câu tự luận 30 điểm, max_score mẫu 150,
     * kiểm tra báo MANUAL_GRADING_REQUIRED (không báo hai mã cũ), sinh thử có câu tự luận.
     */
    @Test
    void vsatLiteratureTemplate() throws Exception {
        BigDecimal templateMaxScore = jdbc.queryForObject(
                "SELECT max_score FROM exam.exam_template WHERE code = 'VSAT_SUBJECT_VAN'", BigDecimal.class);
        assertThat(templateMaxScore).isEqualByComparingTo("150");

        ObjectNode createBody = mapper.createObjectNode()
                .put("kind", "VSAT")
                .put("scope", "SUBJECT")
                .put("subjectCode", "VAN")
                .put("name", "VSAT Văn AC-2")
                .put("code", "VSAT-VAN-" + UUID.randomUUID().toString().substring(0, 8))
                .put("durationMinutes", 90);
        JsonNode created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());

        assertThat(created.path("templateCode").asText()).isEqualTo("VSAT_SUBJECT_VAN");
        assertThat(created.path("maxScore").decimalValue()).isEqualByComparingTo("150");

        String examId = created.path("id").asText();
        String base = "/api/v1/admin/exams/" + examId;
        JsonNode structure = mapper.readTree(mockMvc.perform(get(base + "/structure")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        JsonNode parts = structure.path("parts");
        assertThat(parts).hasSize(4);
        JsonNode writingPart = parts.get(3);
        int partCount = writingPart.path("questionCount").asInt();
        if (partCount != 1) {
            throw new AssertionError("expected 1 essay question in part Viết but was " + partCount);
        }
        assertThat(writingPart.path("maxPoints").decimalValue()).isEqualByComparingTo("30");
        JsonNode essayBlock = writingPart.path("sections").get(0).path("blocks").get(0);
        assertThat(essayBlock.path("questionType").asText()).isEqualTo("ESSAY");
        assertThat(essayBlock.path("questionCount").asInt()).isEqualTo(1);
        assertThat(essayBlock.path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo("30");
        assertThat(essayBlock.has("omitted")).isFalse();

        JsonNode check = mapper.readTree(mockMvc.perform(post(base + "/check")
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        List<String> codes = check.path("groups").findValuesAsText("code");
        assertThat(codes).contains("MANUAL_GRADING_REQUIRED")
                .doesNotContain("OMITTED_GROUPS_PRESENT", "SCALE_INCLUDES_EXCLUDED_PART");

        // Ensure VSAT VAN bank has enough READY questions for preview generation across all 4 parts.
        ensureVsatVanPreviewBank();
        JsonNode preview = mapper.readTree(mockMvc.perform(post(base + "/preview")
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":1}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode previewParts = preview.path("paper").path("parts");
        assertThat(previewParts).hasSize(4);
        JsonNode previewWritingBlocks = previewParts.get(3).path("blocks");
        assertThat(previewWritingBlocks).isNotEmpty();
        assertThat(previewWritingBlocks.get(0).path("questionType").asText()).isEqualTo("ESSAY");
        assertThat(previewWritingBlocks.get(0).path("items")).hasSize(1);
    }

    /**
     * AC-3 (ĐT 78): bài từ SPT_MATH_2025 có nhóm "Tự luận" 3 câu ở Phần III, số câu phần cộng 3,
     * biểu điểm 1 điểm/câu sửa được; kết quả kiểm tra bằng bài dựng tay cùng cấu trúc và biểu điểm.
     */
    @Test
    void sptMathEqualsHandBuilt() throws Exception {
        ObjectNode createTemplate = mapper.createObjectNode()
                .put("kind", "SPT")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("name", "SPT Toán từ mẫu")
                .put("code", "SPT-TPL-" + UUID.randomUUID().toString().substring(0, 8))
                .put("durationMinutes", 90);
        JsonNode fromTemplate = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createTemplate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        assertThat(fromTemplate.path("templateCode").asText()).isEqualTo("SPT_MATH_2025");
        String templateExamId = fromTemplate.path("id").asText();
        String templateBase = "/api/v1/admin/exams/" + templateExamId;

        JsonNode tplStruct = mapper.readTree(mockMvc.perform(get(templateBase + "/structure")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode part3 = tplStruct.path("parts").get(2);
        assertThat(part3.path("questionCount").asInt()).isEqualTo(7);
        assertThat(part3.path("questionCountOnPaper").asInt()).isEqualTo(7);
        assertThat(part3.path("questionCountRequired").asInt()).isEqualTo(7);
        assertThat(fromTemplate.path("questionCount").asInt()).isEqualTo(25);
        JsonNode essayBlock = part3.path("sections").get(0).path("blocks").get(1);
        assertThat(essayBlock.path("name").asText()).isEqualTo("Tự luận");
        assertThat(essayBlock.path("questionType").asText()).isEqualTo("ESSAY");
        assertThat(essayBlock.path("questionCount").asInt()).isEqualTo(3);
        assertThat(essayBlock.has("omitted")).isFalse();

        // Biểu điểm hiện 1 điểm/câu và sửa được.
        JsonNode scoring = mapper.readTree(mockMvc.perform(get(templateBase + "/scoring")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode essayCell = findCell(scoring, "ESSAY");
        assertThat(essayCell).isNotNull();
        assertThat(essayCell.path("maxPerQuestion").decimalValue()).isEqualByComparingTo("1");

        ObjectNode editScoring = mapper.createObjectNode().put("expectedRevision", scoring.path("revision").asLong());
        ArrayNode overrides = (ArrayNode) scoring.path("overrides").deepCopy();
        overrides.addObject()
                .put("scope", "PART")
                .put("partId", essayCell.path("partId").asText())
                .put("subjectCode", "TOAN")
                .put("questionType", "ESSAY")
                .putObject("rule").put("mode", "MANUAL").put("points", 2);
        editScoring.set("overrides", overrides);
        JsonNode editedScoring = mapper.readTree(mockMvc.perform(put(templateBase + "/scoring")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(editScoring.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(findCell(editedScoring, "ESSAY").path("maxPerQuestion").decimalValue()).isEqualByComparingTo("2");

        // Khôi phục về mặc định 1 điểm/câu rồi so sánh kết quả kiểm tra với bài dựng tay cùng cấu trúc và biểu điểm.
        ObjectNode restoreScoring = mapper.createObjectNode()
                .put("expectedRevision", editedScoring.path("revision").asLong());
        restoreScoring.set("overrides", scoring.path("overrides"));
        mockMvc.perform(put(templateBase + "/scoring")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(restoreScoring.toString()))
                .andExpect(status().isOk());

        // Dựng tay một bài SPT Toán hoàn toàn độc lập (không nạp mẫu, không tạo scoring sheet từ TEMPLATE).
        UUID handId = UUID.randomUUID();
        UUID sptKindId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'SPT' AND group_id = '00000000-0000-7000-8100-000000000001'::uuid",
                UUID.class);
        UUID toanSubjectId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'TOAN' AND group_id = '00000000-0000-7000-8100-000000000002'::uuid",
                UUID.class);
        String handCode = "SPT-HAND-" + handId.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO exam.exam (id, code, code_normalized, name, kind_item_id, scope, subject_item_id,
                    template_code, build_mode, structure_year, matrix_year, years_confirmed, timing,
                    navigation_mode, duration_minutes, max_score, practice_scoring, status, check_status,
                    question_count, has_essay, has_english_option, combination_count, has_unpublished_changes, revision)
                VALUES (?, ?, ?, 'SPT Toán dựng tay', ?, 'SUBJECT', ?, NULL, 'STANDARD', 2025, 2025, true,
                    'SHARED', 'FREE', 90, 10, 'RAW', 'DRAFT', 'UNCHECKED', 0, false, false, 0, false, 0)
                """, handId, handCode, handCode.toLowerCase(java.util.Locale.ROOT), sptKindId, toanSubjectId);
        jdbc.update("""
                INSERT INTO exam.exam_structure (exam_id, parts, exam_quotas, structure_hash)
                VALUES (?, '{"parts":[]}'::jsonb, '[]'::jsonb, 'hand-empty')
                """, handId);
        entityManager.flush();
        entityManager.clear();

        String handBase = "/api/v1/admin/exams/" + handId;
        JsonNode handExam = mapper.readTree(mockMvc.perform(get(handBase).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(handExam.path("templateCode").isNull() || handExam.path("templateCode").isMissingNode())
                .as("hand-built exam must not reference a template").isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_scoring WHERE exam_id = ?",
                Integer.class, handId)).as("hand-built exam starts with no template scoring sheet").isZero();

        JsonNode handStructBefore = mapper.readTree(mockMvc.perform(get(handBase + "/structure")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        // Khai cấu trúc độc lập từ số liệu yêu cầu SPT Toán (không sao chép từ tplStruct).
        JsonNode handParts = mapper.readTree("""
                [
                  {"id":"hb-p1","order":1,"name":"Phần I · Trắc nghiệm","questionCount":16,"questionCountOnPaper":16,
                   "questionCountRequired":16,"maxPoints":4,"participation":{"mode":"ALL"},"options":[],
                   "sections":[{"id":"hb-s1","subjectCode":"TOAN","questionCount":16,"blocks":[
                     {"id":"hb-b1","name":"Một đáp án","questionType":"SINGLE_CHOICE","questionCount":16,
                      "requiredPointsPerQuestion":0.25}]}]},
                  {"id":"hb-p2","order":2,"name":"Phần II · Đúng/Sai","questionCount":2,"questionCountOnPaper":2,
                   "questionCountRequired":2,"maxPoints":2,"participation":{"mode":"ALL"},"options":[],
                   "sections":[{"id":"hb-s2","subjectCode":"TOAN","questionCount":2,"blocks":[
                     {"id":"hb-b2","name":"Đúng/Sai","questionType":"TRUE_FALSE","questionCount":2,
                      "requiredPointsPerQuestion":1,"itemShape":{"statements":4},
                      "expectedScoring":{"trueFalseMethod":"COUNT_TABLE","trueFalseTable":[0.1,0.25,0.5,1]}}]}]},
                  {"id":"hb-p3","order":3,"name":"Phần III · Trả lời ngắn","questionCount":7,"questionCountOnPaper":7,
                   "questionCountRequired":7,"maxPoints":4,"participation":{"mode":"ALL"},"options":[],
                   "sections":[{"id":"hb-s3","subjectCode":"TOAN","questionCount":7,"blocks":[
                     {"id":"hb-b3","name":"Trả lời ngắn","questionType":"SHORT_ANSWER","questionCount":4,
                      "requiredPointsPerQuestion":0.25},
                     {"id":"hb-b4","name":"Tự luận","questionType":"ESSAY","questionCount":3}]}]}
                ]
                """);
        ObjectNode handPut = mapper.createObjectNode()
                .put("expectedRevision", handStructBefore.path("revision").asLong());
        handPut.set("parts", handParts);
        handPut.putArray("examQuotas");
        mockMvc.perform(put(handBase + "/structure")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(handPut.toString()))
                .andExpect(status().isOk());

        // Khai và lưu biểu điểm độc lập cho bài dựng tay (không có nguồn TEMPLATE).
        JsonNode handScoringBefore = mapper.readTree(mockMvc.perform(get(handBase + "/scoring")
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(handScoringBefore.path("source").path("templateCode").isNull()
                || handScoringBefore.path("source").path("templateCode").isMissingNode())
                .as("hand-built scoring must have no TEMPLATE source").isTrue();
        ObjectNode handScoringPut = mapper.createObjectNode()
                .put("expectedRevision", handScoringBefore.path("revision").asLong());
        ArrayNode handOverrides = mapper.createArrayNode();
        handOverrides.addObject().put("scope", "PART").put("partId", "hb-p1").put("subjectCode", "TOAN")
                .put("questionType", "SINGLE_CHOICE")
                .putObject("rule").put("mode", "FIXED_POINTS").put("points", 0.25)
                .put("wrongPoints", 0).put("blankPoints", 0);
        ObjectNode tfRule = handOverrides.addObject().put("scope", "PART").put("partId", "hb-p2")
                .put("subjectCode", "TOAN").put("questionType", "TRUE_FALSE")
                .putObject("rule").put("mode", "COUNT_TABLE").put("blankPoints", 0);
        tfRule.putArray("levels").add(0).add(0.1).add(0.25).add(0.5).add(1);
        handOverrides.addObject().put("scope", "PART").put("partId", "hb-p3").put("subjectCode", "TOAN")
                .put("questionType", "SHORT_ANSWER")
                .putObject("rule").put("mode", "FIXED_POINTS").put("points", 0.25)
                .put("wrongPoints", 0).put("blankPoints", 0);
        handOverrides.addObject().put("scope", "PART").put("partId", "hb-p3").put("subjectCode", "TOAN")
                .put("questionType", "ESSAY")
                .putObject("rule").put("mode", "MANUAL").put("points", 1);
        handScoringPut.set("overrides", handOverrides);
        JsonNode handScoringSaved = mapper.readTree(mockMvc.perform(put(handBase + "/scoring")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(handScoringPut.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(handScoringSaved.path("examTotal").decimalValue()).isEqualByComparingTo("10");
        assertThat(findCell(handScoringSaved, "ESSAY").path("maxPerQuestion").decimalValue()).isEqualByComparingTo("1");

        JsonNode tplCheck = mapper.readTree(mockMvc.perform(post(templateBase + "/check")
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode handCheck = mapper.readTree(mockMvc.perform(post(handBase + "/check")
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        assertThat(tplCheck.path("status").asText()).isEqualTo(handCheck.path("status").asText());
        assertThat(tplCheck.path("totalPoints").decimalValue())
                .isEqualByComparingTo(handCheck.path("totalPoints").decimalValue());
        assertThat(codesBySeverity(tplCheck, "ERROR")).isEqualTo(codesBySeverity(handCheck, "ERROR"));
        assertThat(codesBySeverity(tplCheck, "WARNING")).isEqualTo(codesBySeverity(handCheck, "WARNING"));
    }

    /**
     * AC-4 (ĐT 88 phần mẫu): không mẫu nào còn khoá {@code "omitted"}; 16 mẫu từng có nhóm bỏ qua đều đã đưa
     * nhóm tự luận vào đề và cộng số câu mục/phần; {@code SP2E_VAN_OLD} max_score=10, {@code VSAT_SUBJECT_VAN}=150.
     */
    @Test
    void templatesHaveNoOmittedKey() throws Exception {
        Integer withOmitted = jdbc.queryForObject(
                "SELECT count(*) FROM exam.exam_template WHERE structure::text LIKE '%\"omitted\"%'", Integer.class);
        assertThat(withOmitted).isZero();

        assertThat(jdbc.queryForObject("SELECT max_score FROM exam.exam_template WHERE code = 'SP2E_VAN_OLD'",
                BigDecimal.class)).isEqualByComparingTo("10");
        assertThat(jdbc.queryForObject("SELECT max_score FROM exam.exam_template WHERE code = 'VSAT_SUBJECT_VAN'",
                BigDecimal.class)).isEqualByComparingTo("150");

        // 16 mẫu từng có nhóm bỏ qua -> tổng questionCountRequired sau khi cộng nhóm tự luận.
        Map<String, Integer> sixteenTemplates = Map.ofEntries(
                Map.entry("SP2E_VAN_2026", 22),
                Map.entry("SP2E_VAN_OLD", 31),
                Map.entry("SPT_MATH_2025", 25),
                Map.entry("SPT_LY_2025", 21),
                Map.entry("SPT_HOA_2025", 27),
                Map.entry("SPT_SINH_2025", 22),
                Map.entry("SPT_SU_2025", 25),
                Map.entry("SPT_DIA_2025", 20),
                Map.entry("SPT_ECON_LAW_2025", 21),
                Map.entry("SPT_TECH_INDUSTRY_2025", 24),
                Map.entry("SPT_TECH_AGRICULTURE_2025", 24),
                Map.entry("SPT_VAN_2025", 12),
                Map.entry("SPT_ANH_2025", 33),
                Map.entry("SPT_INFORMATICS_2025", 25),
                Map.entry("HSCA_SUBJECT_VAN", 22),
                Map.entry("VSAT_SUBJECT_VAN", 21));

        for (var entry : sixteenTemplates.entrySet()) {
            String code = entry.getKey();
            String json = jdbc.queryForObject(
                    "SELECT structure::text FROM exam.exam_template WHERE code = ?", String.class, code);
            assertThat(json).as(code).doesNotContain("\"omitted\"");
            JsonNode parts = mapper.readTree(json).path("parts");

            int totalPartRequired = 0;
            int activeEssayCount = 0;
            for (JsonNode part : parts) {
                totalPartRequired += part.path("questionCountRequired").asInt();
                for (JsonNode section : part.path("sections")) {
                    int blockSum = 0;
                    for (JsonNode block : section.path("blocks")) {
                        int count = block.hasNonNull("questionCount") ? block.path("questionCount").asInt()
                                : block.path("setCount").asInt() * block.path("setSize").asInt();
                        blockSum += count;
                        if ("ESSAY".equals(block.path("questionType").asText())) {
                            activeEssayCount += count;
                            assertThat(block.path("name").asText()).as("%s essay name", code)
                                    .doesNotContainIgnoringCase("tạm bỏ qua");
                        }
                    }
                    assertThat(section.path("questionCount").asInt())
                            .as("%s section %s questionCount", code, section.path("id").asText())
                            .isEqualTo(blockSum);
                }
            }
            assertThat(activeEssayCount).as("%s active essay questions", code).isPositive();
            assertThat(totalPartRequired).as("%s total questionCountRequired", code).isEqualTo(entry.getValue());
        }
    }

    private void ensureVsatVanPreviewBank() {
        UUID vanId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'VAN' AND group_id = '00000000-0000-7000-8100-000000000002'::uuid",
                UUID.class);
        UUID gradeId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'G12' AND group_id = '00000000-0000-7000-8100-000000000003'::uuid",
                UUID.class);
        UUID levelId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE code = 'TH' AND group_id = '00000000-0000-7000-8100-000000000004'::uuid",
                UUID.class);

        // 9 TRUE_FALSE (4 statements)
        for (int i = 0; i < 9; i++) {
            insertReadyQuestion(vanId, gradeId, levelId, "TRUE_FALSE", 6,
                    """
                    {"type":"TRUE_FALSE","scoringMethod":"COUNT_TABLE","scoreTable":[1,2,3,6],
                     "statements":[{"id":"a","content":"<p>A</p>","answer":true},
                                   {"id":"b","content":"<p>B</p>","answer":false},
                                   {"id":"c","content":"<p>C</p>","answer":true},
                                   {"id":"d","content":"<p>D</p>","answer":false}]}
                    """);
        }
        // 5 MATCHING (4 leftItems)
        for (int i = 0; i < 5; i++) {
            insertReadyQuestion(vanId, gradeId, levelId, "MATCHING", 6,
                    """
                    {"type":"MATCHING",
                     "leftItems":[{"id":"l1","content":"<p>1</p>"},{"id":"l2","content":"<p>2</p>"},
                                  {"id":"l3","content":"<p>3</p>"},{"id":"l4","content":"<p>4</p>"}],
                     "rightItems":[{"id":"r1","content":"<p>A</p>"},{"id":"r2","content":"<p>B</p>"},
                                   {"id":"r3","content":"<p>C</p>"},{"id":"r4","content":"<p>D</p>"}],
                     "pairs":[{"leftId":"l1","rightId":"r1"},{"leftId":"l2","rightId":"r2"},
                              {"leftId":"l3","rightId":"r3"},{"leftId":"l4","rightId":"r4"}]}
                    """);
        }
        // 2 QUESTION_SET (3 SINGLE_CHOICE children each)
        for (int s = 0; s < 2; s++) {
            UUID setId = UUID.randomUUID();
            String setCode = "AC2-VSAT-SET-" + setId.toString().substring(0, 8);
            jdbc.update("""
                    INSERT INTO questionbank.question (id, code, type, status, subject_item_id, grade_item_id,
                        level_item_id, current_version_no, points)
                    VALUES (?, ?, 'QUESTION_SET', 'READY', ?, ?, ?, 1, 18)
                    """, setId, setCode, vanId, gradeId, levelId);
            jdbc.update("""
                    INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                    VALUES (?, 1, '{"content":"<p>Ngữ liệu</p>","points":18,"body":{"type":"QUESTION_SET","passage":"<p>Ngữ liệu</p>"}}'::jsonb)
                    """, setId);
            for (int c = 0; c < 3; c++) {
                UUID childId = UUID.randomUUID();
                jdbc.update("""
                        INSERT INTO questionbank.question (id, code, type, status, parent_id, position,
                            subject_item_id, grade_item_id, level_item_id, current_version_no, points)
                        VALUES (?, ?, 'SINGLE_CHOICE', 'READY', ?, ?, ?, ?, ?, 1, 6)
                        """, childId, setCode + "-C" + c, setId, c, vanId, gradeId, levelId);
                jdbc.update("""
                        INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                        VALUES (?, 1, '{"content":"<p>Câu con</p>","points":6,"body":{"type":"SINGLE_CHOICE","options":[{"id":"a","content":"<p>A</p>","correct":true},{"id":"b","content":"<p>B</p>","correct":false},{"id":"c","content":"<p>C</p>","correct":false},{"id":"d","content":"<p>D</p>","correct":false}]}}'::jsonb)
                        """, childId);
            }
        }
        // 1 ESSAY
        insertReadyQuestion(vanId, gradeId, levelId, "ESSAY", 30,
                "{\"type\":\"ESSAY\",\"gradingGuide\":\"<p>Chấm tự luận</p>\",\"rubric\":[],\"wordLimit\":600}");
    }

    private void insertReadyQuestion(UUID subjectId, UUID gradeId, UUID levelId, String type, int points, String body) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO questionbank.question (id, code, type, status, subject_item_id, grade_item_id,
                    level_item_id, current_version_no, points)
                VALUES (?, ?, ?, 'READY', ?, ?, ?, 1, ?)
                """, id, "AC2-" + type + "-" + id.toString().substring(0, 8), type, subjectId, gradeId, levelId, points);
        jdbc.update("""
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                VALUES (?, 1, cast(? as jsonb))
                """, id, "{\"content\":\"<p>Nội dung</p>\",\"points\":" + points + ",\"body\":" + body + "}");
    }

    private static JsonNode findCell(JsonNode scoring, String questionType) {
        for (JsonNode cell : scoring.path("cells")) {
            if (questionType.equals(cell.path("questionType").asText())) return cell;
        }
        return null;
    }

    private static Set<String> codesBySeverity(JsonNode check, String severity) {
        List<String> out = new ArrayList<>();
        for (JsonNode group : check.path("groups")) {
            for (JsonNode issue : group.path("issues")) {
                if (severity.equals(issue.path("severity").asText())) {
                    out.add(issue.path("code").asText());
                }
            }
        }
        return out.stream().collect(Collectors.toSet());
    }
}
