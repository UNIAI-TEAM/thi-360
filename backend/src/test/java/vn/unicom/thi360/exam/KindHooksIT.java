package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.exam.application.TemplateMapidResolver;
import vn.unicom.thi360.exam.application.structure.KindCheckRules;
import vn.unicom.thi360.exam.application.structure.KindRuleViolation;
import vn.unicom.thi360.exam.application.structure.KindSaveGate;
import vn.unicom.thi360.exam.domain.ExamContext;
import vn.unicom.thi360.exam.domain.ExamKindStructureRules;
import vn.unicom.thi360.exam.domain.ExamPart;
import vn.unicom.thi360.exam.domain.ExamStructureDocument;
import vn.unicom.thi360.exam.domain.SectionLayout;
import vn.unicom.thi360.exam.tsa.TsaStructureFixtures;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.api.BusinessRuleException;

/** Non-transactional so transaction rollback on KindSaveGate exception is verified against committed DB state. */
class KindHooksIT extends AbstractIntegrationTest {
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;

    @MockitoSpyBean private KindSaveGate kindSaveGate;
    @MockitoSpyBean private KindCheckRules kindCheckRules;
    @MockitoSpyBean private TemplateMapidResolver mapidResolver;

    private final List<UUID> createdExams = new ArrayList<>();
    private final List<String> createdIdempotencyKeys = new ArrayList<>();

    @BeforeEach
    void resetHookSpies() {
        reset(kindSaveGate, kindCheckRules, mapidResolver);
    }

    @AfterEach
    void cleanUpCommittedRows() {
        reset(kindSaveGate, kindCheckRules, mapidResolver);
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
        for (String key : createdIdempotencyKeys) {
            jdbc.update("DELETE FROM shared.idempotency_key WHERE key = ?", key);
        }
        createdExams.clear();
        createdIdempotencyKeys.clear();
    }

