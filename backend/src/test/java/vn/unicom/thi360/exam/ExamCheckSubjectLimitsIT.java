package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.exam.spi.PaperSolverPort;
import vn.unicom.thi360.identity.spi.Permissions;

/**
 * UNI-1769: subject-form template limits (R-12 set-count range and short-answer minimum on HSA/QDA science)
 * were removed; real structural rules (dimension totals, stored-id collisions, option isolation) remain enforced.
 */
class ExamCheckSubjectLimitsIT extends AbstractSubjectLimitsIT {
    @Autowired private EntityManager entityManager;
    @Autowired private PaperSolverPort paperSolver;

    @ParameterizedTest(name = "{0} sets={1} size={2} shortAnswer={3} -> no template limits")
    @CsvSource({
            "QDA, 0, 3, 1",
            "QDA, 3, 3, 1",
            "QDA, 1, 2, 1",
            "QDA, 1, 4, 1",
            "QDA, 1, 3, 0",
            "HSA, 0, 3, 1",
            "HSA, 3, 3, 1",
            "HSA, 1, 2, 1",
            "HSA, 1, 4, 1",
            "HSA, 1, 3, 0"})
    void hsaAndQdaScienceAllowAnySetShapeAndZeroShortAnswers(String kind, int sets, int size, int shortAnswers)
            throws Exception {
        String base = create(kind, "SUBJECT", null, "LY", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode physics = section(edited, "LY");
        if (sets != 1 || size != 3) setShape(physics, sets, size);
        if (shortAnswers == 0) dropShortAnswer(physics);
        save(base, before, edited);

        JsonNode result = check(base);
        assertThat(codes(result)).doesNotContain(SET_CODE, SHORT_CODE);
    }

    /** UNI-1769: a custom structure diverging from template defaults checks VALID, publishes, and generates a paper. */
    @Test
    void customHsaPhysicsWithZeroSetsAndZeroShortAnswersChecksPublishesAndGenerates() throws Exception {
        String base = create("HSA", "SUBJECT", null, "LY", null);
        UUID examId = UUID.fromString(base.substring(base.lastIndexOf('/') + 1));
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode part = (ObjectNode) edited.at("/parts/0");
        part.put("questionCount", 10);
        if (part.has("questionCountOnPaper")) part.put("questionCountOnPaper", 10);
        if (part.has("questionCountRequired")) part.put("questionCountRequired", 10);
        part.put("maxPoints", 10);
        ObjectNode physics = section(edited, "LY");
        physics.put("questionCount", 10);
        physics.remove("matrix");
        physics.remove("answerQuotas");
        ArrayNode blocks = physics.putArray("blocks");
        blocks.addObject().put("id", "ly-custom-single").put("name", "Câu đơn tùy chỉnh")
                .put("questionType", "SINGLE_CHOICE").put("questionCount", 10)
                .put("requiredPointsPerQuestion", 1);
        save(base, before, edited);
        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam SET question_count = 10, max_score = 10 WHERE id = ?", examId);
        entityManager.clear();

        // UNI-1744 v2: changing a cell's question count flags it needsReview; confirm it at Step 3 before publishing.
        JsonNode scoring = json(get(base + "/scoring").with(asUser(Permissions.EXAM_VIEW)), 200);
        ObjectNode scoringReq = mapper.createObjectNode().put("expectedRevision", scoring.path("revision").asLong());
        scoringReq.set("overrides", scoring.path("overrides").deepCopy());
        ArrayNode reviewed = scoringReq.putArray("reviewedCellKeys");
        for (JsonNode cell : scoring.path("cells")) {
            if (cell.path("needsReview").asBoolean()) reviewed.add(cell.path("cellKey").asText());
        }
        assertThat(reviewed).as("edited SINGLE_CHOICE cell is flagged needsReview before confirmation").isNotEmpty();
        json(put(base + "/scoring").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(scoringReq.toString()), 200);

        JsonNode checked = check(base);
        assertThat(checked.path("status").asText()).as(checked.toPrettyString()).isEqualTo("VALID");
        assertThat(codes(checked)).doesNotContain(SET_CODE, SHORT_CODE, "STRUCTURE_COUNT_LOCKED", "BLOCK_COUNT_LOCKED");

        ExamListingFixture.fill(jdbc, examId);
        JsonNode exam = json(get(base).with(asUser(Permissions.EXAM_VIEW)), 200);
        ObjectNode publishReq = mapper.createObjectNode().put("expectedRevision", exam.path("revision").asLong());
        publishReq.putArray("pathIds").add("default");
        var publishResponse = mockMvc.perform(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(publishReq.toString()))
                .andReturn().getResponse();
        assertThat(publishResponse.getStatus()).as(publishResponse.getContentAsString()).isEqualTo(200);
        JsonNode published = mapper.readTree(publishResponse.getContentAsString());
        int versionNo = published.path("version").asInt();
        assertThat(versionNo).isPositive();

        String partId = part.path("id").asText();
        PaperSolverPort.GeneratedPaper paper = paperSolver.generate(examId, versionNo, List.of(partId), List.of(), 42L, java.util.Set.of());
        assertThat(paper.parts()).hasSize(1);
        assertThat(paper.parts().getFirst().sections()).hasSize(1);
        assertThat(paper.parts().getFirst().sections().getFirst().questionCount()).isEqualTo(10);
        assertThat(paper.parts().getFirst().sections().getFirst().groups().getFirst().questions()).hasSize(10);
    }

    // ---- AC-9 (green first: the 2B rules stay as they are) ------------------------------------------------

    @Test
    void declaredDimensionTotals() throws Exception {
        // QDA Lý, section of 25.
        assertThat(codes(check(matrixExam("QDA", "LY", 25, "[{\"code\":\"NB\",\"value\":10},{\"code\":\"TH\",\"value\":10},{\"code\":\"VD\",\"value\":5}]")))).doesNotContain("SUBJECT_MATRIX_TOTAL_MISMATCH");
        JsonNode qdaBad = check(matrixExam("QDA", "LY", 25, "[{\"code\":\"NB\",\"value\":10},{\"code\":\"TH\",\"value\":5},{\"code\":\"VD\",\"value\":5}]"));
        JsonNode qdaMismatch = issue(qdaBad, "SUBJECT_MATRIX_TOTAL_MISMATCH");
        assertThat(qdaMismatch.path("sectionId").asText()).isEqualTo("s");
        assertThat(qdaMismatch.path("dimension").asText()).isEqualTo("DIFFICULTY");
        assertThat(qdaMismatch.path("required").asInt()).isEqualTo(25);
        assertThat(qdaMismatch.path("available").asInt()).isEqualTo(20);
        // THPTQG Lý Phần I, 18 questions.
        assertThat(codes(check(matrixExam("THPTQG", "LY", 18, "[{\"code\":\"NB\",\"value\":8},{\"code\":\"TH\",\"value\":6},{\"code\":\"VD\",\"value\":4}]")))).doesNotContain("SUBJECT_MATRIX_TOTAL_MISMATCH");
        JsonNode thptBad = check(matrixExam("THPTQG", "LY", 18, "[{\"code\":\"NB\",\"value\":8},{\"code\":\"TH\",\"value\":6},{\"code\":\"VD\",\"value\":2}]"));
        JsonNode thptMismatch = issue(thptBad, "SUBJECT_MATRIX_TOTAL_MISMATCH");
        assertThat(thptMismatch.path("sectionId").asText()).isEqualTo("s");
        assertThat(thptMismatch.path("dimension").asText()).isEqualTo("DIFFICULTY");
        assertThat(thptMismatch.path("required").asInt()).isEqualTo(18);
        assertThat(thptMismatch.path("available").asInt()).isEqualTo(16);
        // An empty dimension is an empty array and no error; a zero cell is valid.
        JsonNode zero = check(matrixExam("QDA", "LY", 25, "[{\"code\":\"NB\",\"value\":0},{\"code\":\"TH\",\"value\":10},{\"code\":\"VD\",\"value\":15}]"));
        assertThat(codes(zero)).doesNotContain("SUBJECT_MATRIX_TOTAL_MISMATCH", "MATRIX_NEGATIVE", "MATRIX_NON_INTEGER");
        // A total that differs at a group is reported at the group.
        UUID group = sqlExam("QDA", "[{\"id\":\"p\",\"questionCount\":25,\"sections\":[{\"id\":\"s\",\"subjectCode\":\"LY\",\"questionCount\":25,"
                + "\"blocks\":[{\"id\":\"b\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":25,\"matrix\":{\"mode\":\"SEPARATE\",\"unit\":\"COUNT\","
                + "\"byGrade\":[],\"byDifficulty\":[{\"code\":\"NB\",\"value\":10},{\"code\":\"TH\",\"value\":10},{\"code\":\"VD\",\"value\":4}]}}]}]}]");
        JsonNode groupResult = check("/api/v1/admin/exams/" + group);
        JsonNode groupIssue = issue(groupResult, "MATRIX_TOTAL_MISMATCH");
        assertThat(groupIssue.path("blockId").asText()).isEqualTo("b");
        assertThat(groupIssue.path("dimension").asText()).isEqualTo("DIFFICULTY");
    }

    // ---- stored-id collisions (R2-1, R3-2, R4-1, R5-1, R5-2) -------------------------------------------------

    @Test
    void aStoredOptionSectionWithTheSyntheticLookingIdIsStillChecked() throws Exception {
        for (String kind : new String[] {"HSA", "QDA"}) {
            String base = create(kind, "SUBJECT", null, "LY", null);
            JsonNode before = structure(base);
            ObjectNode edited = before.deepCopy();
            ObjectNode part = (ObjectNode) edited.at("/parts/0");
            ObjectNode stored = section(edited, "LY").deepCopy();
            stored.put("id", "ly-opt:blocks");
            part.putArray("sections");
            part.putObject("participation").put("mode", "CHOICE").put("choose", 1);
            part.putArray("options").addObject().put("id", "ly-opt").put("kind", "SUBJECT").put("code", "LY")
                    .putArray("sections").add(stored);
            save(base, before, edited);

            JsonNode result = check(base);
            collision(result, "ly-opt:blocks");
            assertThat(codes(result)).as(kind).doesNotContain(SET_CODE, SHORT_CODE);
            assertUncertifiable(base, result, PATH_NOT_VALID_422, "ly-opt");
        }
    }

    /**
     * R2-1: a stored section may not take the id of the holder the checker and the solver build for the direct blocks of
     * the same option, or two sections of one path would share an id: PUT refuses the structure.
     */
    @Test
    void aStoredSectionCannotTakeTheIdOfTheDirectBlocksHolderOfItsOption() throws Exception {
        String base = create("HSA", "SUBJECT", null, "LY", null);
        JsonNode before = structure(base);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", before.path("revision").asLong());
        body.set("parts", mapper.readTree("[{\"id\":\"p\",\"name\":\"P\",\"questionCount\":10,"
                + "\"participation\":{\"mode\":\"CHOICE\",\"choose\":1},\"options\":["
                + "{\"id\":\"ly-opt\",\"kind\":\"SUBJECT\",\"code\":\"LY\",\"blocks\":[{\"id\":\"b1\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}],"
                + "\"sections\":[{\"id\":\"ly-opt:blocks\",\"subjectCode\":\"LY\",\"questionCount\":10,"
                + "\"blocks\":[{\"id\":\"b2\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":10}]}]}]}]"));
        JsonNode refused = json(put(base + "/structure").with(asUser(Permissions.EXAM_MODIFY))
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 422);
        assertThat(refused.path("code").asText()).isEqualTo("EXAM_STRUCTURE_INVALID");
        assertThat(structure(base).path("revision").asLong()).isEqualTo(before.path("revision").asLong());
    }

    /**
     * R3-2 + ADV:CR-4:21: PUT refuses the collision, but a draft saved by older code may hold it: an option with direct
     * blocks AND a real section named "{option}:blocks". The whole draft is uncertifiable: one exam-level structure
     * error and no path publishes, not even the independent option "ly2-opt". Saved with the ids apart, the
     * per-section R-12 verdicts stand and the sibling path is VALID.
     */
    @Test
    void aSavedCollisionWithTheDirectBlocksHolderBlocksTheWholeExam() throws Exception {
        for (String kind : new String[] {"HSA", "QDA"}) {
            String apartBase = optionsWithDirectBlocks(kind);
            JsonNode apart = check(apartBase);
            assertThat(pathResults(apart)).as(kind + " saved apart: %s", apart.path("paths"))
                    .containsEntry("ly-opt", "VALID").containsEntry("ly2-opt", "VALID");
            assertThat(codes(apart)).as(kind + " saved apart").doesNotContain(SET_CODE, SHORT_CODE, COLLISION_CODE);

            String base = optionsWithDirectBlocks(kind);
            String examId = base.substring(base.lastIndexOf('/') + 1);
            entityManager.flush();
            entityManager.clear();
            assertThat(jdbc.update("UPDATE exam.exam_structure SET parts = replace(parts::text, '\"ly-opt-sec\"', '\"ly-opt:blocks\"')::jsonb "
                    + "WHERE exam_id = ?::uuid", examId)).isEqualTo(1);
            assertThat(jdbc.queryForObject("SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?::uuid", String.class, examId))
                    .as("the stored draft holds the collision").contains("\"ly-opt:blocks\"").doesNotContain("\"ly-opt-sec\"");
            JsonNode result = check(base);
            collision(result, "ly-opt:blocks");
            assertThat(codes(result)).as(kind + " collision").doesNotContain(SET_CODE, SHORT_CODE);
            assertUncertifiable(base, result, PATH_NOT_VALID_422, "ly-opt", "ly2-opt");
        }
    }

    /**
     * R4-1 + ADV:CR-4:21: a draft saved by older code gives the real section of "b-opt" the id of the holder of another
     * option's direct blocks ("a-opt:blocks"). Everything stays feasible (no impossible quota), so only the rule can
     * refuse it: one exam-level structure error and no path is certifiable, the non-colliding sibling "c-opt" included.
     */
    @Test
    void aCrossOptionCollisionBlocksTheWholeExam() throws Exception {
        for (String kind : new String[] {"HSA", "QDA"}) {
            String base = optionsWithAliasedSection(kind);
            String examId = base.substring(base.lastIndexOf('/') + 1);
            JsonNode warm = check(base);
            assertThat(warm.path("status").asText()).as(kind + " warm: %s", warm.path("paths")).isEqualTo("VALID");
            entityManager.flush();
            entityManager.clear();

            // The legacy write an old PUT allowed: b-opt's real section takes the holder id.
            ObjectNode edited = (ObjectNode) mapper.readTree(jdbc.queryForObject(
                    "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?::uuid", String.class, examId));
            ObjectNode aliased = null;
            for (JsonNode p : edited.path("parts")) for (JsonNode o : p.path("options"))
                for (JsonNode s : o.path("sections")) if ("b-sec".equals(s.path("id").asText())) aliased = (ObjectNode) s;
            assertThat(aliased).isNotNull();
            aliased.put("id", "a-opt:blocks");
            assertThat(jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb WHERE exam_id = ?::uuid",
                    mapper.writeValueAsString(edited), examId)).isEqualTo(1);

            JsonNode result = check(base);
            collision(result, "a-opt:blocks");
            assertUncertifiable(base, result, PATH_NOT_VALID_422, "a-opt", "b-opt", "c-opt");
        }
    }

    /**
     * R4-1 + R5-1 (i) + ADV:CR-4:21: an otherwise valid stored section "a-opt:blocks" in the shared sections of a choice
     * part (no option owns it) while another option "a-opt" claims the holder name through its direct blocks. Source
     * is sufficient and no quota is impossible, so only the rule can stop it: nothing is certifiable (the sibling
     * "c-opt" that holds the shared section included), the warm proof of the unit is neither read nor rewritten, no
     * VALID witness, no stamp, publish refused.
     */
    @Test
    void aSharedSectionNamedLikeAHolderCertifiesNoPath() throws Exception {
        UUID ly = UUID.fromString("00000000-0000-7000-8200-000000000204");
        UUID id = sqlExam("HSA", """
                [{"id":"p","questionCount":18,"participation":{"mode":"CHOICE","choose":1},"options":[
                  {"id":"c-opt","kind":"SUBJECT","code":"LY","sections":[
                    {"id":"c-sec","subjectCode":"LY","questionCount":9,"blocks":[
                      {"id":"c-single","questionType":"SINGLE_CHOICE","questionCount":5},
                      {"id":"c-set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,
                       "childAnswerType":"SINGLE_CHOICE"},
                      {"id":"c-fill","questionType":"SHORT_ANSWER","questionCount":1}]}]}],
                 "sections":[{"id":"a-opt:blocks","subjectCode":"LY","questionCount":9,"blocks":[
                   {"id":"a-single","questionType":"SINGLE_CHOICE","questionCount":5},
                   {"id":"a-set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,
                    "childAnswerType":"SINGLE_CHOICE"},
                   {"id":"a-fill","questionType":"SHORT_ANSWER","questionCount":1}]}]}]
                """);
        for (String block : new String[] {"a-single", "a-set", "a-fill"}) blockRef(id, block, "a-opt:blocks", ly);
        for (String block : new String[] {"c-single", "c-set", "c-fill"}) blockRef(id, block, "c-sec", ly);
        jdbc.update("UPDATE exam.exam SET question_count = 18 WHERE id = ?", id);
        String base = "/api/v1/admin/exams/" + id;

        JsonNode warm = check(base);
        assertThat(warm.path("status").asText()).as("warm: %s", warm.path("paths")).isEqualTo("VALID");
        String unitKey = "[\"LY\",[\"a-opt:blocks\",\"c-sec\"]]";
        java.sql.Timestamp warmedAt = jdbc.queryForObject(
                "SELECT checked_at FROM exam.exam_check_unit WHERE exam_id = ? AND unit_key = ?",
                java.sql.Timestamp.class, id, unitKey);
        assertThat(jdbc.queryForObject("SELECT outcome FROM exam.exam_check_unit WHERE exam_id = ? AND unit_key = ?",
                String.class, id, unitKey)).as("warm proof").isEqualTo("VALID");

        // Legacy write: option "a-opt" appears with direct blocks of exactly the shared section's content. Flush the
        // check's writes first so they cannot overwrite the raw update, then clear so the next check reads the draft.
        entityManager.flush();
        entityManager.clear();
        ObjectNode edited = (ObjectNode) mapper.readTree(jdbc.queryForObject(
                "SELECT parts::text FROM exam.exam_structure WHERE exam_id = ?::uuid", String.class, id));
        ObjectNode part = (ObjectNode) edited.path("parts").get(0);
        JsonNode sharedBlocks = part.path("sections").get(0).path("blocks");
        ((ArrayNode) part.path("options")).addObject().put("id", "a-opt").put("kind", "SUBJECT").put("code", "LY")
                .putArray("sections");
        ((ObjectNode) part.path("options").get(part.path("options").size() - 1))
                .set("blocks", sharedBlocks.deepCopy());
        assertThat(jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb WHERE exam_id = ?::uuid",
                mapper.writeValueAsString(edited), id)).isEqualTo(1);

        JsonNode result = check(base);
        assertThat(pathResults(result).values()).as("no path is certified on the shared section: %s", result.path("paths"))
                .doesNotContain("VALID");
        collision(result, "a-opt:blocks");
        assertUncertifiable(base, result, PATH_NOT_VALID_422, "c-opt", "a-opt");
        assertThat(jdbc.queryForObject("SELECT checked_at FROM exam.exam_check_unit WHERE exam_id = ? AND unit_key = ?",
                java.sql.Timestamp.class, id, unitKey)).as("the warm proof is never rewritten").isEqualTo(warmedAt);
    }

    /**
     * R5-1 (ii) + ADV:CR-4:21: a block nested in the own section of "b-opt" takes the holder name "a-opt:blocks" of
     * option "a-opt". The rule scans nested blocks at every depth, so no option is certifiable: "b-opt" and the
     * sibling "c-opt" included.
     */
    @Test
    void aNestedBlockNamedLikeAHolderCertifiesNoPath() throws Exception {
        for (String kind : new String[] {"HSA", "QDA"}) {
            String base = optionsWithAliasedSection(kind);
            String examId = base.substring(base.lastIndexOf('/') + 1);
            JsonNode warm = check(base);
            assertThat(warm.path("status").asText()).as(kind + " warm: %s", warm.path("paths")).isEqualTo("VALID");
            entityManager.flush();
            entityManager.clear();

            assertThat(jdbc.update("UPDATE exam.exam_structure SET parts = replace(parts::text, '\"b-single\"', '\"a-opt:blocks\"')::jsonb "
                    + "WHERE exam_id = ?::uuid", examId)).isEqualTo(1);
            jdbc.update("UPDATE exam.exam_block_ref SET block_id = 'a-opt:blocks' WHERE exam_id = ?::uuid AND block_id = 'b-single'", examId);

            JsonNode result = check(base);
            assertThat(pathResults(result).values()).as(kind + " no path certified: %s", result.path("paths"))
                    .doesNotContain("VALID");
            collision(result, "a-opt:blocks");
            assertUncertifiable(base, result, PATH_NOT_VALID_422, "a-opt", "b-opt", "c-opt");
        }
    }

    /**
     * R6-2: outside the R-12 population (BCA, subject ANH: no limit, no stamp requirement) the same collision leaves an
     * INVALID run with no VALID path, so publishing is refused as the ordinary 422 PATH_NOT_VALID, not RULES_CHANGED.
     */
    @Test
    void aCollisionOutsideTheLimitedSubjectsIsRefusedAsPathNotValid() throws Exception {
        UUID id = sqlExam("BCA", """
                [{"id":"p","questionCount":10,"participation":{"mode":"CHOICE","choose":1},"options":[
                  {"id":"x-opt","kind":"SUBJECT","code":"ANH","sections":[
                    {"id":"x-opt:blocks","subjectCode":"ANH","questionCount":10,"blocks":[
                      {"id":"x-single","questionType":"SINGLE_CHOICE","questionCount":10}]}]}]}]
                """);
        String base = "/api/v1/admin/exams/" + id;
        JsonNode result = check(base);
        collision(result, "x-opt:blocks");
        assertUncertifiable(base, result, PATH_NOT_VALID_422, "x-opt");
    }

    private void blockRef(UUID exam, String blockId, String sectionId, UUID subject) {
        blockRef(exam, blockId, sectionId, subject, "p");
    }

    private void blockRef(UUID exam, String blockId, String sectionId, UUID subject, String partId) {
        jdbc.update("INSERT INTO exam.exam_block_ref(id, exam_id, block_id, part_id, section_id, subject_item_id) "
                + "VALUES (?, ?, ?, ?, ?, ?)", UUID.randomUUID(), exam, blockId, partId, sectionId, subject);
    }

    /**
     * R5-2: a NORMAL exam (no stored id collides with a holder name) whose authored option id equals the id the
     * code-source part "codes" generates ("codes:QD05"). The authored option's own verdict belongs to (part, option):
     * the path that selects the safe authored sibling and the generated option stays VALID and carries neither error;
     * only the path that selects the authored option reports it. Two flavours of the authored error: the option is
     * unrepresentable (an unsized single-choice block among its direct blocks), or it awaits expert confirmation.
     */
    @Test
    void anAuthoredOptionIdEqualToAGeneratedIdKeepsItsVerdictToItsOwnPart() throws Exception {
        UUID ly = UUID.fromString("00000000-0000-7000-8200-000000000204");
        String safe = """
                {"id":"safe-opt","kind":"SUBJECT","code":"LY","sections":[
                  {"id":"safe-sec","subjectCode":"LY","questionCount":9,"blocks":[
                    {"id":"s-single","questionType":"SINGLE_CHOICE","questionCount":5},
                    {"id":"s-set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,
                     "childAnswerType":"SINGLE_CHOICE"},
                    {"id":"s-fill","questionType":"SHORT_ANSWER","questionCount":1}]}]}
                """;
        String unrepresentable = """
                {"id":"codes:QD05","kind":"SUBJECT","code":"LY","blocks":[
                  {"id":"x-rest","questionType":"SINGLE_CHOICE"}]}
                """;
        String unconfirmed = """
                {"id":"codes:QD05","kind":"SUBJECT","code":"LY","expertConfirmed":false,"sections":[
                  {"id":"x-sec","subjectCode":"LY","questionCount":9,"blocks":[
                    {"id":"x-single","questionType":"SINGLE_CHOICE","questionCount":5},
                    {"id":"x-set","questionType":"QUESTION_SET","questionCount":3,"setCount":1,"setSize":3,
                     "childAnswerType":"SINGLE_CHOICE"},
                    {"id":"x-fill","questionType":"SHORT_ANSWER","questionCount":1}]}]}
                """;
        for (String authored : new String[] {unrepresentable, unconfirmed}) {
            boolean isUnconfirmed = authored == unconfirmed;
            UUID id = sqlExam("QDA", """
                    [{"id":"p","questionCount":9,"participation":{"mode":"CHOICE","choose":1},"options":[
                      %s,%s]},
                     {"id":"codes","questionCount":20,"codeSource":{"source":"GLOBAL_LIST"},"subjectPool":[
                      {"id":"anh","subjectCode":"ANH","questionCount":20,"blocks":[
                        {"id":"anh-single","questionType":"SINGLE_CHOICE","questionCount":20}]}]}]
                    """.formatted(authored, safe));
            for (String block : new String[] {"s-single", "s-set", "s-fill"}) blockRef(id, block, "safe-sec", ly, "p");
            if (isUnconfirmed) {
                for (String block : new String[] {"x-single", "x-set", "x-fill"}) blockRef(id, block, "x-sec", ly, "p");
            }
            blockRef(id, "anh-single", "anh", UUID.fromString("00000000-0000-7000-8200-000000000203"), "codes");
            jdbc.update("UPDATE exam.exam SET question_count = 29 WHERE id = ?", id);

            String as = isUnconfirmed ? "unconfirmed" : "unrepresentable";
            JsonNode result = check("/api/v1/admin/exams/" + id);
            assertThat(codes(result)).as(as).doesNotContain(COLLISION_CODE);
            java.util.Map<String, String> outcome = pathResults(result);
            java.util.Map<String, java.util.Set<String>> codesByPath = new java.util.TreeMap<>();
            for (JsonNode path : result.path("paths")) {
                java.util.Set<String> pathCodes = new java.util.TreeSet<>();
                for (JsonNode list : path.findValues("issues")) for (JsonNode item : list) pathCodes.add(item.path("code").asText());
                codesByPath.put(path.path("pathId").asText(), pathCodes);
            }
            // Both paths must exist, or the assertions below would be skipped: the safe one and the authored one.
            assertThat(outcome).as(as + " paths: %s", result.path("paths"))
                    .containsEntry("safe-opt+codes:QD05", "VALID").containsKey("codes:QD05+codes:QD05");
            assertThat(codesByPath.get("safe-opt+codes:QD05")).as(as + ": the safe path owns neither authored error")
                    .doesNotContain("OPTION_UNCONFIRMED", "SECTION_TOTAL_MISMATCH");
            assertThat(codesByPath.get("codes:QD05+codes:QD05")).as(as + ": the authored path reports its error")
                    .contains(isUnconfirmed ? "OPTION_UNCONFIRMED" : "SECTION_TOTAL_MISMATCH");
            if (!isUnconfirmed) assertThat(outcome).as(as).containsEntry("codes:QD05+codes:QD05", "INVALID");
        }
    }

    /**
     * Three Lý options of one choice part, in the reviewer's order: "b-opt" first, then "a-opt" with nine single-choice
     * direct blocks (the "a-opt:blocks" holder) and no sections, then the sibling "c-opt". Every section is nine R-12
     * clean questions (one set of three, five singles, one short answer).
     */
    private String optionsWithAliasedSection(String kind) throws Exception {
        String base = create(kind, "SUBJECT", null, "LY", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode template = section(edited, "LY");
        ObjectNode single = blockOfType(template, "SINGLE_CHOICE");
        ObjectNode set = blockOfType(template, "QUESTION_SET");
        ObjectNode fill = blockOfType(template, "SHORT_ANSWER");
        ObjectNode bSection = ownSection(template, "b-sec", 9, blockLike(set, "b-set", 3, 1),
                blockLike(single, "b-single", 5, null), blockLike(fill, "b-fill", 1, null));
        ObjectNode cSection = ownSection(template, "c-sec", 9, blockLike(set, "c-set", 3, 1),
                blockLike(single, "c-single", 5, null), blockLike(fill, "c-fill", 1, null));
        ObjectNode part = (ObjectNode) edited.at("/parts/0");
        part.put("questionCount", 9);
        if (part.has("questionCountOnPaper")) part.put("questionCountOnPaper", 9);
        if (part.has("questionCountRequired")) part.put("questionCountRequired", 9);
        part.remove("maxPoints");
        part.putArray("sections");
        part.putObject("participation").put("mode", "CHOICE").put("choose", 1);
        ArrayNode options = part.putArray("options");
        options.addObject().put("id", "b-opt").put("kind", "SUBJECT").put("code", "LY")
                .putArray("sections").add(bSection);
        options.addObject().put("id", "a-opt").put("kind", "SUBJECT").put("code", "LY")
                .putArray("blocks").add(blockLike(single, "a-direct", 9, null));
        options.addObject().put("id", "c-opt").put("kind", "SUBJECT").put("code", "LY")
                .putArray("sections").add(cSection);
        save(base, before, edited);
        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam SET question_count = 9, max_score = NULL WHERE id = ?::uuid",
                base.substring(base.lastIndexOf('/') + 1));
        entityManager.clear();
        return base;
    }

    /**
     * Two Lý options, each with direct blocks of 9 single-choice questions and one stored section of 9. The section of
     * "ly-opt" is stored as "ly-opt-sec" with both R-12 rules broken (three sets, no short answer); the section of
     * "ly2-opt" has one set and one short answer. All ids are distinct; the questions of a path are 18 for the part,
     * the exam and the path, so that a section and the direct blocks of one option agree in size (9 = 9) and nothing
     * but the shared id can tell them apart.
     */
    private String optionsWithDirectBlocks(String kind) throws Exception {
        String base = create(kind, "SUBJECT", null, "LY", null);
        JsonNode before = structure(base);
        ObjectNode edited = before.deepCopy();
        ObjectNode template = section(edited, "LY");
        ObjectNode single = blockOfType(template, "SINGLE_CHOICE");
        ObjectNode set = blockOfType(template, "QUESTION_SET");
        ObjectNode fill = blockOfType(template, "SHORT_ANSWER");
        ObjectNode broken = ownSection(template, "ly-opt-sec", 9, blockLike(set, "ly-opt-sec-set", 9, 3));
        ObjectNode clean = ownSection(template, "ly2-sec", 9, blockLike(single, "ly2-sec-single", 5, null),
                blockLike(set, "ly2-sec-set", 3, 1), blockLike(fill, "ly2-sec-fill", 1, null));
        ObjectNode part = (ObjectNode) edited.at("/parts/0");
        part.put("questionCount", 18);
        if (part.has("questionCountOnPaper")) part.put("questionCountOnPaper", 18);
        if (part.has("questionCountRequired")) part.put("questionCountRequired", 18);
        part.remove("maxPoints");
        part.putArray("sections");
        part.putObject("participation").put("mode", "CHOICE").put("choose", 1);
        ArrayNode options = part.putArray("options");
        ObjectNode colliding = options.addObject().put("id", "ly-opt").put("kind", "SUBJECT").put("code", "LY");
        colliding.putArray("blocks").add(blockLike(single, "ly-opt-direct", 9, null));
        colliding.putArray("sections").add(broken);
        ObjectNode control = options.addObject().put("id", "ly2-opt").put("kind", "SUBJECT").put("code", "LY");
        control.putArray("blocks").add(blockLike(single, "ly2-opt-direct", 9, null));
        control.putArray("sections").add(clean);
        save(base, before, edited);
        // The exam holds the 18 questions and no fixed score; the pending PUT is written first, then the exam row.
        entityManager.flush();
        entityManager.clear();
        jdbc.update("UPDATE exam.exam SET question_count = 18, max_score = NULL WHERE id = ?::uuid", base.substring(base.lastIndexOf('/') + 1));
        entityManager.clear();
        return base;
    }

    /** A copy of the template section under a new id with the given blocks only (no matrix or answer quota of the template). */
    private static ObjectNode ownSection(ObjectNode template, String id, int questionCount, ObjectNode... blocks) {
        ObjectNode copy = template.deepCopy();
        copy.put("id", id).put("questionCount", questionCount);
        copy.remove("matrix");
        copy.remove("answerQuotas");
        ArrayNode array = copy.putArray("blocks");
        for (ObjectNode block : blocks) array.add(block);
        return copy;
    }

    /** A copy of a template block under a new id and count; {@code setCount} makes it that many sets of 3. */
    private static ObjectNode blockLike(ObjectNode like, String id, int questionCount, Integer setCount) {
        ObjectNode block = like.deepCopy();
        block.put("id", id).put("questionCount", questionCount);
        block.remove("matrix");
        if (setCount != null) block.put("setCount", setCount).put("setSize", 3);
        return block;
    }

    private static java.util.Map<String, String> pathResults(JsonNode result) {
        java.util.Map<String, String> outcome = new java.util.TreeMap<>();
        for (JsonNode path : result.path("paths")) outcome.put(path.path("pathId").asText(), path.path("result").asText());
        return outcome;
    }

    // ---- fixtures -----------------------------------------------------------------------------------------

    private String matrixExam(String kind, String subject, int count, String byDifficulty) {
        UUID exam = sqlExam(kind, "[{\"id\":\"p\",\"questionCount\":" + count + ",\"sections\":[{\"id\":\"s\",\"subjectCode\":\"" + subject
                + "\",\"questionCount\":" + count + ",\"matrix\":{\"mode\":\"SEPARATE\",\"unit\":\"COUNT\",\"byGrade\":[],\"byDifficulty\":"
                + byDifficulty + "},\"blocks\":[{\"id\":\"b\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":" + count + "}]}]}]");
        return "/api/v1/admin/exams/" + exam;
    }

    /** One section of 25 questions: the set block (if any), the short-answer block (if any), single choice for the rest. */
    private static String sectionJson(String id, String subject, int sets, int size, int shortAnswers) {
        int single = 25 - sets * size - shortAnswers;
        StringBuilder blocks = new StringBuilder("{\"id\":\"" + id + "-single\",\"questionType\":\"SINGLE_CHOICE\",\"questionCount\":" + single + "}");
        if (sets > 0) {
            blocks.append(",{\"id\":\"").append(id).append("-set\",\"questionType\":\"QUESTION_SET\",\"questionCount\":").append(sets * size)
                    .append(",\"setCount\":").append(sets).append(",\"setSize\":").append(size).append(",\"childAnswerType\":\"SINGLE_CHOICE\"}");
        }
        if (shortAnswers > 0) {
            blocks.append(",{\"id\":\"").append(id).append("-short\",\"questionType\":\"SHORT_ANSWER\",\"questionCount\":").append(shortAnswers).append('}');
        }
        return "{\"id\":\"" + id + "\",\"subjectCode\":\"" + subject + "\",\"questionCount\":25,\"blocks\":[" + blocks + "]}";
    }

    private UUID sqlExam(String kind, String parts) {
        String document = parts.startsWith("[{\"id\":\"p\"") ? parts : "[{\"id\":\"p\",\"questionCount\":50,\"sections\":" + parts + "}]";
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO exam.exam (id,code,code_normalized,name,kind_item_id,scope,timing,question_count,duration_minutes) "
                + "VALUES (?,?,?,'Limits',(SELECT i.id FROM catalog.catalog_item i JOIN catalog.catalog_group g ON g.id = i.group_id "
                + "WHERE g.code = 'EXAM' AND i.code = ?),'FULL','SHARED',50,60)", id, id.toString(), id.toString(), kind);
        jdbc.update("INSERT INTO exam.exam_structure (exam_id,parts,structure_hash) VALUES (?,?::jsonb,?)",
                id, "{\"parts\":" + document + "}", id.toString());
        return id;
    }

    private ArrayNode baBlocks() {
        ArrayNode blocks = mapper.createArrayNode();
        blocks.addObject().put("id", "ba-single").put("questionType", "SINGLE_CHOICE").put("questionCount", 7);
        blocks.addObject().put("id", "ba-set").put("questionType", "QUESTION_SET").put("questionCount", 3)
                .put("setCount", 1).put("setSize", 3).put("childAnswerType", "SINGLE_CHOICE");
        return blocks;
    }

    /** The publish request of every path of the check is refused because the check is not VALID. */
    private void publishRefused(String base, JsonNode check) throws Exception {
        JsonNode exam = json(get(base).with(asUser(Permissions.EXAM_VIEW)), 200);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", exam.path("revision").asLong());
        ArrayNode pathIds = body.putArray("pathIds");
        check.path("paths").forEach(path -> pathIds.add(path.path("pathId").asText()));
        JsonNode refused = json(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content(body.toString()), 422);
        assertThat(refused.path("code").asText()).isEqualTo("PATH_NOT_VALID");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?::uuid",
                Long.class, base.substring(base.lastIndexOf('/') + 1))).isZero();
    }

    private static final String COLLISION_CODE = "STORED_ID_COLLISION";

    /**
     * The one located, blocking structure error of ADV:CR-4:21: exam level (no part, section or option), the stored id
     * that collides in {@code blockId} and {@code location.blockId}. Returns it.
     */
    private static JsonNode collision(JsonNode result, String storedId) {
        List<JsonNode> found = issues(result).stream()
                .filter(item -> COLLISION_CODE.equals(item.path("code").asText())).toList();
        assertThat(found).as("exactly one collision issue in %s", codes(result)).hasSize(1);
        JsonNode item = found.getFirst();
        assertThat(item.path("severity").asText()).isEqualTo("ERROR");
        assertThat(item.path("group").asText()).isEqualTo("STRUCTURE");
        assertThat(item.path("blockId").asText()).isEqualTo(storedId);
        assertThat(item.path("location").path("blockId").asText()).isEqualTo(storedId);
        for (String field : new String[] {"partId", "sectionId", "optionId"}) {
            assertThat(item.path(field).isNull()).as(field + " stays empty at exam level: %s", item).isTrue();
        }
        return item;
    }

    /** The refusal of a publish of an uncertifiable draft: the unstamped HSA|QDA limited-subject run, or the plain INVALID run. */
    private record Refusal(int status, String code, String reason) { }

    private static final Refusal RULES_CHANGED_409 = new Refusal(409, "CHECK_REQUIRED", "RULES_CHANGED");
    private static final Refusal PATH_NOT_VALID_422 = new Refusal(422, "PATH_NOT_VALID", null);

    /**
     * Nothing of the exam is certifiable: the run is INVALID with no VALID path and no witness, every section
     * INCOMPLETE, the run row carries no rules stamp, and publishing any of {@code pathIds} is refused exactly as
     * {@code refusal} says with no version written.
     */
    private void assertUncertifiable(String base, JsonNode result, Refusal refusal, String... pathIds) throws Exception {
        String examId = base.substring(base.lastIndexOf('/') + 1);
        assertThat(result.path("status").asText()).isEqualTo("INVALID");
        assertThat(pathResults(result).values()).as("no path is certified: %s", result.path("paths"))
                .doesNotContain("VALID");
        assertThat(result.path("sectionStates")).as("section states are reported").isNotEmpty();
        for (JsonNode state : result.path("sectionStates")) {
            assertThat(state.path("state").asText()).as("state of %s", state.path("sectionId")).isEqualTo("INCOMPLETE");
        }
        assertThat(jdbc.queryForObject("SELECT result->>'rulesStamp' FROM exam.exam_check_run WHERE exam_id = ?::uuid",
                String.class, examId)).as("an uncertifiable run never stamps").isNull();
        JsonNode witness = mapper.readTree(jdbc.queryForObject("SELECT witness::text FROM exam.exam_check_run WHERE exam_id = ?::uuid",
                String.class, examId));
        assertThat(witness.isArray() && witness.isEmpty()).as("the saved witness array is empty: %s", witness).isTrue();
        for (String pathId : pathIds) {
            ObjectNode request = mapper.createObjectNode().put("expectedRevision",
                    json(get(base).with(asUser(Permissions.EXAM_VIEW)), 200).path("revision").asLong());
            request.putArray("pathIds").add(pathId);
            var response = mockMvc.perform(post(base + "/publish").with(asUser(Permissions.EXAM_PUBLISH))
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType(MediaType.APPLICATION_JSON).content(request.toString())).andReturn().getResponse();
            JsonNode refused = mapper.readTree(response.getContentAsString());
            assertThat(response.getStatus()).as("publish of " + pathId).isEqualTo(refusal.status());
            assertThat(refused.path("code").asText()).as("publish of " + pathId).isEqualTo(refusal.code());
            if (refusal.reason() != null) {
                assertThat(refused.path("fieldErrors").path(0).path("code").asText()).as("reason of " + pathId)
                        .isEqualTo(refusal.reason());
            }
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?::uuid",
                Long.class, examId)).isZero();
    }
}
