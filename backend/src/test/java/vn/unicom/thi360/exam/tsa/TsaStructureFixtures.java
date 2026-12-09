package vn.unicom.thi360.exam.tsa;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ChildCondition;
import vn.unicom.thi360.exam.domain.CountRange;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.PartParticipation;
import vn.unicom.thi360.exam.domain.ParticipationMode;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.TopicMatrixRow;
import vn.unicom.thi360.questionbank.spi.AnswerFormat;
import vn.unicom.thi360.questionbank.spi.QuestionType;

public final class TsaStructureFixtures {
    public static final UUID EXAM_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000001");
    public static final UUID SUBJECT_GROUP = UUID.fromString("00000000-0000-7000-8100-000000000002");
    public static final Set<AnswerFormat> NUMERIC_FORMATS =
            Set.of(AnswerFormat.INTEGER, AnswerFormat.DECIMAL, AnswerFormat.FRACTION);

    private TsaStructureFixtures() {
    }

    public static UUID insertExam(JdbcTemplate jdbc, String kindCode, String scope, String partCode,
            String subjectCode, String timing, Integer durationMinutes, BigDecimal maxScore) {
        UUID id = insertExamRow(jdbc, kindCode, scope, partCode, subjectCode, timing, durationMinutes, maxScore);
        // Bài tự tạo không có mẫu nên chưa có quy tắc điểm; fixture chấm mỗi câu 1 điểm như trước UNI-3061.
        jdbc.update("""
                INSERT INTO exam.exam_scoring (exam_id, sheet)
                VALUES (?, '{"examRule":{"mode":"WHOLE_ITEM","points":1,"wrongPoints":0,"blankPoints":0}}'::jsonb)
                """, id);
        return id;
    }

