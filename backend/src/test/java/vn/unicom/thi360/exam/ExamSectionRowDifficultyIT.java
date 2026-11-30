package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.identity.spi.Permissions;

/** FTM R-16 at the API: the check reports the mismatch and publish refuses it, also with an older VALID result. */
class ExamSectionRowDifficultyIT extends AbstractSubjectLimitsIT {
    private static final String CODE = "SECTION_ROW_DIFFICULTY_MISMATCH";
    @Autowired private EntityManager entityManager;

    @Test
    void theCheckReportsEachLevelAndPublishIsBlocked() throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        mismatch(edited);
        save(base, before, edited);

        JsonNode result = check(base);
        List<JsonNode> found = issues(result).stream().filter(issue -> CODE.equals(issue.path("code").asText())).toList();
        assertThat(found).extracting(issue -> issue.path("difficultyCode").asText() + " " + issue.path("required").asInt()
                + " " + issue.path("available").asInt()).contains("VDC 50 0", "NB 0 25");
        assertThat(result.path("status").asText()).isEqualTo("INVALID");
        publish(base).andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
    }

    @Test
    void aValidResultSavedBeforeTheRuleDoesNotPublish() throws Exception {
        String base = create("HSA", "SUBJECT", null, "VAN", null);
        assertThat(check(base).path("status").asText()).isEqualTo("VALID");
        UUID exam = UUID.fromString(base.substring(base.lastIndexOf('/') + 1));
        ExamListingFixture.fill(jdbc, exam);
        ObjectNode edited = structure(base).deepCopy();
        mismatch(edited);
        // The stored document only: revision, structure hash and evidence stay those of the VALID result.
        entityManager.flush();
        jdbc.update("UPDATE exam.exam_structure SET parts = jsonb_set(parts, '{parts}', ?::jsonb) WHERE exam_id = ?",
                edited.path("parts").toString(), exam);
        entityManager.clear();
        publish(base).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHECK_REQUIRED"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("RULES_CHANGED"));
    }

    private static void mismatch(ObjectNode structure) {
        ObjectNode section = section(structure, "VAN");
        section.set("matrix", matrix(section, "VDC", 50));
        section.path("blocks").forEach(block -> {
            if (!block.path("omitted").asBoolean()) ((ObjectNode) block).set("matrix", matrix(section, "NB", 5));
        });
    }

    private static ObjectNode matrix(ObjectNode owner, String level, int count) {
        ObjectNode matrix = owner.objectNode().put("mode", "SEPARATE").put("unit", "COUNT")
                .put("gradeEnforcement", "REFERENCE").put("difficultyEnforcement", "REFERENCE");
        matrix.putArray("byDifficulty").addObject().put("code", level).put("value", count);
        return matrix;
    }

    private ResultActions publish(String base) throws Exception {
        UUID exam = UUID.fromString(base.substring(base.lastIndexOf('/') + 1));
        ObjectNode body = mapper.createObjectNode().put("expectedRevision",
                jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, exam));
        body.putArray("pathIds").add("default");
        return mockMvc.perform(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()));
    }
}
