package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * UNI-1744 v2: kiểm thử tích hợp API bước 3 Thiết lập điểm: bộ mặc định 10 loại đề, mẫu dùng lại BGD 2025,
 * ví dụ THPTQG Toán (3 + 4 + 3 = 10 với ghi đè TLN 0,5), sao chép quy tắc sang nhiều môn/phần, khôi phục,
 * chấm thử nhiều đáp án và phân quyền 403.
 */
class ExamScoringV2IT extends AbstractIntegrationTest {

    @Autowired
    private ObjectMapper mapper;

    @Test
    void thptqgMathExampleAndRestoreAndTrialAndPermissions() throws Exception {
        // Tạo bài THPTQG Toán từ mẫu chuẩn THPTQG_MATH_2025
        String code = "SCV2-" + UUID.randomUUID().toString().substring(0, 8);
        ObjectNode create = mapper.createObjectNode()
                .put("kind", "THPTQG")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", code)
                .put("name", "THPTQG Toán Scoring V2")
                .put("durationMinutes", 90);
        JsonNode created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String examId = created.path("id").asText();

        // Thiếu quyền EXAM.VIEW → 403
        mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser()))
                .andExpect(status().isForbidden());

        // Đọc bước 3: THPTQG Toán có 3 phần (3 + 4 + 3 = 10), chỉ Phần III Trả lời ngắn là ghi đè (0,5 vs mặc định 0,25)
        JsonNode scoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        assertThat(scoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(scoring.has("kindDefaultsStatus")).isFalse();
        assertThat(scoring.path("checks").has("conventionRuleCount")).isFalse();
        assertThat(scoring.path("checks").has("undefinedRuleCount")).isFalse();
        assertThat(scoring.path("kindDefaults").get(0).has("status")).isFalse();
        assertThat(scoring.path("kindDefaults").get(0).has("source")).isFalse();
        assertThat(scoring.path("cells").get(0).has("status")).isFalse();
        assertThat(scoring.path("cells").get(0).has("source")).isFalse();
        assertThat(scoring.path("units")).hasSize(1);
        assertThat(scoring.path("units").get(0).path("unitId").asText()).isEqualTo("TOAN");
        assertThat(scoring.path("units").get(0).path("name").asText()).isNotEqualTo("TOAN").isNotBlank();
        assertThat(scoring.path("examTotal").decimalValue()).isEqualByComparingTo("10");
        assertThat(scoring.path("examTargetScale").decimalValue()).isEqualByComparingTo("10");
        assertThat(scoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(scoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();
        assertThat(scoring.path("cells")).hasSize(3);
        // Quy tắc mặc định chỉ liệt kê đúng 3 dạng câu có trong cấu trúc THPTQG Toán (không hiện ESSAY).
        assertThat(scoring.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER");
        assertThat(scoring.path("cells").get(0).path("overridden").asBoolean()).isFalse();
        assertThat(scoring.path("cells").get(1).path("ruleTemplateCode").asText()).isEqualTo("TF_STAIRCASE_BGD_2025");
        assertThat(scoring.path("cells").get(2).path("overridden").asBoolean()).isTrue();
        assertThat(scoring.path("cells").get(2).path("maxPerQuestion").decimalValue()).isEqualByComparingTo("0.5");

        // Bỏ ghi đè Phần III → tổng còn 8,5/10 → scaleMatched = false, canCompleteStep3 = false
        ObjectNode removeOverride = mapper.createObjectNode()
                .put("expectedRevision", scoring.path("revision").asLong());
        removeOverride.putArray("overrides");
        JsonNode mismatched = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(removeOverride.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(mismatched.path("examTotal").decimalValue()).isEqualByComparingTo("8.5");
        assertThat(mismatched.path("checks").path("scaleMatched").asBoolean()).isFalse();
        assertThat(mismatched.path("checks").path("canCompleteStep3").asBoolean()).isFalse();

        // Khôi phục toàn bài (apply=false xem trước, apply=true áp dụng) → quay lại 10/10!
        ObjectNode restoreApply = mapper.createObjectNode()
                .put("expectedRevision", mismatched.path("revision").asLong())
                .put("scope", "EXAM")
                .put("apply", true);
        JsonNode restored = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/scoring/restore", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(restoreApply.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(restored.path("applied").asBoolean()).isTrue();
        assertThat(restored.path("scoring").path("examTotal").decimalValue()).isEqualByComparingTo("10");

        // Chấm thử trực tiếp câu nhiều đáp án (A, B, C với trừ 0,125/sai → 0,125)
        ObjectNode trial = mapper.createObjectNode();
        ObjectNode answer = trial.putArray("answers").addObject();
        answer.put("correctSelected", 2).put("wrongSelected", 1).put("totalCorrect", 2);
        ObjectNode rule = answer.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 0.25).put("blankPoints", 0);
        ObjectNode multi = rule.putObject("multiAnswer")
                .put("wrongPolicy", "DEDUCT_PER_WRONG").put("wrongPenalty", 0.125);
        multi.putObject("tables").putArray("2").add(0.125).add(0.25);

        JsonNode trialRes = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/scoring/trial", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trial.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(trialRes.path("total").decimalValue()).isEqualByComparingTo("0.125");

        // Thiếu quyền EXAM.MODIFY khi sửa mặc định loại đề → 403
        ObjectNode defaultReq = mapper.createObjectNode();
        defaultReq.putObject("rule").put("mode", "FIXED_POINTS").put("points", 0.25)
                .put("wrongPoints", 0).put("blankPoints", 0);
        mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/THPTQG/SINGLE_CHOICE")
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(defaultReq.toString()))
                .andExpect(status().isForbidden());

        // Sai phương thức cho dạng câu (COUNT_TABLE cho SINGLE_CHOICE) → 422
        ObjectNode badModeReq = mapper.createObjectNode();
        badModeReq.putObject("rule").put("mode", "COUNT_TABLE").putArray("levels").add(0).add(1);
        mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/THPTQG/SINGLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badModeReq.toString()))
                .andExpect(status().isUnprocessableEntity());

        // Gắn mẫu TRUE_FALSE cho SINGLE_CHOICE → 422
        ObjectNode badTplReq = mapper.createObjectNode()
                .put("ruleTemplateCode", "TF_STAIRCASE_BGD_2025");
        mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/THPTQG/SINGLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badTplReq.toString()))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void vactFixedPointsAndCopyUnitAndSharedTemplatePropagation() throws Exception {
        // 1. V-ACT: setupMode = BY_SUBJECT (4 môn × 300 = 1200)
        ObjectNode vactCreate = mapper.createObjectNode()
                .put("kind", "VACT")
                .put("scope", "FULL")
                .put("code", "VACTV2-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "V-ACT Scoring V2")
                .put("durationMinutes", 150);
        JsonNode vactCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(vactCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String vactId = vactCreated.path("id").asText();

        JsonNode vactScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", vactId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(vactScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(vactScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(vactScoring.path("checks").path("questionCountMatched").asBoolean()).isTrue();
        assertThat(vactScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();
        assertThat(vactScoring.path("examTotal").decimalValue()).isEqualByComparingTo("1200");
        assertThat(vactScoring.path("examTargetScale").decimalValue()).isEqualByComparingTo("1200");
        assertThat(vactScoring.path("units")).hasSize(4);
        assertThat(vactScoring.path("units")).extracting(n -> n.path("unitId").asText())
                .containsExactly("VIETNAMESE", "ANH", "TOAN", "SCIENTIFIC_THINKING");
        assertThat(vactScoring.path("units").get(0).path("actualTotal").decimalValue()).isEqualByComparingTo("300");
        assertThat(vactScoring.path("units").get(0).path("targetScale").decimalValue()).isEqualByComparingTo("300");
        assertThat(vactScoring.path("units").get(0).has("irt")).isFalse();
        assertThat(vactScoring.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE");
        assertThat(vactScoring.path("kindDefaults").get(0).path("rule").path("mode").asText())
                .isEqualTo("FIXED_POINTS");
        assertThat(vactScoring.path("kindDefaults").get(0).path("rule").path("points").decimalValue())
                .isEqualByComparingTo("10");

        // 2. Sao chép quy tắc sang môn khác (copy-unit) trên V-ACT: ghi đè VIETNAMESE sang 12đ rồi sao chép sang ANH
        String vactPart1Id = vactScoring.path("cells").get(0).path("partId").asText();
        ObjectNode vactOvReq = mapper.createObjectNode()
                .put("expectedRevision", vactScoring.path("revision").asLong());
        vactOvReq.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", vactPart1Id)
                .put("subjectCode", "VIETNAMESE")
                .put("questionType", "SINGLE_CHOICE")
                .putObject("rule").put("mode", "FIXED_POINTS").put("points", 12).put("wrongPoints", 0).put("blankPoints", 0);
        JsonNode vactAfterOv = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", vactId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(vactOvReq.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        ObjectNode copyReq = mapper.createObjectNode()
                .put("expectedRevision", vactAfterOv.path("revision").asLong())
                .put("sourceUnitId", "VIETNAMESE");
        copyReq.putArray("targetUnitIds").add("ANH");
        JsonNode copied = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/scoring/copy-unit", vactId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(copyReq.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(copied.path("examId").asText()).isEqualTo(vactId);
        assertThat(copied.path("units").get(1).path("actualTotal").decimalValue()).isEqualByComparingTo("360");
        assertThat(copied.path("units").get(2).path("actualTotal").decimalValue()).isEqualByComparingTo("300");

        // 3. Đề SPT + THPTQG đều trỏ về mẫu dùng lại TF_STAIRCASE_BGD_2025
        ObjectNode sptCreate = mapper.createObjectNode()
                .put("kind", "SPT")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", "SPTV2-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "SPT Toán Scoring V2")
                .put("durationMinutes", 90);
        JsonNode sptCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(sptCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode sptScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", sptCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        // SPT Toán giữ nguyên thang từ cấu trúc (không ép về 10)
        assertThat(sptScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        boolean hasBgdTemplate = false;
        for (JsonNode kd : sptScoring.path("kindDefaults")) {
            if ("TRUE_FALSE".equals(kd.path("questionType").asText())) {
                hasBgdTemplate = "TF_STAIRCASE_BGD_2025".equals(kd.path("ruleTemplateCode").asText());
            }
        }
        assertThat(hasBgdTemplate).isTrue();

        // 4. H-SCA Tiếng Anh (Lead chốt #7): Nghe (35) & Đọc (40) tách 2 phần riêng, không gộp tổng hay quy về thang 10
        ObjectNode hscaAnhCreate = mapper.createObjectNode()
                .put("kind", "HSCA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "ANH")
                .put("code", "HSCAANH-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "H-SCA Tiếng Anh Scoring V2")
                .put("durationMinutes", 90);
        JsonNode hscaAnhCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hscaAnhCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode hscaAnhScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", hscaAnhCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(hscaAnhScoring.path("setupMode").asText()).isEqualTo("BY_PART");
        assertThat(hscaAnhScoring.path("units")).hasSize(2);
        assertThat(hscaAnhScoring.path("units").get(0).path("name").asText()).isEqualTo("Nghe");
        assertThat(hscaAnhScoring.path("units").get(0).path("actualTotal").decimalValue()).isEqualByComparingTo("35");
        assertThat(hscaAnhScoring.path("units").get(0).path("targetScale").decimalValue()).isEqualByComparingTo("35");
        assertThat(hscaAnhScoring.path("units").get(1).path("name").asText()).isEqualTo("Đọc");
        assertThat(hscaAnhScoring.path("units").get(1).path("actualTotal").decimalValue()).isEqualByComparingTo("40");
        assertThat(hscaAnhScoring.path("units").get(1).path("targetScale").decimalValue()).isEqualByComparingTo("40");
        assertThat(hscaAnhScoring.path("examTotal").isNull()).isTrue();
        assertThat(hscaAnhScoring.path("examTargetScale").isNull()).isTrue();
        assertThat(hscaAnhScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(hscaAnhScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();
    }

    @Test
    void thptqgLiteratureCheckHasNoPointsMismatchAndPartTotalTrialSumsToExactTen() throws Exception {
        // 1. Tạo bài THPTQG Ngữ văn từ mẫu THPTQG_LITERATURE_2025 (10đ / 7 câu tự luận — PART_TOTAL chia không hết).
        ObjectNode createLit = mapper.createObjectNode()
                .put("kind", "THPTQG")
                .put("scope", "SUBJECT")
                .put("subjectCode", "VAN")
                .put("code", "SCV2-LIT-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "THPTQG Ngữ văn PART_TOTAL")
                .put("durationMinutes", 120);
        JsonNode litCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createLit.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String litExamId = litCreated.path("id").asText();

        // Cấu trúc giữ nguyên điểm từng khối 0.8 / 2 / 4 (không bị san phẳng thành 1.428571).
        JsonNode litStruct = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", litExamId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode litBlocks = litStruct.path("parts").get(0).path("sections").get(0).path("blocks");
        assertThat(litBlocks.get(0).path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo("0.8");
        assertThat(litBlocks.get(1).path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo("2");
        assertThat(litBlocks.get(2).path("requiredPointsPerQuestion").decimalValue()).isEqualByComparingTo("4");

        // Bước 3 trả blockPoints thực tế 0.8 / 2 / 4, tổng 10, scaleMatched = true.
        JsonNode litScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", litExamId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode litCell = litScoring.path("cells").get(0);
        assertThat(litCell.path("cellMax").decimalValue()).isEqualByComparingTo("10");
        assertThat(litCell.path("blockPoints")).hasSize(3);
        assertThat(litCell.path("blockPoints").get(0).path("pointsPerQuestion").decimalValue()).isEqualByComparingTo("0.8");
        assertThat(litCell.path("blockPoints").get(1).path("pointsPerQuestion").decimalValue()).isEqualByComparingTo("2");
        assertThat(litCell.path("blockPoints").get(2).path("pointsPerQuestion").decimalValue()).isEqualByComparingTo("4");
        assertThat(litScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        JsonNode check = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", litExamId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(check.path("totalPoints").decimalValue()).isEqualByComparingTo("10");
        for (JsonNode group : check.path("groups")) {
            if ("POINTS".equals(group.path("group").asText())) {
                assertThat(group.path("status").asText()).isEqualTo("PASS");
                assertThat(group.path("issues")).isEmpty();
            }
        }

        // Đổi tổng điểm phần Ngữ văn từ 10 sang 12 -> hệ thống mới chia đều 12/7 cho cả 3 khối.
        String litPartId = litStruct.path("parts").get(0).path("id").asText();
        ObjectNode updateLit12 = mapper.createObjectNode()
                .put("expectedRevision", litScoring.path("revision").asLong());
        ObjectNode litOv12 = updateLit12.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", litPartId)
                .put("subjectCode", "VAN")
                .put("questionType", "ESSAY")
                .put("inputMode", "PART_TOTAL")
                .put("partTotal", 12);
        litOv12.putObject("rule").put("mode", "MANUAL");
        JsonNode litScoring12 = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", litExamId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateLit12.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(litScoring12.path("cells").get(0).path("blockPoints")).isEmpty();
        assertThat(litScoring12.path("cells").get(0).path("cellMax").decimalValue()).isEqualByComparingTo("12");
        JsonNode litStruct12 = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", litExamId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode litBlocks12 = litStruct12.path("parts").get(0).path("sections").get(0).path("blocks");
        assertThat(litBlocks12.get(0).path("requiredPointsPerQuestion").decimalValue())
                .isEqualByComparingTo("1.7142857143");
        assertThat(litBlocks12.get(1).path("requiredPointsPerQuestion").decimalValue())
                .isEqualByComparingTo("1.7142857143");
        assertThat(litBlocks12.get(2).path("requiredPointsPerQuestion").decimalValue())
                .isEqualByComparingTo("1.7142857143");

        // 2. Chấm thử ô PART_TOTAL 10đ / 7 câu trắc nghiệm đủ 7 câu đúng phải ra đúng 10 (không 9.999997).
        ObjectNode createMcq = mapper.createObjectNode()
                .put("kind", "THPTQG")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", "SCV2-PT7-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "PART_TOTAL 10/7 Trial")
                .put("durationMinutes", 90);
        JsonNode mcqCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createMcq.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String mcqExamId = mcqCreated.path("id").asText();
        JsonNode mcqStruct = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", mcqExamId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String part1Id = mcqStruct.path("parts").get(0).path("id").asText();
        String section1Id = mcqStruct.path("parts").get(0).path("sections").get(0).path("id").asText();
        String block1Id = mcqStruct.path("parts").get(0).path("sections").get(0).path("blocks").get(0).path("id").asText();

        // Chỉnh cấu trúc về 1 phần 7 câu SINGLE_CHOICE thang 10 để kiểm PART_TOTAL 10/7.
        ObjectNode structPut = mapper.createObjectNode()
                .put("expectedRevision", mcqStruct.path("revision").asLong());
        var partsArr = structPut.putArray("parts");
        ObjectNode p1 = partsArr.addObject()
                .put("id", part1Id).put("order", 1).put("name", "Phần I")
                .put("durationMinutes", 90).put("questionCount", 7).put("maxPoints", 10);
        var secsArr = p1.putArray("sections");
        ObjectNode s1 = secsArr.addObject().put("id", section1Id).put("subjectCode", "TOAN").put("questionCount", 7);
        s1.putArray("blocks").addObject()
                .put("id", block1Id).put("questionType", "SINGLE_CHOICE").put("questionCount", 7);
        JsonNode savedStruct = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", mcqExamId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(structPut.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        JsonNode scoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", mcqExamId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String cellKey = scoring.path("cells").get(0).path("cellKey").asText();

        ObjectNode updateScoring = mapper.createObjectNode()
                .put("expectedRevision", scoring.path("revision").asLong());
        ObjectNode ov = updateScoring.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", part1Id)
                .put("subjectCode", "TOAN")
                .put("questionType", "SINGLE_CHOICE")
                .put("inputMode", "PART_TOTAL")
                .put("partTotal", 10);
        ov.putObject("rule").put("mode", "FIXED_POINTS").put("wrongPoints", 0).put("blankPoints", 0);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", mcqExamId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(updateScoring.toString()))
                .andExpect(status().isOk());

        ObjectNode trialReq = mapper.createObjectNode();
        var answers = trialReq.putArray("answers");
        for (int i = 0; i < 7; i++) {
            answers.addObject().put("cellKey", cellKey).put("units", 1).put("correctUnits", 1);
        }
        JsonNode trialRes = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/scoring/trial", mcqExamId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(trialReq.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());

        assertThat(trialRes.path("total").decimalValue()).isEqualByComparingTo("10");
        assertThat(trialRes.path("total").asText()).isEqualTo("10");
        assertThat(trialRes.path("max").decimalValue()).isEqualByComparingTo("10");
        assertThat(trialRes.path("max").asText()).isEqualTo("10");
    }

    @Test
    void kindDefaultsFollowStructureChangesIncludingBranchesAndRejectIrtMode() throws Exception {
        // 1. Tạo đề THPTQG Toán (SINGLE_CHOICE, TRUE_FALSE, SHORT_ANSWER; không có ESSAY).
        ObjectNode create = mapper.createObjectNode()
                .put("kind", "THPTQG")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", "SCV2-DYN-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "Dynamic Kind Defaults")
                .put("durationMinutes", 90);
        JsonNode created = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(create.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        String examId = created.path("id").asText();

        JsonNode initialScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(initialScoring.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER");

        // 1b. Thêm khối ESSAY với ghi đè riêng 2,5 đ, tắt tạm (omitted=true) -> ẩn khỏi kindDefaults, không chặn lưu;
        // bật lại (omitted=false) -> giữ nguyên ghi đè 2,5 đ.
        JsonNode structBeforeEssay = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String part1IdForEssay = structBeforeEssay.path("parts").get(0).path("id").asText();
        ObjectNode addEssayStruct = mapper.createObjectNode()
                .put("expectedRevision", structBeforeEssay.path("revision").asLong());
        var withEssayParts = structBeforeEssay.path("parts").deepCopy();
        ((com.fasterxml.jackson.databind.node.ArrayNode) withEssayParts.get(0).path("sections").get(0).path("blocks"))
                .addObject()
                .put("id", "b-essay-toggle")
                .put("name", "Tự luận phụ")
                .put("questionType", "ESSAY")
                .put("questionCount", 1);
        addEssayStruct.set("parts", withEssayParts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(addEssayStruct.toString()))
                .andExpect(status().isOk());

        JsonNode withEssayScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(withEssayScoring.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .contains("ESSAY");
        ObjectNode saveEssayOverride = mapper.createObjectNode()
                .put("expectedRevision", withEssayScoring.path("revision").asLong());
        var essayOverrides = ((com.fasterxml.jackson.databind.node.ArrayNode) withEssayScoring.path("overrides").deepCopy());
        essayOverrides.addObject()
                .put("scope", "PART")
                .put("partId", part1IdForEssay)
                .put("subjectCode", "TOAN")
                .put("questionType", "ESSAY")
                .putObject("rule").put("mode", "MANUAL").put("points", 2.5);
        saveEssayOverride.set("overrides", essayOverrides);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveEssayOverride.toString()))
                .andExpect(status().isOk());

        // Tắt tạm khối ESSAY (omitted=true) -> ESSAY biến mất khỏi kindDefaults, lưu biểu điểm bình thường.
        JsonNode structBeforeOmit = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        ObjectNode omitEssay = mapper.createObjectNode()
                .put("expectedRevision", structBeforeOmit.path("revision").asLong());
        var omitParts = structBeforeOmit.path("parts").deepCopy();
        var p1Blocks = omitParts.get(0).path("sections").get(0).path("blocks");
        ((ObjectNode) p1Blocks.get(p1Blocks.size() - 1)).put("omitted", true);
        omitEssay.set("parts", omitParts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(omitEssay.toString()))
                .andExpect(status().isOk());

        JsonNode whileOmitted = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(whileOmitted.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE", "TRUE_FALSE", "SHORT_ANSWER");
        ObjectNode saveWhileOmitted = mapper.createObjectNode()
                .put("expectedRevision", whileOmitted.path("revision").asLong());
        saveWhileOmitted.set("overrides", whileOmitted.path("overrides"));
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveWhileOmitted.toString()))
                .andExpect(status().isOk());

        // Bật lại khối ESSAY (omitted=false) -> ghi đè 2,5 đ/câu vẫn còn nguyên.
        JsonNode structToReEnable = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        ObjectNode reEnableEssay = mapper.createObjectNode()
                .put("expectedRevision", structToReEnable.path("revision").asLong());
        var reEnableParts = structToReEnable.path("parts").deepCopy();
        var reBlocks = reEnableParts.get(0).path("sections").get(0).path("blocks");
        ((ObjectNode) reBlocks.get(reBlocks.size() - 1)).put("omitted", false);
        reEnableEssay.set("parts", reEnableParts);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(reEnableEssay.toString()))
                .andExpect(status().isOk());

        JsonNode afterReEnable = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(afterReEnable.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .contains("ESSAY");
        JsonNode essayCell = null;
        for (JsonNode c : afterReEnable.path("cells")) {
            if ("ESSAY".equals(c.path("questionType").asText())) essayCell = c;
        }
        assertThat(essayCell).isNotNull();
        assertThat(essayCell.path("overridden").asBoolean()).isTrue();
        assertThat(essayCell.path("maxPerQuestion").decimalValue()).isEqualByComparingTo("2.5");

        // 2. Bỏ Phần III (SHORT_ANSWER) và bỏ khối ESSAY phụ ở bước 2 -> quy tắc mặc định và ghi đè của SHORT_ANSWER/ESSAY biến mất.
        JsonNode struct = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        ObjectNode removeShortAnswer = mapper.createObjectNode()
                .put("expectedRevision", struct.path("revision").asLong());
        var parts = removeShortAnswer.putArray("parts");
        var p1Clean = struct.path("parts").get(0).deepCopy();
        var p1CleanBlocks = (com.fasterxml.jackson.databind.node.ArrayNode) p1Clean.path("sections").get(0).path("blocks");
        p1CleanBlocks.remove(p1CleanBlocks.size() - 1);
        parts.add(p1Clean);
        parts.add(struct.path("parts").get(1));
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(removeShortAnswer.toString()))
                .andExpect(status().isOk());

        JsonNode afterRemove = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(afterRemove.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE", "TRUE_FALSE");
        assertThat(afterRemove.path("overrides")).isEmpty();

        // Gửi kèm ghi đè cũ của loại câu đã bị bỏ khỏi cấu trúc (dù rule thiếu giá trị) không chặn lưu.
        String part1Id = struct.path("parts").get(0).path("id").asText();
        ObjectNode saveWithStale = mapper.createObjectNode()
                .put("expectedRevision", afterRemove.path("revision").asLong());
        ObjectNode staleOv = saveWithStale.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", part1Id)
                .put("subjectCode", "TOAN")
                .put("questionType", "SHORT_ANSWER");
        staleOv.putObject("rule").put("mode", "FIXED_POINTS");
        JsonNode savedClean = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(saveWithStale.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(savedClean.path("overrides")).isEmpty();

        // 3. Từ chối chế độ IRT ở cả API cập nhật mặc định loại đề lẫn API lưu biểu điểm.
        ObjectNode irtDefaultReq = mapper.createObjectNode();
        irtDefaultReq.putObject("rule").put("mode", "IRT").put("partMaxPoints", 300);
        mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/VACT/SINGLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(irtDefaultReq.toString()))
                .andExpect(status().isBadRequest());

        ObjectNode irtScoringReq = mapper.createObjectNode()
                .put("expectedRevision", savedClean.path("revision").asLong());
        ObjectNode irtOv = irtScoringReq.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", part1Id)
                .put("subjectCode", "TOAN")
                .put("questionType", "SINGLE_CHOICE");
        irtOv.putObject("rule").put("mode", "IRT").put("partMaxPoints", 300);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(irtScoringReq.toString()))
                .andExpect(status().isBadRequest());

        // 4. Đề có nhánh tự chọn (Tin học THPTQG): lấy đủ dạng câu từ cả phần chung và nhánh, bỏ dạng không có.
        ObjectNode tinCreate = mapper.createObjectNode()
                .put("kind", "THPTQG")
                .put("scope", "SUBJECT")
                .put("subjectCode", "INFORMATICS")
                .put("code", "SCV2-TIN-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "THPTQG Tin hoc branches")
                .put("durationMinutes", 50);
        JsonNode tinCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(tinCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode tinScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", tinCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(tinScoring.path("kindDefaults")).extracting(n -> n.path("questionType").asText())
                .containsExactly("SINGLE_CHOICE", "TRUE_FALSE");
    }

    @Test
    void multiAnswerRejectsIgnoreAndInvalidPenaltyAndOptionalBranchExamsMatchScale() throws Exception {
        // 1. Chính sách IGNORE bị từ chối (400) ở mặc định loại đề
        ObjectNode ignoreReq = mapper.createObjectNode();
        ObjectNode ignoreRule = ignoreReq.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 0.25).put("blankPoints", 0);
        ObjectNode ignoreMa = ignoreRule.putObject("multiAnswer").put("wrongPolicy", "IGNORE");
        ignoreMa.putObject("tables").putArray("2").add(0.125).add(0.25);
        mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/SP2E/MULTIPLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ignoreReq.toString()))
                .andExpect(status().isBadRequest());

        // 2. DEDUCT_PER_WRONG với X = 0 → 422 SCORING_MULTI_PENALTY_NOT_POSITIVE
        ObjectNode zeroPenReq = mapper.createObjectNode();
        ObjectNode zeroPenRule = zeroPenReq.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 0.25).put("blankPoints", 0);
        ObjectNode zeroPenMa = zeroPenRule.putObject("multiAnswer")
                .put("wrongPolicy", "DEDUCT_PER_WRONG").put("wrongPenalty", 0);
        zeroPenMa.putObject("tables").putArray("2").add(0.125).add(0.25);
        JsonNode zeroPenErr = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/SP2E/MULTIPLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(zeroPenReq.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString());
        assertThat(zeroPenErr.path("fieldErrors").toString()).contains("SCORING_MULTI_PENALTY_NOT_POSITIVE");

        // 3. DEDUCT_PER_WRONG với X = 0.5 > max 0.25 → 422 SCORING_MULTI_PENALTY_EXCEEDS_MAX
        ObjectNode highPenReq = mapper.createObjectNode();
        ObjectNode highPenRule = highPenReq.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 0.25).put("blankPoints", 0);
        ObjectNode highPenMa = highPenRule.putObject("multiAnswer")
                .put("wrongPolicy", "DEDUCT_PER_WRONG").put("wrongPenalty", 0.5);
        highPenMa.putObject("tables").putArray("2").add(0.125).add(0.25);
        JsonNode highPenErr = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/scoring-defaults/SP2E/MULTIPLE_CHOICE")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(highPenReq.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString());
        assertThat(highPenErr.path("fieldErrors").toString()).contains("SCORING_MULTI_PENALTY_EXCEEDS_MAX");

        // 4. Đề BCA FULL tạo mới: BY_SUBJECT với 8 môn (VAN 25, TOAN 35, SU 10, ANH 15, LY/HOA/SINH/DIA 15), tổng 100/100
        ObjectNode bcaCreate = mapper.createObjectNode()
                .put("kind", "BCA")
                .put("scope", "FULL")
                .put("code", "SCV2-BCA-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "BCA Optional Pool Check")
                .put("durationMinutes", 180);
        JsonNode bcaCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bcaCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode bcaScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", bcaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(bcaScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(bcaScoring.path("units")).extracting(n -> n.path("unitId").asText())
                .containsExactly("VAN", "TOAN", "SU", "ANH", "LY", "HOA", "SINH", "DIA");
        assertThat(bcaScoring.path("units").get(4).path("questionCount").asInt()).isEqualTo(15);
        assertThat(bcaScoring.path("units").get(4).path("actualTotal").decimalValue()).isEqualByComparingTo("15");
        assertThat(bcaScoring.path("units").get(4).path("targetScale").decimalValue()).isEqualByComparingTo("15");
        assertThat(bcaScoring.path("units").get(4).path("scaleMatch").asBoolean()).isTrue();
        assertThat(bcaScoring.path("examTotal").decimalValue()).isEqualByComparingTo("100");
        assertThat(bcaScoring.path("examTargetScale").decimalValue()).isEqualByComparingTo("100");
        assertThat(bcaScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(bcaScoring.path("checks").path("questionCountMatched").asBoolean()).isTrue();
        assertThat(bcaScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        // 5. Đề HSA FULL tạo mới: BY_SUBJECT với 8 môn (TOAN 50, VAN 50, LY/HOA/SINH/SU/DIA 17, ANH 50), tổng 150/150
        ObjectNode hsaCreate = mapper.createObjectNode()
                .put("kind", "HSA")
                .put("scope", "FULL")
                .put("code", "SCV2-HSA-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "HSA Optional Branch Check")
                .put("durationMinutes", 195);
        JsonNode hsaCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hsaCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode hsaScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", hsaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(hsaScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(hsaScoring.path("units")).extracting(n -> n.path("unitId").asText())
                .containsExactly("TOAN", "VAN", "LY", "HOA", "SINH", "SU", "DIA", "ANH");
        assertThat(hsaScoring.path("units").get(2).path("questionCount").asInt()).isEqualTo(17);
        assertThat(hsaScoring.path("units").get(2).path("actualTotal").decimalValue()).isEqualByComparingTo("17");
        assertThat(hsaScoring.path("units").get(2).path("targetScale").decimalValue()).isEqualByComparingTo("17");
        assertThat(hsaScoring.path("units").get(7).path("questionCount").asInt()).isEqualTo(50);
        assertThat(hsaScoring.path("units").get(7).path("actualTotal").decimalValue()).isEqualByComparingTo("50");
        assertThat(hsaScoring.path("units").get(7).path("targetScale").decimalValue()).isEqualByComparingTo("50");
        assertThat(hsaScoring.path("examTotal").decimalValue()).isEqualByComparingTo("150");
        assertThat(hsaScoring.path("examTargetScale").decimalValue()).isEqualByComparingTo("150");
        assertThat(hsaScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(hsaScoring.path("checks").path("questionCountMatched").asBoolean()).isTrue();
        assertThat(hsaScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        // 5b. Đề QDA FULL + TSA FULL + VSAT + SP2E: kiểm danh sách môn và tổng khớp thang
        ObjectNode qdaCreate = mapper.createObjectNode()
                .put("kind", "QDA").put("scope", "FULL")
                .put("code", "SCV2-QDA-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "QDA Subject List Check").put("durationMinutes", 195);
        JsonNode qdaCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(qdaCreate.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        JsonNode qdaScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", qdaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(qdaScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(qdaScoring.path("units")).extracting(n -> n.path("unitId").asText())
                .containsExactly("TOAN", "VAN", "LY", "HOA", "SINH", "SU", "DIA", "ANH");
        assertThat(qdaScoring.path("examTotal").decimalValue()).isEqualByComparingTo("150");
        assertThat(qdaScoring.path("examTargetScale").decimalValue()).isEqualByComparingTo("150");
        assertThat(qdaScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(qdaScoring.path("checks").path("questionCountMatched").asBoolean()).isTrue();
        assertThat(qdaScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        ObjectNode tsaCreate = mapper.createObjectNode()
                .put("kind", "TSA").put("scope", "FULL")
                .put("code", "SCV2-TSA-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "TSA Subject List Check").put("durationMinutes", 150);
        JsonNode tsaCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(tsaCreate.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        JsonNode tsaScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", tsaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(tsaScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(tsaScoring.path("units")).extracting(n -> n.path("unitId").asText())
                .containsExactly("TOAN", "VAN", "LY", "HOA", "SINH");
        assertThat(tsaScoring.path("examTotal").decimalValue()).isEqualByComparingTo("100");
        assertThat(tsaScoring.path("checks").path("scaleMatched").asBoolean()).isTrue();
        assertThat(tsaScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        ObjectNode vsatCreate = mapper.createObjectNode()
                .put("kind", "VSAT").put("scope", "SUBJECT").put("subjectCode", "TOAN")
                .put("code", "SCV2-VSAT-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "VSAT Subject Check").put("durationMinutes", 90);
        JsonNode vsatCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(vsatCreate.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        JsonNode vsatScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", vsatCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(vsatScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(vsatScoring.path("units")).extracting(n -> n.path("unitId").asText()).containsExactly("TOAN");
        assertThat(vsatScoring.path("examTotal").decimalValue()).isEqualByComparingTo("150");
        assertThat(vsatScoring.path("checks").path("canCompleteStep3").asBoolean()).isTrue();

        ObjectNode sp2eCreate = mapper.createObjectNode()
                .put("kind", "SP2E").put("scope", "SUBJECT").put("subjectCode", "TOAN")
                .put("code", "SCV2-SP2E-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "SP2E Subject Check").put("durationMinutes", 90);
        JsonNode sp2eCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(sp2eCreate.toString()))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        JsonNode sp2eScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", sp2eCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(sp2eScoring.path("setupMode").asText()).isEqualTo("BY_SUBJECT");
        assertThat(sp2eScoring.path("units")).extracting(n -> n.path("unitId").asText()).containsExactly("TOAN");
        assertThat(sp2eScoring.path("blocking").asBoolean()).isTrue();
        assertThat(sp2eScoring.path("checks").path("allTypesHaveRules").asBoolean()).isFalse();

        // Kiểm tra migration đã gỡ cờ nonNegative khỏi mặc định HSCA MULTIPLE_CHOICE
        ObjectNode hscaCreate = mapper.createObjectNode()
                .put("kind", "HSCA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("code", "SCV2-HSCA-" + UUID.randomUUID().toString().substring(0, 6))
                .put("name", "HSCA Multi Check")
                .put("durationMinutes", 90);
        JsonNode hscaCreated = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(hscaCreate.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        JsonNode hscaScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        JsonNode hscaMultiDefault = null;
        for (JsonNode kd : hscaScoring.path("kindDefaults")) {
            if ("MULTIPLE_CHOICE".equals(kd.path("questionType").asText())) hscaMultiDefault = kd;
        }
        assertThat(hscaMultiDefault).isNotNull();
        assertThat(hscaMultiDefault.path("rule").path("multiAnswer").has("nonNegative")).isFalse();
        assertThat(hscaMultiDefault.path("rule").path("multiAnswer").path("wrongPolicy").asText())
                .isEqualTo("ZERO_QUESTION");

        // Kiểm tra lưu ghi đè biểu điểm với DEDUCT_PER_WRONG vượt tối đa → 422, bằng tối đa → 200
        JsonNode mcCell = null;
        for (JsonNode c : hscaScoring.path("cells")) {
            if ("MULTIPLE_CHOICE".equals(c.path("questionType").asText())) mcCell = c;
        }
        assertThat(mcCell).isNotNull();
        ObjectNode badOverrideReq = mapper.createObjectNode()
                .put("expectedRevision", hscaScoring.path("revision").asLong());
        ObjectNode badOv = badOverrideReq.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", mcCell.path("partId").asText())
                .put("subjectCode", mcCell.path("subjectCode").asText())
                .put("questionType", "MULTIPLE_CHOICE");
        ObjectNode badOvRule = badOv.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 0.25).put("blankPoints", 0);
        ObjectNode badOvMa = badOvRule.putObject("multiAnswer")
                .put("wrongPolicy", "DEDUCT_PER_WRONG").put("wrongPenalty", 0.3);
        badOvMa.putObject("tables").putArray("2").add(0.125).add(0.25);
        JsonNode badOvErr = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badOverrideReq.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString());
        assertThat(badOvErr.path("fieldErrors").toString()).contains("SCORING_MULTI_PENALTY_EXCEEDS_MAX");

        badOvMa.put("wrongPenalty", 0.25);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badOverrideReq.toString()))
                .andExpect(status().isOk());

        // 6. Client cũ gửi wrongPolicy = "IGNORE" → trả 400 VALIDATION_FAILED sạch (không 500, không map ngầm)
        JsonNode afterValidSave = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        badOverrideReq.put("expectedRevision", afterValidSave.path("revision").asLong());
        badOvMa.put("wrongPolicy", "IGNORE").remove("wrongPenalty");
        mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(badOverrideReq.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        // 7. PART_TOTAL giữ điểm riêng từng nhóm (2×1đ + 2×3đ = 8đ): trần X = max(1, 3) = 3 (không phải 8/4 = 2)
        JsonNode hscaStruct = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        String partId = "p-multi-preserved";
        ObjectNode twoBlockStruct = mapper.createObjectNode()
                .put("expectedRevision", hscaStruct.path("revision").asLong());
        ObjectNode partNode = twoBlockStruct.putArray("parts").addObject()
                .put("id", partId).put("order", 1).put("name", "Phần nhiều đáp án")
                .put("durationMinutes", 90).put("questionCount", 4).put("maxPoints", 8);
        ObjectNode secNode = partNode.putArray("sections").addObject()
                .put("id", "s-multi-preserved").put("subjectCode", "TOAN").put("questionCount", 4);
        var blocksNode = secNode.putArray("blocks");
        blocksNode.addObject()
                .put("id", "b-mc-1").put("name", "Nhóm 1đ").put("questionType", "MULTIPLE_CHOICE")
                .put("questionCount", 2).put("requiredPointsPerQuestion", 1);
        blocksNode.addObject()
                .put("id", "b-mc-2").put("name", "Nhóm 3đ").put("questionType", "MULTIPLE_CHOICE")
                .put("questionCount", 2).put("requiredPointsPerQuestion", 3);
        mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(twoBlockStruct.toString()))
                .andExpect(status().isOk());

        JsonNode twoBlockScoring = mapper.readTree(mockMvc.perform(get("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(twoBlockScoring.path("cells").get(0).path("blockPoints")).hasSize(2);
        ObjectNode ptOverrideReq = mapper.createObjectNode()
                .put("expectedRevision", twoBlockScoring.path("revision").asLong());
        ObjectNode ptOv = ptOverrideReq.putArray("overrides").addObject()
                .put("scope", "PART")
                .put("partId", partId)
                .put("subjectCode", "TOAN")
                .put("questionType", "MULTIPLE_CHOICE")
                .put("inputMode", "PART_TOTAL")
                .put("partTotal", 8);
        ObjectNode ptRule = ptOv.putObject("rule")
                .put("mode", "MULTI_ANSWER").put("points", 1).put("blankPoints", 0);
        ObjectNode ptMa = ptRule.putObject("multiAnswer")
                .put("wrongPolicy", "DEDUCT_PER_WRONG").put("wrongPenalty", 3.5);
        ptMa.putObject("tables").putArray("2").add(0.5).add(1);

        // X = 3.5 > max(1, 3) = 3 → 422
        JsonNode ptTooHigh = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ptOverrideReq.toString()))
                .andExpect(status().isUnprocessableEntity())
                .andReturn().getResponse().getContentAsString());
        assertThat(ptTooHigh.path("fieldErrors").toString()).contains("SCORING_MULTI_PENALTY_EXCEEDS_MAX");

        // X = 2.5 (lớn hơn 8/4 = 2 nhưng ≤ max nhóm = 3) → 200 OK
        ptMa.put("wrongPenalty", 2.5);
        JsonNode ptSaved = mapper.readTree(mockMvc.perform(put("/api/v1/admin/exams/{id}/scoring", hscaCreated.path("id").asText())
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ptOverrideReq.toString()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertThat(ptSaved.path("cells").get(0).path("blockPoints")).hasSize(2);
    }
}