    /** Bài và cấu trúc rỗng, chưa có biểu điểm: dùng cho lược đồ trước UNI-3061 (chưa có {@code exam.exam_scoring}). */
    public static UUID insertExamRow(JdbcTemplate jdbc, String kindCode, String scope, String partCode,
            String subjectCode, String timing, Integer durationMinutes, BigDecimal maxScore) {
        UUID id = UUID.randomUUID();
        String code = kindCode.toUpperCase(Locale.ROOT) + "-" + id.toString().substring(0, 8);
        UUID subjectId = subjectCode == null ? null : jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = ?",
                UUID.class, SUBJECT_GROUP, subjectCode);
        jdbc.update("""
                INSERT INTO exam.exam (
                    id, code, code_normalized, name, kind_item_id, scope, part_code, subject_item_id,
                    timing, duration_minutes, max_score, practice_scoring
                )
                VALUES (
                    ?, ?, ?, ?,
                    (SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code_normalized = ?),
                    ?, ?, ?, ?, ?, ?, 'RAW'
                )
                """,
                id, code, code.toLowerCase(Locale.ROOT), "Fixture " + code, EXAM_GROUP,
                kindCode.toLowerCase(Locale.ROOT), scope, partCode, subjectId, timing, durationMinutes, maxScore);
        jdbc.update(
                "INSERT INTO exam.exam_structure (exam_id, parts, structure_hash) VALUES (?, '{\"parts\":[]}'::jsonb, 'empty')",
                id);
        return id;
    }

    public static UUID insertFullExam(JdbcTemplate jdbc, Integer durationMinutes, BigDecimal maxScore) {
        return insertExam(jdbc, "tsa", "FULL", null, null, "PER_PART", durationMinutes, maxScore);
    }

    public static UUID insertPartExam(JdbcTemplate jdbc, String partCode, Integer durationMinutes,
            BigDecimal maxScore) {
        return insertExam(jdbc, "tsa", "PART", partCode, null, "PER_PART", durationMinutes, maxScore);
    }

    public static UUID insertSubjectExam(JdbcTemplate jdbc, String subjectCode, Integer durationMinutes,
            BigDecimal maxScore) {
        return insertExam(jdbc, "tsa", "SUBJECT", null, subjectCode, "PER_PART", durationMinutes, maxScore);
    }

    public static String insertTemplate(JdbcTemplate jdbc, String code, String kindCode, String scope, String partCode,
            String subjectCode, String timing, Integer durationMinutes, BigDecimal maxScore, boolean isDefault,
            String structureJson) {
        jdbc.update("""
                INSERT INTO exam.exam_template (
                    code, kind_code, scope, part_code, subject_code, timing, duration_minutes, max_score,
                    label, build_mode, is_default, structure, active
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 'STANDARD', ?, ?::jsonb, true)
                """,
                code, kindCode, scope, partCode, subjectCode, timing, durationMinutes, maxScore,
                code, isDefault, structureJson);
        return code;
    }

    public static ResultActions putStructure(MockMvc mockMvc, ObjectMapper mapper, RequestPostProcessor auth,
            UUID examId, long expectedRevision, List<ExamPart> parts) throws Exception {
        JsonNode partsNode = new ExamStructureCodec(mapper).writeParts(new ExamStructureDocument(parts)).path("parts");
        return putStructureJson(mockMvc, mapper, auth, examId, expectedRevision, partsNode);
    }

    public static ResultActions putStructureJson(MockMvc mockMvc, ObjectMapper mapper, RequestPostProcessor auth,
            UUID examId, long expectedRevision, JsonNode parts) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", expectedRevision);
        body.set("parts", parts);
        return mockMvc.perform(put("/api/v1/admin/exams/{id}/structure", examId)
                .with(auth)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    public static QuestionBlock singleBlock(String id, String name, QuestionType type, int count) {
        return new QuestionBlock(id, name, type, count, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null);
    }

    public static QuestionBlock percentBlock(String id, String name, QuestionType type, BigDecimal questionPercent,
            BlockMatrix matrix, ItemShape itemShape) {
        return new QuestionBlock(id, name, type, null, null, null, null, matrix, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, itemShape, null, null, null, null,
                questionPercent, null, null, null, null);
    }

    public static QuestionBlock positionBlock(String id, String name, QuestionType type, String topicLabel,
            ItemShape itemShape) {
        return new QuestionBlock(id, name, type, 1, null, null, null, null, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, itemShape, null, null, null, null,
                null, null, null, Boolean.TRUE, topicLabel);
    }

    public static List<ChildCondition> readingChildConditions() {
        ItemShape fourOptions = new ItemShape(null, null, null, 4, null, null);
        ItemShape threeOrFourStatements = new ItemShape(null, null, null, null, List.of(3, 4), null);
        return List.of(
                new ChildCondition(1, 1, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "TH",
                        "Ý chính, chủ đề của bài/đoạn"),
                new ChildCondition(2, 2, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "NB",
                        "Thông tin chi tiết được nêu trực tiếp"),
                new ChildCondition(3, 3, List.of(), QuestionType.TRUE_FALSE, threeOrFourStatements, "TH",
                        "Thông tin chi tiết – nhận định đúng/sai"),
                new ChildCondition(4, 4, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "NB",
                        "Nghĩa của từ/thuật ngữ trong ngữ cảnh"),
                new ChildCondition(5, 5, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "TH",
                        "Mục đích, chức năng của một đoạn/chi tiết"),
                new ChildCondition(6, 6, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "VD",
                        "Cấu trúc lập luận, quan hệ giữa các ý"),
                new ChildCondition(7, 7, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "VD",
                        "Suy luận thông tin không nêu trực tiếp"),
                new ChildCondition(8, 8, List.of(), QuestionType.TRUE_FALSE, threeOrFourStatements, "VD",
                        "Đọc – so sánh số liệu, bảng biểu trong bài"),
                new ChildCondition(9, 9, List.of(), QuestionType.SINGLE_CHOICE, fourOptions, "TH",
                        "Thái độ, quan điểm của tác giả"),
                new ChildCondition(10, 10, List.of(), QuestionType.SHORT_ANSWER, null, "VD",
                        "Hoàn thành đoạn tóm tắt")
        );
    }

    public static QuestionBlock readingSetBlock(String id, String name, int setCount, int setSize) {
        // Mixed-type sets with typed childConditions must leave childAnswerType blank (ExamStructureValidator).
        QuestionType uniformChild = setSize == 10 ? null : QuestionType.SINGLE_CHOICE;
        List<ChildCondition> conditions = setSize == 10 ? readingChildConditions() : List.of();
        return new QuestionBlock(id, name, QuestionType.QUESTION_SET, setCount * setSize, setCount, setSize,
                null, null, uniformChild, null, null, BigDecimal.ONE, null, null, null, null, null,
                conditions, null, null, null, null, null, null, null, null, null, null);
    }

    public static QuestionBlock scienceRangedSetBlock(String id, String name, int totalQuestions) {
        return new QuestionBlock(id, name, QuestionType.QUESTION_SET, totalQuestions, null, null,
                null, null, null, null, null, BigDecimal.ONE, null, null, null, null, null,
                null, null, null, null, null, null, null, new CountRange(2, 3), new CountRange(3, 5), null, null);
    }

    public static AnswerQuotas scienceDefaultAnswerQuotas() {
        return new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE, AnswerQuotaOperator.AT_LEAST, NUMERIC_FORMATS)
        ));
    }

    public static ExamSection mathSection() {
        return mathSection("tsa-toan", 40, null, null, null, List.of(), SectionLayout.CUSTOM, List.of(
                singleBlock("tsa-toan-sc", "Một lựa chọn", QuestionType.SINGLE_CHOICE, 20),
                singleBlock("tsa-toan-sa", "Trả lời ngắn", QuestionType.SHORT_ANSWER, 11),
                singleBlock("tsa-toan-tf", "Đúng/Sai", QuestionType.TRUE_FALSE, 7),
                singleBlock("tsa-toan-mc", "Kéo thả", QuestionType.MATCHING, 2)
        ));
    }

    public static ExamSection mathSection(String id, int questionCount, BlockMatrix matrix, AnswerQuotas answerQuotas,
            MapidMode mapidMode, List<MapidRule> mapidRules, SectionLayout layoutMode, List<QuestionBlock> blocks) {
        return new ExamSection(id, "TOAN", questionCount, null, answerQuotas, matrix, null, blocks, List.of(),
                null, mapidMode, mapidRules, null, layoutMode, List.of());
    }

    public static ExamSection readingSection() {
        return readingSection("tsa-van", 20, null, List.of(), List.of(
                readingSetBlock("tsa-van-set", "Đọc hiểu", 2, 10)
        ));
    }

    public static ExamSection readingSection(String id, int questionCount, MapidMode mapidMode,
            List<MapidRule> mapidRules, List<QuestionBlock> blocks) {
        return new ExamSection(id, "VAN", questionCount, null, null, null, null, blocks, List.of(),
                null, mapidMode, mapidRules, null, null, List.of());
    }

    public static ExamSection scienceSection(String subjectCode) {
        int count = "LY".equals(subjectCode) ? 14 : 13;
        return scienceSection("tsa-" + subjectCode.toLowerCase(Locale.ROOT), subjectCode, count,
                scienceDefaultAnswerQuotas(), null, List.of(), List.of());
    }

    public static ExamSection scienceSection(String id, String subjectCode, int questionCount,
            AnswerQuotas answerQuotas, MapidMode mapidMode, List<MapidRule> mapidRules,
            List<TopicMatrixRow> topicMatrix) {
        return new ExamSection(id, subjectCode, questionCount, null, answerQuotas, null, null,
                List.of(scienceRangedSetBlock(id + "-set", subjectCode + " chùm", questionCount)),
                List.of(), null, mapidMode, mapidRules, null, null, topicMatrix);
    }

    public static ExamSection sectionForSubject(String subjectCode, MapidMode mapidMode, List<MapidRule> mapidRules) {
        return switch (subjectCode) {
            case "TOAN" -> mathSection("tsa-toan", 40, null, null, mapidMode, mapidRules, SectionLayout.CUSTOM,
                    mathSection().blocks());
            case "VAN" -> readingSection("tsa-van", 20, mapidMode, mapidRules, readingSection().blocks());
            case "LY" -> scienceSection("tsa-ly", "LY", 14, scienceDefaultAnswerQuotas(), mapidMode, mapidRules,
                    List.of());
            case "HOA" -> scienceSection("tsa-hoa", "HOA", 13, scienceDefaultAnswerQuotas(), mapidMode, mapidRules,
                    List.of());
            case "SINH" -> scienceSection("tsa-sinh", "SINH", 13, scienceDefaultAnswerQuotas(), mapidMode, mapidRules,
                    List.of());
            default -> throw new IllegalArgumentException("Unsupported TSA subject: " + subjectCode);
        };
    }

    public static ExamPart partOf(String id, int order, String name, Integer durationMinutes, ExamSection... sections) {
        int total = 0;
        for (ExamSection section : sections) {
            if (section.questionCount() != null) {
                total += section.questionCount();
            }
        }
        return new ExamPart(id, order, name, durationMinutes, total, total, total,
                new PartParticipation(ParticipationMode.ALL, null), BigDecimal.valueOf(total),
                List.of(sections), List.of());
    }

    public static List<ExamPart> fullParts() {
        return List.of(
                partOf("tsa-p1", 1, "Tư duy Toán học", 60, mathSection()),
                partOf("tsa-p2", 2, "Tư duy Đọc hiểu", 30, readingSection()),
                partOf("tsa-p3", 3, "Tư duy Khoa học", 60,
                        scienceSection("LY"), scienceSection("HOA"), scienceSection("SINH"))
        );
    }
}
