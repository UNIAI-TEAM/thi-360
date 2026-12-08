package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.exam.spi.PublishedExamPort;

/** A separate, disposable serving snapshot for the two ranges in plan P3-1. */
final class PurchaseCardSample {
    static UUID create(JdbcTemplate db, ObjectMapper json, PublishedExamPort exams, UUID source) throws Exception {
        UUID id = UUID.randomUUID();
        String code = "P31-" + id.toString().substring(0, 8).toUpperCase(java.util.Locale.ROOT);
        var serving = exams.findServing(source).orElseThrow();
        var parts = (ObjectNode) json.readTree(db.queryForObject(
                "select parts::text from exam.exam_version where exam_id=? and version_no=?",
                String.class, source, serving.version().versionNo()));
        assertThat(parts.path("parts").size()).isEqualTo(2);
        for (var option : java.util.List.of("CS", "ICT")) {
            var paths = serving.servingPaths().stream()
                    .filter(p -> p.choices().stream().anyMatch(c -> option.equals(c.code()))).toList();
            assertThat(paths).hasSize(1);
            for (int i=0;i<2;i++) {
                var matches=0;
                for (var path : parts.path("parts").get(i).path("paths")) {
                    if (!path.path("pathId").asText().equals(paths.getFirst().pathId())) continue;
                    // Common part: 20 questions/30 minutes. The optional part supplies the rest.
                    ((ObjectNode) path).put("questionCount", i==0 ? 20 : option.equals("CS") ? 28 : 30)
                            .put("durationMinutes", i==0 ? 30 : option.equals("CS") ? 30 : 45);
                    matches++;
                }
                assertThat(matches).isOne();
            }
        }
        // Copy the DS fixture under fresh keys: other learners still use its original exam and snapshot.
        assertThat(db.update("""
                INSERT INTO exam.exam SELECT copy.* FROM exam.exam e
                CROSS JOIN LATERAL jsonb_populate_record(NULL::exam.exam, to_jsonb(e) ||
                    jsonb_build_object('id',?::uuid,'code',?::text,'code_normalized',?::text)) copy
                WHERE e.id=?
                """,id,code,code.toLowerCase(java.util.Locale.ROOT),source)).isOne();
        assertThat(db.update("""
                INSERT INTO exam.exam_version SELECT copy.* FROM exam.exam_version v
                CROSS JOIN LATERAL jsonb_populate_record(NULL::exam.exam_version, to_jsonb(v) ||
                    jsonb_build_object('id',gen_random_uuid(),'exam_id',?::uuid,'parts',?::jsonb,
                        'config',v.config || jsonb_build_object('code',?::text,'name',?::text))) copy
                WHERE v.exam_id=? AND v.version_no=?
                """,id,parts.toString(),code,"QA purchase card " + code,source,serving.version().versionNo())).isOne();
        return id;
    }
}
