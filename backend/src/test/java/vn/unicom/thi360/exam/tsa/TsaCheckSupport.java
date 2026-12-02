package vn.unicom.thi360.exam.tsa;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import vn.unicom.thi360.exam.domain.BlockMatrix;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.ItemShape;
import vn.unicom.thi360.exam.domain.MapidMode;
import vn.unicom.thi360.exam.domain.MapidRule;
import vn.unicom.thi360.exam.domain.MapidRuleType;
import vn.unicom.thi360.exam.domain.MatrixDimensionValue;
import vn.unicom.thi360.exam.domain.MatrixMode;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.domain.UnresolvedNode;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Shapes and HTTP calls shared by the whole-exam check ITs of T11 (UNI-2951). */
final class TsaCheckSupport {
    /** Letters with Vietnamese diacritics (as MessageBundlesTest); the multiplication and middle dots are not among them. */
    static final Pattern VIETNAMESE = Pattern.compile(
            "[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđ"
                    + "ÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴĐ]");

    private TsaCheckSupport() {
    }

    /** A Toán position row: one question of {@code type}, grade, difficulty and topic label, as the TSA template has. */
    static QuestionBlock positionRow(String id, String name, QuestionType type, String grade, String level, String topic) {
        ItemShape shape = switch (type) {
            case SINGLE_CHOICE -> new ItemShape(null, null, null, null, null, List.of(4));
            case TRUE_FALSE -> new ItemShape(null, null, null, null, List.of(3, 4), null);
            default -> null;
        };
        BlockMatrix matrix = new BlockMatrix(MatrixMode.SEPARATE, MatrixUnit.COUNT, List.of(),
                List.of(new MatrixDimensionValue(grade, BigDecimal.ONE)),
                List.of(new MatrixDimensionValue(level, BigDecimal.ONE)), List.of());
        return new QuestionBlock(id, name, type, 1, null, null, null, matrix, null, null, null,
                BigDecimal.ONE, null, null, null, null, null, null, shape, null, null, null, null,
                null, null, null, Boolean.TRUE, topic);
    }

    /** The SOURCE rule of one row: resolved nodes and unresolved template codes. */
    static MapidRule rowSource(String blockId, List<UUID> nodes, List<UnresolvedNode> unresolved) {
        return new MapidRule("src-" + blockId, MapidRuleType.SOURCE, blockId, nodes, null, null, null, unresolved);
    }

    static ExamSection mathByPosition(List<QuestionBlock> rows, List<MapidRule> rules) {
        return TsaStructureFixtures.mathSection("tsa-toan", rows.size(), null, null, MapidMode.MATRIX, rules,
                SectionLayout.POSITION, rows);
    }

    static List<ExamPart> onePart(String name, ExamSection section) {
        return List.of(TsaStructureFixtures.partOf("p-1", 1, name, 60, section));
    }

    /** Saves the structure through the real {@code PUT} (save gates, content references), as an admin does. */
    static void save(MockMvc mockMvc, ObjectMapper mapper, RequestPostProcessor auth, JdbcTemplate jdbc,
            EntityManager entityManager, UUID examId, List<ExamPart> parts) throws Exception {
        long revision = jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
        TsaStructureFixtures.putStructure(mockMvc, mapper, auth, examId, revision, parts)
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk());
        entityManager.clear();
    }

    /**
     * Writes the structure as stored, the way a saved draft is read by the check (no PUT gate), with the exam's
     * question count the save would have written.
     */
    static void store(JdbcTemplate jdbc, ObjectMapper mapper, EntityManager entityManager, UUID examId,
            List<ExamPart> parts) {
        JsonNode json = new ExamStructureCodec(mapper).writeParts(new ExamStructureDocument(parts));
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = ? WHERE exam_id = ?",
                json.toString(), UUID.randomUUID().toString(), examId);
        jdbc.update("UPDATE exam.exam SET question_count = ?, revision = revision + 1 WHERE id = ?",
                parts.stream().mapToInt(part -> part.questionCount() == null ? 0 : part.questionCount()).sum(), examId);
        entityManager.clear();
    }

    static JsonNode check(MockMvc mockMvc, ObjectMapper mapper, RequestPostProcessor auth, UUID examId) throws Exception {
        String raw = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId).with(auth))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(raw);
    }

    /** Every issue of the result's groups (each issue once). */
    static List<JsonNode> issues(JsonNode result) {
        List<JsonNode> found = new ArrayList<>();
        result.path("groups").forEach(group -> group.path("issues").forEach(found::add));
        return found;
    }

    static List<JsonNode> issues(JsonNode result, String code) {
        return issues(result).stream().filter(issue -> code.equals(issue.path("code").asText())).toList();
    }

    static List<JsonNode> errors(JsonNode result) {
        return issues(result).stream().filter(issue -> "ERROR".equals(issue.path("severity").asText())).toList();
    }
}
