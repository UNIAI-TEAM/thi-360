package vn.unicom.thi360.exam.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Writes a version row of a TSA exam as the publish writer does (T5 AC-6, AC-8), without the whole-exam check a real
 * publish needs (which only holds after T7, T8): {@code parts} is the stored {@code exam.exam_structure.parts}, read
 * after a real {@code PUT}, with the per-part {@code paths} that {@link ExamVersionSnapshot#parts} adds from a proof the
 * test states; {@code config} is built from the exam row like {@code ExamPublishService}'s {@code configSql}, plus the
 * sale listing. A published version before it stops serving.
 */
final class TsaPublishedVersions {
    private static final String PATH = "default";

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    TsaPublishedVersions(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    /**
     * Publishes the stored structure as the next version. {@code solved} gives, per block id, the questions the solver
     * took for that block (the proof); a block it does not name takes the count it declares.
     */
    int publish(UUID examId, Map<String, Integer> solved) throws Exception {
        JsonNode document = mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?", String.class, examId));
        Map<String, Object> exam = jdbc.queryForMap(
                "SELECT timing, duration_minutes FROM exam.exam WHERE id = ?", examId);
        String parts = new ExamVersionSnapshot(mapper).parts(document, checkResult(), witnesses(document, solved),
                Set.of(PATH), (String) exam.get("timing"), (Integer) exam.get("duration_minutes")).toString();
        return insert(examId, parts, PATH);
    }

    /** Writes the next version with hand-written {@code parts}, serving {@code pathId}. */
    int insert(UUID examId, String parts, String pathId) {
        int versionNo = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version_no), 0) + 1 FROM exam.exam_version WHERE exam_id = ?", Integer.class, examId);
        jdbc.update("UPDATE exam.exam_version SET state = 'RETIRED', serving_path_ids = '{}' WHERE exam_id = ?", examId);
        var paths = jdbc.execute((java.sql.Connection c) -> c.createArrayOf("text", new String[] {pathId}));
        jdbc.update("INSERT INTO exam.exam_version (id, exam_id, version_no, config, parts, published_path_ids, "
                        + "serving_path_ids, check_run_id, state, status, published_at, published_by) "
                        + "SELECT ?, e.id, ?, jsonb_build_object('code', e.code, 'name', e.name, 'kindItemId', e.kind_item_id, "
                        + "'scope', e.scope, 'partCode', e.part_code, 'subjectItemId', e.subject_item_id, 'timing', e.timing, "
                        + "'durationMinutes', e.duration_minutes, 'maxScore', e.max_score, 'practiceScoring', e.practice_scoring, "
                        + "'kindCode', k.code, 'combinations', '[]'::jsonb, 'omittedGroups', '[]'::jsonb, "
                        + "'listing', jsonb_build_object('summary', 'Tóm tắt', 'listPriceVnd', 99000, 'attemptsGranted', 2, "
                        + "'benefitAiExplanation', false, 'benefitStrengthWeakness', false, 'benefitPractice', false, "
                        + "'resultView', 'SCORE_ONLY')), ?::jsonb, ?, ?, ?, 'SERVING', 'PUBLISHED', ?, ? "
                        + "FROM exam.exam e JOIN catalog.catalog_item k ON k.id = e.kind_item_id WHERE e.id = ?",
                UUID.randomUUID(), versionNo, parts, paths, paths, UUID.randomUUID(),
                Timestamp.from(Instant.parse("2026-12-01T00:00:00Z").plusSeconds(versionNo)), UUID.randomUUID(), examId);
        jdbc.update("UPDATE exam.exam SET status = 'PUBLISHED' WHERE id = ?", examId);
        return versionNo;
    }

    /** Removes the exam and every row hung on it; structure, check and block-ref rows go by ON DELETE CASCADE. */
    void delete(UUID examId) {
        jdbc.update("DELETE FROM commerce.storefront_product WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", examId);
        jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
    }

    private JsonNode checkResult() {
        ObjectNode result = mapper.createObjectNode();
        result.putArray("paths").addObject().put("pathId", PATH).put("result", "VALID");
        return result;
    }

    /** One proof of the default path: every section of every part with its groups and the counts the solver took. */
    private JsonNode witnesses(JsonNode document, Map<String, Integer> solved) {
        ArrayNode witnesses = mapper.createArrayNode();
        ObjectNode path = witnesses.addObject().putObject("path");
        path.putArray("chosen");
        path.putArray("picks");
        ArrayNode sections = path.putArray("sections");
        for (JsonNode part : document.path("parts")) {
            for (JsonNode section : part.path("sections")) {
                ObjectNode proof = sections.addObject().put("sectionId", section.path("id").asText());
                proof.set("questionCount", section.path("questionCount"));
                ArrayNode groups = proof.putArray("groups");
                for (JsonNode block : section.path("blocks")) {
                    if (block.path("omitted").asBoolean(false)) continue;
                    ObjectNode group = groups.addObject().put("groupId", block.path("id").asText());
                    Integer count = solved.get(block.path("id").asText());
                    if (count == null && block.path("setCount").isIntegralNumber()) {
                        group.put("kind", "SET").put("setCount", block.path("setCount").intValue())
                                .put("setSize", block.path("setSize").intValue());
                    } else {
                        group.put("kind", "SINGLE")
                                .put("questionCount", count != null ? count : block.path("questionCount").intValue());
                    }
                    group.put("requiredPointsPerUnit", 1);
                }
            }
        }
        return witnesses;
    }
}