    @Test
    void saveGateAndCheckRulesReceiveDistinctContextForSameJsonAndPreviewSkipsCheckRules() throws Exception {
        UUID subjectSixty = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        UUID partSixty = trackExam(TsaStructureFixtures.insertPartExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        UUID subjectFortyFive = trackExam(TsaStructureFixtures.insertSubjectExam(
                jdbc, "TOAN", 45, new BigDecimal("40")));

        List<ExamPart> sameParts = List.of(
                TsaStructureFixtures.partOf("hook-part", 1, "Toán", 60, TsaStructureFixtures.mathSection()));

        ExamContext saveSubjectSixty = saveAndCaptureContext(subjectSixty, sameParts);
        ExamContext savePartSixty = saveAndCaptureContext(partSixty, sameParts);
        ExamContext saveSubjectFortyFive = saveAndCaptureContext(subjectFortyFive, sameParts);

        ExamContext checkSubjectSixty = checkAndCaptureContext(subjectSixty);
        ExamContext checkPartSixty = checkAndCaptureContext(partSixty);
        ExamContext checkSubjectFortyFive = checkAndCaptureContext(subjectFortyFive);

        assertThat(saveSubjectSixty).isNotEqualTo(savePartSixty);
        assertThat(saveSubjectSixty.scope()).isEqualTo("SUBJECT");
        assertThat(saveSubjectSixty.subjectCode()).isEqualTo("TOAN");
        assertThat(savePartSixty.scope()).isEqualTo("PART");
        assertThat(savePartSixty.partCode()).isEqualTo("TOAN");
        assertThat(savePartSixty.subjectCode()).isNull();

        assertThat(saveSubjectSixty).isNotEqualTo(saveSubjectFortyFive);
        assertThat(saveSubjectSixty.durationMinutes()).isEqualTo(60);
        assertThat(saveSubjectFortyFive.durationMinutes()).isEqualTo(45);

        assertThat(checkSubjectSixty).isNotEqualTo(checkPartSixty);
        assertThat(checkSubjectSixty.scope()).isEqualTo("SUBJECT");
        assertThat(checkPartSixty.scope()).isEqualTo("PART");

        assertThat(checkSubjectSixty).isNotEqualTo(checkSubjectFortyFive);
        assertThat(checkSubjectSixty.durationMinutes()).isEqualTo(60);
        assertThat(checkSubjectFortyFive.durationMinutes()).isEqualTo(45);

        reset(kindCheckRules);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/preview", subjectSixty)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"target\":{\"kind\":\"EXAM\"},\"seed\":1}"))
                .andExpect(status().isOk());
        verifyNoInteractions(kindCheckRules);
    }

    @Test
    void everyCheckRuleViolationIsABlockingIssueEvenWithinOneRuleAndSection() throws Exception {
        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        saveAndCaptureContext(examId, List.of(
                TsaStructureFixtures.partOf("hook-part", 1, "Toán", 60, TsaStructureFixtures.mathSection())));
        reset(kindSaveGate, kindCheckRules, mapidResolver);
        doReturn(List.of(
                new KindRuleViolation("TSA_HOOK_PROBE", KindRuleViolation.Severity.CHECK,
                        new KindRuleViolation.Target("tsa-toan", null, "row-1", null, null)),
                new KindRuleViolation("TSA_HOOK_PROBE", KindRuleViolation.Severity.CHECK,
                        new KindRuleViolation.Target("tsa-toan", null, "row-2", null, null))))
                .when(kindCheckRules).check(any(), any(), any());

        JsonNode result = mapper.readTree(mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId)
                        .with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("INVALID"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));

        long probes = result.findValues("issues").stream()
                .flatMap(issues -> java.util.stream.StreamSupport.stream(issues.spliterator(), false))
                .filter(issue -> "TSA_HOOK_PROBE".equals(issue.path("code").asText()))
                .map(issue -> issue.path("key").asText(issue.toString()))
                .distinct().count();
        assertThat(probes).as("two violations of one rule in one section stay two issues").isEqualTo(2);
    }

    @Test
    void staleRevisionRejectsBeforeSaveGateAndSaveGateExceptionRollsBackTransaction() throws Exception {
        UUID examId = trackExam(TsaStructureFixtures.insertSubjectExam(jdbc, "TOAN", 60, new BigDecimal("40")));
        List<ExamPart> initialParts = List.of(TsaStructureFixtures.partOf("p-init", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-init", 40, null, null, null, List.of(), SectionLayout.CUSTOM,
                        List.of(
                                TsaStructureFixtures.singleBlock("blk-init-1", "Đơn 1",
                                        QuestionType.SINGLE_CHOICE, 20),
                                TsaStructureFixtures.singleBlock("blk-init-2", "Đơn 2",
                                        QuestionType.SHORT_ANSWER, 20)))));
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), initialParts).andExpect(status().isOk());

        long revBefore = revisionOf(examId);
        String hashBefore = hashOf(examId);
        List<String> refsBefore = blockRefIds(examId);
        assertThat(refsBefore).containsExactly("blk-init-1", "blk-init-2");

        List<ExamPart> nextParts = List.of(TsaStructureFixtures.partOf("p-init", 1, "Toán", 60,
                TsaStructureFixtures.mathSection("sec-init", 40, null, null, null, List.of(), SectionLayout.CUSTOM,
                        List.of(
                                TsaStructureFixtures.singleBlock("blk-next-1", "Đơn 1 mới",
                                        QuestionType.SINGLE_CHOICE, 25),
                                TsaStructureFixtures.singleBlock("blk-next-2", "Đúng sai mới",
                                        QuestionType.TRUE_FALSE, 15)))));

        reset(kindSaveGate);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revBefore + 99, nextParts)
                .andExpect(status().isPreconditionFailed());
        verifyNoInteractions(kindSaveGate);
        assertThat(revisionOf(examId)).isEqualTo(revBefore);
        assertThat(hashOf(examId)).isEqualTo(hashBefore);
        assertThat(blockRefIds(examId)).isEqualTo(refsBefore);

        reset(kindSaveGate);
        doThrow(new BusinessRuleException("TSA_SAVE_GATE_TEST"))
                .when(kindSaveGate).check(any(), any(), any(), any());
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revBefore, nextParts)
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("TSA_SAVE_GATE_TEST"));
        verify(kindSaveGate, times(1)).check(any(), any(), any(), any());
        assertThat(revisionOf(examId)).isEqualTo(revBefore);
        assertThat(hashOf(examId)).isEqualTo(hashBefore);
        assertThat(blockRefIds(examId)).isEqualTo(refsBefore);

        reset(kindSaveGate);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                        revBefore, nextParts)
                .andExpect(status().isOk());
        verify(kindSaveGate, times(1)).check(any(), any(), any(), any());
        assertThat(revisionOf(examId)).isGreaterThan(revBefore);
        assertThat(hashOf(examId)).isNotEqualTo(hashBefore);
        assertThat(blockRefIds(examId)).containsExactly("blk-next-1", "blk-next-2");
    }

    @Test
    void templateMapidResolverRunsOnceOnWorkingTemplatePathsAndNeverOnCompareOrHashPaths() throws Exception {
        reset(mapidResolver);
        UUID hsaId = createExam(mapper.createObjectNode()
                .put("kind", "HSA")
                .put("scope", "FULL")
                .put("code", "HK-HSA-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "Hooks HSA"));
        verify(mapidResolver, times(1)).resolve(any());

        reset(mapidResolver);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", hsaId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode()
                                .put("expectedRevision", revisionOf(hsaId))
                                .put("scope", "PART")
                                .put("partCode", "TOAN")
                                .toString()))
                .andExpect(status().isOk());
        verify(mapidResolver, times(1)).resolve(any());

        reset(mapidResolver);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", hsaId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode()
                                .put("expectedRevision", revisionOf(hsaId))
                                .put("scope", "SUBJECT")
                                .put("subjectCode", "TOAN")
                                .toString()))
                .andExpect(status().isOk());
        verify(mapidResolver, times(1)).resolve(any());

        UUID hscaId = createExam(mapper.createObjectNode()
                .put("kind", "HSCA")
                .put("scope", "SUBJECT")
                .put("subjectCode", "TOAN")
                .put("durationMinutes", 90)
                .put("code", "HK-HSCA-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "Hooks HSCA"));
        reset(mapidResolver);
        mockMvc.perform(patch("/api/v1/admin/exams/{id}", hscaId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode()
                                .put("expectedRevision", revisionOf(hscaId))
                                .put("scope", "PART")
                                .put("partCode", "P1")
                                .put("subjectCode", "TOAN")
                                .put("durationMinutes", 30)
                                .toString()))
                .andExpect(status().isOk());
        verify(mapidResolver, times(1)).resolve(any());

        JsonNode hsaStruct = structure(hsaId);
        ObjectNode editedParts = (ObjectNode) hsaStruct.path("parts").get(0).deepCopy();
        editedParts.put("durationMinutes", 80);
        ObjectNode putParts = mapper.createObjectNode();
        putParts.set("parts", mapper.createArrayNode().add(editedParts));
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), hsaId,
                hsaStruct.path("revision").asLong(), putParts.path("parts")).andExpect(status().isOk());

        reset(mapidResolver);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", hsaId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode()
                                .put("templateCode", "HSA_SUBJECT_TOAN")
                                .put("confirmReplace", true)
                                .put("expectedRevision", revisionOf(hsaId))
                                .toString()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("EXAM_OVERVIEW_CONFIRM"));
        verify(mapidResolver, times(1)).resolve(any());

        reset(mapidResolver);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/structure/template", hsaId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.createObjectNode()
                                .put("templateCode", "HSA_SUBJECT_TOAN")
                                .put("confirmReplace", true)
                                .put("overviewPolicy", "USE_TEMPLATE")
                                .put("expectedRevision", revisionOf(hsaId))
                                .toString()))
                .andExpect(status().isOk());
        verify(mapidResolver, times(1)).resolve(any());

        Integer totalTemplates = jdbc.queryForObject("SELECT COUNT(*) FROM exam.exam_template", Integer.class);
        assertThat(totalTemplates).isNotNull().isPositive();
        reset(mapidResolver);
        mockMvc.perform(get("/api/v1/admin/exam-templates").with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk());
        verify(mapidResolver, times(1)).resolveAll(argThat(docs -> docs.size() == totalTemplates));
        verify(mapidResolver, never()).resolve(any());

        JsonNode reloadedStruct = structure(hsaId);
        reset(mapidResolver);
        TsaStructureFixtures.putStructureJson(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), hsaId,
                reloadedStruct.path("revision").asLong(), reloadedStruct.path("parts")).andExpect(status().isOk());
        verifyNoInteractions(mapidResolver);

        UUID vactId = createExam(mapper.createObjectNode()
                .put("kind", "VACT")
                .put("scope", "FULL")
                .put("code", "HK-VACT-" + UUID.randomUUID().toString().substring(0, 8))
                .put("name", "Hooks VACT"));
        reset(mapidResolver);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/check", vactId).with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/exams/{id}", vactId).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", vactId).with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk());
        String dupKey = trackKey(UUID.randomUUID().toString());
        String dupBody = mockMvc.perform(post("/api/v1/admin/exams/{id}/duplicate", vactId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", dupKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"VACT Copy\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        trackExam(UUID.fromString(mapper.readTree(dupBody).path("id").asText()));
        verifyNoInteractions(mapidResolver);
    }

    private ExamContext saveAndCaptureContext(UUID examId, List<ExamPart> parts) throws Exception {
        reset(kindSaveGate, kindCheckRules, mapidResolver);
        TsaStructureFixtures.putStructure(mockMvc, mapper, asUser(Permissions.EXAM_MODIFY), examId,
                revisionOf(examId), parts).andExpect(status().isOk());
        ArgumentCaptor<ExamContext> ctxCaptor = ArgumentCaptor.forClass(ExamContext.class);
        ArgumentCaptor<ExamKindStructureRules> rulesCaptor = ArgumentCaptor.forClass(ExamKindStructureRules.class);
        verify(kindSaveGate, times(1)).check(
                ctxCaptor.capture(), any(), any(ExamStructureDocument.class), rulesCaptor.capture());
        verifyNoInteractions(kindCheckRules, mapidResolver);
        assertThat(rulesCaptor.getValue()).isNotNull();
        assertThat(rulesCaptor.getValue().maxBlocksPerPart()).isEqualTo(60);
        assertThat(rulesCaptor.getValue().mapidUnresolvedAllowed()).isTrue();
        return ctxCaptor.getValue();
    }

    private ExamContext checkAndCaptureContext(UUID examId) throws Exception {
        reset(kindSaveGate, kindCheckRules, mapidResolver);
        mockMvc.perform(post("/api/v1/admin/exams/{id}/check", examId).with(asUser(Permissions.EXAM_MODIFY)))
                .andExpect(status().isOk());
        ArgumentCaptor<ExamContext> ctxCaptor = ArgumentCaptor.forClass(ExamContext.class);
        ArgumentCaptor<ExamKindStructureRules> rulesCaptor = ArgumentCaptor.forClass(ExamKindStructureRules.class);
        verify(kindCheckRules, times(1)).check(
                ctxCaptor.capture(), any(ExamStructureDocument.class), rulesCaptor.capture());
        verifyNoInteractions(kindSaveGate, mapidResolver);
        assertThat(rulesCaptor.getValue()).isNotNull();
        return ctxCaptor.getValue();
    }

    private UUID createExam(ObjectNode requestBody) throws Exception {
        String key = trackKey(UUID.randomUUID().toString());
        String response = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(requestBody.toString()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return trackExam(UUID.fromString(mapper.readTree(response).path("id").asText()));
    }

    private JsonNode structure(UUID examId) throws Exception {
        String body = mockMvc.perform(get("/api/v1/admin/exams/{id}/structure", examId)
                        .with(asUser(Permissions.EXAM_VIEW)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return mapper.readTree(body);
    }

    private long revisionOf(UUID examId) {
        return jdbc.queryForObject("SELECT revision FROM exam.exam WHERE id = ?", Long.class, examId);
    }

    private String hashOf(UUID examId) {
        return jdbc.queryForObject("SELECT structure_hash FROM exam.exam_structure WHERE exam_id = ?",
                String.class, examId);
    }

    private List<String> blockRefIds(UUID examId) {
        return jdbc.queryForList(
                "SELECT block_id FROM exam.exam_block_ref WHERE exam_id = ? AND version_no IS NULL ORDER BY block_id",
                String.class, examId);
    }

    private UUID trackExam(UUID examId) {
        createdExams.add(examId);
        return examId;
    }

    private String trackKey(String key) {
        createdIdempotencyKeys.add(key);
        return key;
    }
}
