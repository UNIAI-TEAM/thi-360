package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.domain.AnswerQuota;
import vn.unicom.thi360.exam.domain.AnswerQuotaOperator;
import vn.unicom.thi360.exam.domain.AnswerQuotas;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamSection;
import vn.unicom.thi360.exam.domain.ExamStructureCodec;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.MatrixUnit;
import vn.unicom.thi360.exam.domain.QuestionBlock;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Non-transactional so check, preview, and publish read committed exam and question bank state. */
class TsaPublishDurationIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private PublishedExamPort publishedExams;

    private final List<UUID> createdExams = new ArrayList<>();
    private final List<UUID> createdParentQuestions = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @AfterEach
    void cleanUp() {
        for (UUID examId : createdExams) {
            for (String table : List.of(
                    "questionbank.question_usage_ledger",
                    "exam.exam_check_unit",
                    "exam.exam_check_job",
                    "exam.exam_block_ref",
                    "exam.exam_version",
                    "exam.exam_check_run",
                    "exam.exam_structure",
                    "exam.exam_listing")) {
                jdbc.update("DELETE FROM " + table + " WHERE exam_id = ?", examId);
            }
            jdbc.update("DELETE FROM shared.outbox_event WHERE payload->>'examId' = ? OR payload->>'targetId' = ?",
                    examId.toString(), examId.toString());
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();

        for (UUID parentId : createdParentQuestions) {
            jdbc.update("DELETE FROM questionbank.question_usage_ledger WHERE question_id = ? "
                    + "OR question_id IN (SELECT id FROM questionbank.question WHERE parent_id = ?)",
                    parentId, parentId);
            jdbc.update("DELETE FROM questionbank.question_version WHERE question_id IN "
                    + "(SELECT id FROM questionbank.question WHERE parent_id = ?)", parentId);
            jdbc.update("DELETE FROM questionbank.question WHERE parent_id = ?", parentId);
            jdbc.update("DELETE FROM questionbank.question_version WHERE question_id = ?", parentId);
            jdbc.update("DELETE FROM questionbank.question WHERE id = ?", parentId);
        }
        createdParentQuestions.clear();

        for (String key : createdIdempotencyKeys) {
            jdbc.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
        }
        createdIdempotencyKeys.clear();
    }

    @Test
    void subjectExamWithoutDurationBlocksPublishWithDurationFieldErrorWhilePreviewOpens() throws Exception {
        seedPlayableBiologySets();

        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", null, new BigDecimal("6")));
        ExamListingFixture.fill(jdbc, examId);

        ExamSection section = sinhSixQuestionSection();
        ExamPart partWithoutDuration = TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", null, section);

        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(partWithoutDuration)).andExpect(status().isOk());

        // TSA AC 42: preview stays open even when the SUBJECT exam lacks duration.
        mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("GENERATED"))
                .andExpect(jsonPath("$.paper.totalQuestions").value(6));

        JsonNode checkInvalid = check(examId);
        assertThat(checkInvalid.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> errorIssues = collectErrorIssues(checkInvalid);
        assertThat(errorIssues).hasSize(1);
        JsonNode durationIssue = errorIssues.getFirst();
        assertThat(durationIssue.path("code").asText()).isEqualTo("EXAM_DURATION_REQUIRED");
        assertThat(durationIssue.path("field").asText()).isEqualTo("durationMinutes");

        publish(examId, "default")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
        assertThat(publishedVersionCount(examId)).isZero();

        // Real PER_PART TSA SUBJECT exams store part duration via PUT /structure, keeping exam.durationMinutes null.
        ExamPart partWith30 = TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", 30, section);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), List.of(partWith30)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?",
                Integer.class, examId)).isNull();

        JsonNode checkValid = check(examId);
        assertThat(checkValid.path("status").asText()).isEqualTo("VALID");
        assertThat(collectErrorIssues(checkValid)).isEmpty();

        publish(examId, "default")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        assertThat(publishedVersionCount(examId)).isEqualTo(1);

        PublishedExamPort.ServingExam serving = publishedExams.findServing(examId).orElseThrow();
        assertThat(serving.version().durationMinutes()).isNull();
        assertThat(serving.version().parts()).singleElement().satisfies(part -> {
            assertThat(part.durationMinutes()).isEqualTo(30);
            assertThat(part.paths()).singleElement().satisfies(path -> {
                assertThat(path.pathId()).isEqualTo("default");
                assertThat(path.durationMinutes()).isEqualTo(30);
            });
        });
        assertThat(serving.servingPaths()).singleElement().satisfies(path -> {
            assertThat(path.pathId()).isEqualTo("default");
            assertThat(path.durationMinutes()).isEqualTo(30);
            assertThat(path.parts()).singleElement()
                    .satisfies(partPath -> assertThat(partPath.durationMinutes()).isEqualTo(30));
        });
    }

    @Test
    void partDurationZeroAndExamOnlyDurationStillBlockSubjectPublish() throws Exception {
        seedPlayableBiologySets();
        ExamSection section = sinhSixQuestionSection();

        UUID zeroPartExamId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", null, new BigDecimal("6")));
        ExamListingFixture.fill(jdbc, zeroPartExamId);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), zeroPartExamId,
                        revisionOf(zeroPartExamId),
                        List.of(TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", 0, section)))
                .andExpect(status().isOk());

        JsonNode zeroCheck = check(zeroPartExamId);
        assertThat(zeroCheck.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> zeroErrors = collectErrorIssues(zeroCheck);
        assertThat(zeroErrors).hasSize(1);
        assertThat(zeroErrors.getFirst().path("code").asText()).isEqualTo("EXAM_DURATION_REQUIRED");
        assertThat(zeroErrors.getFirst().path("field").asText()).isEqualTo("durationMinutes");
        publish(zeroPartExamId, "default")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
        assertThat(publishedVersionCount(zeroPartExamId)).isZero();

        UUID examOnlyDurationId = trackExam(
                TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", null, new BigDecimal("6")));
        ExamListingFixture.fill(jdbc, examOnlyDurationId);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examOnlyDurationId,
                        revisionOf(examOnlyDurationId),
                        List.of(TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", null, section)))
                .andExpect(status().isOk());

        ObjectNode patchBody = mapper.createObjectNode()
                .put("expectedRevision", revisionOf(examOnlyDurationId))
                .put("durationMinutes", 30);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", examOnlyDurationId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(patchBody.toString()))
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT duration_minutes FROM exam.exam WHERE id = ?",
                Integer.class, examOnlyDurationId)).isEqualTo(30);

        JsonNode examOnlyCheck = check(examOnlyDurationId);
        assertThat(examOnlyCheck.path("status").asText()).isEqualTo("INVALID");
        List<JsonNode> examOnlyErrors = collectErrorIssues(examOnlyCheck);
        assertThat(examOnlyErrors).hasSize(1);
        assertThat(examOnlyErrors.getFirst().path("code").asText()).isEqualTo("EXAM_DURATION_REQUIRED");
        assertThat(examOnlyErrors.getFirst().path("field").asText()).isEqualTo("durationMinutes");
        publish(examOnlyDurationId, "default")
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("PATH_NOT_VALID"));
        assertThat(publishedVersionCount(examOnlyDurationId)).isZero();
    }

    @Test
    void tsaSubjectCheckNeverEmitsHsaScienceLimitsWhileHsaControlRaisesBoth() throws Exception {
        QuestionBlock twoSetsOfFive = new QuestionBlock("sinh-2x5", "Sinh 2x5", QuestionType.QUESTION_SET,
                10, 2, 5, null, null, null, null, null, BigDecimal.ONE, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        ExamSection noQuotasSection = new ExamSection("sec-sinh", "SINH", 10, null, null, null, null,
                List.of(twoSetsOfFive), List.of(), null, null, List.of(), null, null, List.of());
        List<ExamPart> noQuotasParts = List.of(
                TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", 30, noQuotasSection));

        UUID hsaControlId = trackExam(TsaStructureFixtures.insertExam(
                jdbc, "hsa", "SUBJECT", null, "SINH", "SHARED", 30, new BigDecimal("10")));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), hsaControlId,
                revisionOf(hsaControlId), noQuotasParts).andExpect(status().isOk());
        assertThat(collectAllIssueCodes(check(hsaControlId)))
                .contains("SECTION_SET_COUNT_RANGE", "SHORT_ANSWER_MIN");

        // Bypass save gate on TSA with the identical no-quota 2x5 structure so both R-12 checks are exercised directly.
        UUID tsaRawId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", null, new BigDecimal("10")));
        String noQuotasJson = new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(noQuotasParts));
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = 'seeded-tsa-2x5' WHERE exam_id = ?",
                noQuotasJson, tsaRawId);
        assertThat(collectAllIssueCodes(check(tsaRawId)))
                .doesNotContain("SECTION_SET_COUNT_RANGE", "SHORT_ANSWER_MIN")
                .contains("NUMERIC_ANSWER_REQUIRED");

        UUID tsaSavedId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "SINH", null, new BigDecimal("10")));
        ExamSection tsaSection = new ExamSection("sec-sinh", "SINH", 10, null,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, null,
                List.of(twoSetsOfFive), List.of(), null, null, List.of(), null, null, List.of());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), tsaSavedId,
                        revisionOf(tsaSavedId),
                        List.of(TsaStructureFixtures.partOf("p-sinh", 1, "Sinh học", 30, tsaSection)))
                .andExpect(status().isOk());
        assertThat(collectAllIssueCodes(check(tsaSavedId)))
                .doesNotContain("SECTION_SET_COUNT_RANGE", "SHORT_ANSWER_MIN");
    }

    @ParameterizedTest
    @CsvSource({"LY,14", "HOA,13", "SINH,13"})
    void sameScienceStructureUnderPartAndSubjectGivesEachScopesConclusion(String subjectCode, int lockedCount)
            throws Exception {
        QuestionBlock tenSet = new QuestionBlock("sci-set", subjectCode + " chùm", QuestionType.QUESTION_SET,
                10, 2, 5, null, null, null, null, null, BigDecimal.ONE, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        ExamSection tenSection = new ExamSection("sec-sci", subjectCode, 10, null,
                TsaStructureFixtures.scienceDefaultAnswerQuotas(), null, null,
                List.of(tenSet), List.of(), null, null, List.of(), null, null, List.of());
        List<ExamPart> sameParts = List.of(TsaStructureFixtures.partOf("p-sci", 1, subjectCode, 60, tenSection));
        JsonNode samePartsJson = new ExamStructureCodec(mapper)
                .writeParts(new ExamStructureDocument(sameParts)).path("parts");

        UUID partExamId = trackExam(TsaStructureFixtures.insertPartExam(
                jdbc, "KHOA_HOC", 60, new BigDecimal("10")));
        long partRevBefore = revisionOf(partExamId);
        String partHashBefore = hashOf(partExamId);
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        partExamId, partRevBefore, samePartsJson)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("KIND_SECTION_COUNT_LOCKED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].questionCount"));
        assertThat(revisionOf(partExamId)).isEqualTo(partRevBefore);
        assertThat(hashOf(partExamId)).isEqualTo(partHashBefore);

        UUID fullExamId = trackExam(TsaStructureFixtures.insertFullExam(jdbc, 150, new BigDecimal("10")));
        long fullRevBefore = revisionOf(fullExamId);
        String fullHashBefore = hashOf(fullExamId);
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        fullExamId, fullRevBefore, samePartsJson)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("EXAM_STRUCTURE_INVALID"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("KIND_SECTION_COUNT_LOCKED"))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("parts[0].sections[0].questionCount"));
        assertThat(revisionOf(fullExamId)).isEqualTo(fullRevBefore);
        assertThat(hashOf(fullExamId)).isEqualTo(fullHashBefore);

        UUID subjectExamId = trackExam(TsaStructureFixtures.insertSubjectExam(
                jdbc, subjectCode, 30, new BigDecimal("10")));
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        subjectExamId, revisionOf(subjectExamId), samePartsJson)
                .andExpect(status().isOk());

        // Bypass save gate via JDBC to verify the check-time rules enforce the same scope boundary.
        String storedJson = new ExamStructureCodec(mapper).writeString(new ExamStructureDocument(sameParts));
        jdbc.update("UPDATE exam.exam_structure SET parts = ?::jsonb, structure_hash = 'seeded-part' WHERE exam_id = ?",
                storedJson, partExamId);
        assertThat(collectErrorIssues(check(partExamId)))
                .extracting(issue -> issue.path("code").asText())
                .contains("KIND_SECTION_COUNT_LOCKED");
        assertThat(collectErrorIssues(check(subjectExamId)))
                .extracting(issue -> issue.path("code").asText())
                .doesNotContain("KIND_SECTION_COUNT_LOCKED");

        UUID partLockedId = trackExam(TsaStructureFixtures.insertPartExam(
                jdbc, "KHOA_HOC", 60, BigDecimal.valueOf(lockedCount)));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY),
                        partLockedId, revisionOf(partLockedId),
                        List.of(TsaStructureFixtures.partOf("p-sci-ok", 1, subjectCode, 60,
                                TsaStructureFixtures.scienceSection(subjectCode))))
                .andExpect(status().isOk());
    }

    private ExamSection sinhSixQuestionSection() {
        AnswerQuotas quotas = new AnswerQuotas(MatrixUnit.COUNT, List.of(
                new AnswerQuota(QuestionType.SINGLE_CHOICE, new BigDecimal("5")),
                new AnswerQuota(QuestionType.SHORT_ANSWER, BigDecimal.ONE,
                        AnswerQuotaOperator.AT_LEAST, TsaStructureFixtures.NUMERIC_FORMATS)
        ));
        QuestionBlock setBlock = new QuestionBlock("sinh-set", "Chùm Sinh", QuestionType.QUESTION_SET,
                6, 2, 3, null, null, null, null, null, BigDecimal.ONE, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null);
        return new ExamSection("sec-sinh", "SINH", 6, null, quotas, null, null,
                List.of(setBlock), List.of(), null, null, List.of(), null, null, List.of());
    }

    private void seedPlayableBiologySets() {
        UUID sinhId = jdbc.queryForObject(
                "SELECT id FROM catalog.catalog_item WHERE group_id = ? AND code = 'SINH'",
                UUID.class, TsaStructureFixtures.SUBJECT_GROUP);
        seedBiologyQuestionSet(sinhId, "SINGLE_CHOICE", "SINGLE_CHOICE", "SINGLE_CHOICE");
        seedBiologyQuestionSet(sinhId, "SINGLE_CHOICE", "SINGLE_CHOICE", "SHORT_ANSWER");
    }

    private void seedBiologyQuestionSet(UUID subjectId, String... childTypes) {
        UUID parentId = UUID.randomUUID();
        createdParentQuestions.add(parentId);
        jdbc.update("""
                INSERT INTO questionbank.question (id, code, type, status, subject_item_id, current_version_no, points)
                VALUES (?, ?, 'QUESTION_SET', 'READY', ?, 1, ?)
                """, parentId, "SINH-SET-" + parentId, subjectId, BigDecimal.valueOf(childTypes.length));

        ArrayNode childrenArray = mapper.createArrayNode();
        for (int i = 0; i < childTypes.length; i++) {
            UUID childId = UUID.randomUUID();
            String type = childTypes[i];
            jdbc.update("""
                    INSERT INTO questionbank.question (id, code, type, status, parent_id, position, current_version_no, points)
                    VALUES (?, ?, ?, 'READY', ?, ?, 1, 1)
                    """, childId, "SINH-CH-" + childId, type, parentId, i);
            ObjectNode childBody = childBodyNode(type);
            ObjectNode childSnapshot = mapper.createObjectNode()
                    .put("content", "Câu con " + type)
                    .put("points", 1);
            childSnapshot.set("body", childBody);
            jdbc.update("""
                    INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                    VALUES (?, 1, ?::jsonb)
                    """, childId, childSnapshot.toString());

            // ExamCheckUnitEvidence reads child playability from parentSnapshot.body.children[].body.
            ObjectNode childEntry = childrenArray.addObject()
                    .put("id", childId.toString())
                    .put("content", "Câu con " + type)
                    .put("points", 1);
            childEntry.set("body", childBody.deepCopy());
        }

        ObjectNode parentBody = mapper.createObjectNode()
                .put("type", "QUESTION_SET")
                .put("passage", "Đoạn ngữ liệu Sinh học");
        parentBody.set("children", childrenArray);
        ObjectNode parentSnapshot = mapper.createObjectNode()
                .put("content", "Câu chùm Sinh học")
                .put("points", childTypes.length);
        parentSnapshot.set("body", parentBody);

        jdbc.update("""
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot)
                VALUES (?, 1, ?::jsonb)
                """, parentId, parentSnapshot.toString());
    }

    private ObjectNode childBodyNode(String type) {
        ObjectNode body = mapper.createObjectNode().put("type", type);
        if ("SHORT_ANSWER".equals(type)) {
            body.putArray("answers").add("42");
            body.put("answerFormat", "INTEGER");
        } else {
            ArrayNode options = body.putArray("options");
            options.addObject().put("id", "a").put("content", "A").put("correct", true);
            options.addObject().put("id", "b").put("content", "B").put("correct", false);
            options.addObject().put("id", "c").put("content", "C").put("correct", false);
            options.addObject().put("id", "d").put("content", "D").put("correct", false);
        }
        return body;
    }

    private JsonNode check(UUID examId) throws Exception {
        String body = mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private org.springframework.test.web.servlet.ResultActions publish(UUID examId, String... pathIds) throws Exception {
        String key = UUID.randomUUID().toString();
        createdIdempotencyKeys.add(key);
        ObjectNode body = mapper.createObjectNode().put("expectedRevision", revisionOf(examId));
        ArrayNode paths = body.putArray("pathIds");
        for (String pathId : pathIds) {
            paths.add(pathId);
        }
        return mockMvc.perform(post("/api/v1/admin/exams/{id}/publish", examId)
                .with(asUser(Permissions.EXAM_PUBLISH))
                .header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body.toString()));
    }

    private static List<JsonNode> collectErrorIssues(JsonNode checkResult) {
        List<JsonNode> errors = new ArrayList<>();
        for (JsonNode group : checkResult.path("groups")) {
            for (JsonNode issue : group.path("issues")) {
                if ("ERROR".equals(issue.path("severity").asText())) {
                    errors.add(issue);
                }
            }
        }
        return errors;
    }

    private static Set<String> collectAllIssueCodes(JsonNode checkResult) {
        Set<String> codes = new LinkedHashSet<>();
        for (JsonNode group : checkResult.path("groups")) {
            for (JsonNode issue : group.path("issues")) {
                codes.add(issue.path("code").asText());
            }
        }
        return codes;
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private String hashOf(UUID examId) {
        return jdbc.queryForObject("SELECT structure_hash FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
    }

    private long publishedVersionCount(UUID examId) {
        return jdbc.queryForObject("SELECT count(*) FROM exam.exam_version WHERE exam_id = ?", Long.class, examId);
    }

    private UUID trackExam(UUID examId) {
        createdExams.add(examId);
        return examId;
    }
}
