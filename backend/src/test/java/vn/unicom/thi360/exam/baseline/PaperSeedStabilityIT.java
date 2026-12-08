package vn.unicom.thi360.exam.baseline;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.identity.spi.Permissions;

/** The paper of each seed: the picks of the solver port, and the ordered paper of the preview. */
class PaperSeedStabilityIT extends AbstractBaselineIT {
    @Autowired private PaperSolverPort port;

    @ParameterizedTest(name = "{0}")
    @MethodSource("structures")
    void everySeedGivesTheSamePaper(BaselineCorpus.Case each) throws Exception {
        JsonNode file = corpus(each.structureFile());
        String base = saveStructure(each);
        publish(base, file);
        ArrayNode seeds = mapper.createArrayNode();
        Map<String, JsonNode> expectedMaps = new HashMap<>();
        for (long seed : each.seeds()) {
            ObjectNode row = seeds.addObject().put("seed", seed);
            JsonNode solver = BaselineAdapter.generate(mapper, port, id(base), 1, file, seed);
            for (JsonNode part : solver.required("parts")) {
                for (JsonNode section : part.required("sections")) {
                    for (JsonNode group : section.required("groups")) {
                        for (JsonNode question : group.required("questions")) {
                            String questionId = question.required("questionId").textValue();
                            if (!expectedMaps.containsKey(questionId)) {
                                expectedMaps.put(questionId, issuedMapids(UUID.fromString(questionId)));
                            }
                            checkMapids((ObjectNode) question, expectedMaps.get(questionId));
                        }
                    }
                }
            }
            for (JsonNode dropped : solver.required("dropped")) {
                checkMapids((ObjectNode) dropped.required("question"), mapper.createObjectNode());
            }
            row.set("solver", solver);
            row.set("preview", preview(base, file, seed).path("paper"));
        }
        verify(BaselineGroup.PAPER, each.id(), seeds);
    }

    private JsonNode issuedMapids(UUID root) throws Exception {
        return mapper.readTree(jdbc.queryForObject("""
                SELECT jsonb_object_agg(unit_id, nodes)::text FROM (
                    SELECT q.id AS unit_id, COALESCE(jsonb_agg(k.knowledge_item_id ORDER BY k.knowledge_item_id)
                            FILTER (WHERE k.knowledge_item_id IS NOT NULL), '[]'::jsonb) AS nodes
                    FROM questionbank.question q
                    LEFT JOIN questionbank.question_knowledge k ON k.question_id = q.id
                    WHERE (q.id = ? AND q.type <> 'QUESTION_SET') OR q.parent_id = ?
                    GROUP BY q.id
                ) units
                """, String.class, root, root));
    }

    // B predates issuance provenance. Check that field against the fixed corpus before comparing every legacy field.
    private static void checkMapids(ObjectNode question, JsonNode expected) {
        org.assertj.core.api.Assertions.assertThat(question.required("issuedUnitMapids")).isEqualTo(expected);
        question.remove("issuedUnitMapids");
    }

    private JsonNode preview(String base, JsonNode file, long seed) throws Exception {
        JsonNode response = json(post(base + "/preview").with(asUser(Permissions.EXAM_VIEW))
                .contentType(MediaType.APPLICATION_JSON).content(previewBody(mapper, file, seed)), 200);
        org.assertj.core.api.Assertions.assertThat(response.path("status").asText())
                .as(response.path("issues").toString()).isEqualTo("GENERATED");
        return response;
    }

    private void publish(String base, JsonNode file) throws Exception {
        UUID id = id(base);
        Integer versions = jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Integer.class, id);
        if (versions > 0) {
            return;
        }
        ObjectNode config = mapper.createObjectNode().put("code", file.path("kind").asText()).put("name", "Baseline")
                .put("scope", file.path("scope").asText()).put("timing", file.path("timing").asText())
                .put("durationMinutes", file.path("durationMinutes").asInt())
                .put("practiceScoring", file.path("practiceScoring").asText()).put("kindCode", file.path("kind").asText());
        // The solver port reads the kind and the exam quotas from the version, as the publish service freezes them.
        config.put("kindItemId", jdbc.queryForObject("SELECT kind_item_id::text FROM exam.exam WHERE id = ?", String.class, id));
        config.set("examQuotas", mapper.readTree(jdbc.queryForObject(
                "SELECT exam_quotas::text FROM exam.exam_structure WHERE exam_id = ?", String.class, id)));
        config.set("maxScore", file.path("maxScore"));
        config.set("referenceMax", file.path("referenceMax"));
        if (file.path("combinations").size() > 0) {
            config.set("combinations", file.path("combinations"));
        }
        List<String> paths = new java.util.ArrayList<>();
        file.path("publishedPathIds").forEach(path -> paths.add(path.asText()));
        jdbc.update("INSERT INTO exam.exam_version(id,exam_id,version_no,config,parts,published_path_ids,serving_path_ids,"
                + "check_run_id,state,status,published_at,published_by) SELECT ?,?,1,?::jsonb,s.parts,string_to_array(?,','),"
                + "string_to_array(?,','),?,'SERVING','PUBLISHED',now(),? FROM exam.exam_structure s WHERE s.exam_id = ?",
                UUID.randomUUID(), id, config.toString(), String.join(",", paths), String.join(",", paths), UUID.randomUUID(),
                UUID.randomUUID(), id);
    }
}
