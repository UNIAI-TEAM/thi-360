package vn.unicom.thi360.exam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.essay.EssayDraftTestSupport;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class ExamAiEssayDraftIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private AiTaskWorker worker;
    @Autowired private CatalogLookup catalogLookup;
    @MockitoSpyBean private AuditRecorder auditRecorder;

    private EssayDraftTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        reset(auditRecorder);
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        jdbc.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
        fixtures = new EssayDraftTestSupport(
                jdbc, mapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider
                .expectKey("sk-exam-toggle-1111")
                .chatReply(
                        """
                        {
                          "criteria": [{"id": "c1", "points": 8, "reason": "Đạt yêu cầu."}],
                          "points": 8,
                          "summary": "Bài tốt.",
                          "confidence": "HIGH"
                        }
                        """,
                        "gpt-6.1-terra",
                        90,
                        35);
        AiTaskTestSupport.configureMain(
                jdbc,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-exam-toggle-1111");
    }

    @AfterEach
    void tearDown() {
        reset(auditRecorder);
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbc);
        jdbc.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
    }

    @Test
    void togglePersistsKeepsValidAndNoUnpublishedChangesAndWorksWhenWorkingHasNoEssay() throws Exception {
        String code = "HSA-AI-" + UUID.randomUUID().toString().substring(0, 8);
        String createdJson = mockMvc.perform(post("/api/v1/admin/exams")
                        .with(asUser(Permissions.EXAM_MODIFY, Permissions.EXAM_VIEW))
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"kind\":\"HSA\",\"scope\":\"FULL\",\"name\":\"AI Toggle Test\",\"code\":\""
                                + code + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.aiEssayDraft").value(false))
                .andReturn()
                .getResponse()
                .getContentAsString();
        UUID examId = UUID.fromString(mapper.readTree(createdJson).path("id").asText());

        try {
            // Simulate a published VALID exam whose working copy has no essays (has_essay=false)
            // while a serving version attempt still has an essay item.
            jdbc.update(
                    """
                    UPDATE exam.exam
                    SET status = 'PUBLISHED',
                        serving_version = 1,
                        check_status = 'VALID',
                        has_unpublished_changes = false,
                        has_essay = false
                    WHERE id = ?
                    """,
                    examId);
            jdbc.update(
                    """
                    INSERT INTO exam.exam_check_run (
                        id, exam_id, exam_revision, structure_hash, config_snapshot,
                        profile_revision, catalog_revision, input_fingerprint,
                        source_revisions, result, witness, checked_at, duration_ms
                    )
                    SELECT ?, e.id, e.revision, s.structure_hash,
                           jsonb_build_object(
                               'kindItemId', e.kind_item_id,
                               'scope', e.scope,
                               'partCode', e.part_code,
                               'subjectItemId', e.subject_item_id,
                               'templateCode', e.template_code,
                               'structureYear', e.structure_year,
                               'matrixYear', e.matrix_year,
                               'yearsConfirmed', e.years_confirmed,
                               'timing', e.timing,
                               'durationMinutes', e.duration_minutes,
                               'maxScore', e.max_score,
                               'referenceMax', e.reference_max,
                               'practiceScoring', e.practice_scoring
                           ) || CASE WHEN cardinality(e.part_codes) > 1
                                     THEN jsonb_build_object('partCodes', to_jsonb(e.part_codes))
                                     ELSE '{}'::jsonb END,
                           p.revision, ?, 'test-fp', '{}'::jsonb,
                           '{"status":"VALID"}'::jsonb, '{}'::jsonb, now(), 1
                    FROM exam.exam e
                    LEFT JOIN exam.exam_structure s ON s.exam_id = e.id
                    LEFT JOIN exam.exam_kind_profile p ON p.exam_item_id = e.kind_item_id
                    WHERE e.id = ?
                    """,
                    UUID.randomUUID(),
                    catalogLookup.revision(),
                    examId);

            // Missing EXAM.MODIFY -> 403 and flag unchanged
            mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", examId)
                            .with(asUser(Permissions.EXAM_VIEW))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":true}"))
                    .andExpect(status().isForbidden());
            assertThat(jdbc.queryForObject("SELECT ai_essay_draft FROM exam.exam WHERE id = ?", Boolean.class, examId))
                    .isFalse();

            // Enable toggle with EXAM.MODIFY -> persists, VALID & has_unpublished_changes=false unchanged
            mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", examId)
                            .with(asUser(Permissions.EXAM_MODIFY))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"enabled\":true}"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled").value(true));

            mockMvc.perform(get("/api/v1/admin/exams/{id}", examId)
                            .with(asUser(Permissions.EXAM_VIEW)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.aiEssayDraft").value(true))
                    .andExpect(jsonPath("$.check.status").value("VALID"))
                    .andExpect(jsonPath("$.hasUnpublishedChanges").value(false));

            // Attempt on serving version with an essay still triggers AI draft task even though working copy has_essay=false
            UUID student = fixtures.createStudent("exam-toggle-serving");
            UUID qId = fixtures.insertEssayQuestion(
                    "ESY-SRV",
                    "<p>Viết đoạn văn.</p>",
                    "Chấm chuẩn.",
                    List.of(EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "1")),
                    null,
                    null,
                    List.of());
            var attempt = fixtures.createGradingAttempt(student, examId);
            UUID itemId = fixtures.insertEssayItem(attempt, 1, qId, 1, new BigDecimal("10.00"), "<p>Bài làm học viên.</p>", 4);

            attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
            while (outboxRelay.relayBatch() > 0) {
            }
            worker.drainAll();

            Integer tasks = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                    Integer.class,
                    itemId.toString());
            assertThat(tasks).isEqualTo(1);
            assertThat(jdbc.queryForObject(
                            "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, itemId))
                    .isEqualTo("READY");
        } finally {
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
    }

    @Test
    void audit() throws Exception {
        UUID examId = fixtures.insertExam(false);

        // 403 writes no audit
        mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", examId)
                        .with(asUser(Permissions.EXAM_VIEW))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isForbidden());

        // 200 writes EXAM_AI_ESSAY_DRAFT_CHANGED
        mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        while (outboxRelay.relayBatch() > 0) {
        }

        List<Map<String, Object>> events = jdbc.queryForList(
                """
                SELECT actor_id, target_type, target_id, before::text AS before_txt, after::text AS after_txt
                FROM audit.audit_event
                WHERE action = 'EXAM_AI_ESSAY_DRAFT_CHANGED' AND target_id = ?
                """,
                examId.toString());
        assertThat(events).hasSize(1);
        Map<String, Object> ev = events.getFirst();
        assertThat(ev.get("actor_id")).isNotNull();
        assertThat(ev.get("target_type")).isEqualTo("EXAM");
        JsonNode before = mapper.readTree((String) ev.get("before_txt"));
        JsonNode after = mapper.readTree((String) ev.get("after_txt"));
        assertThat(before.path("aiEssayDraft").asBoolean()).isFalse();
        assertThat(after.path("aiEssayDraft").asBoolean()).isTrue();
    }

    @Test
    void auditFailureRollsBack() throws Exception {
        UUID examId = fixtures.insertExam(false);
        doThrow(new RuntimeException("Simulated audit failure"))
                .when(auditRecorder)
                .record(any());

        mockMvc.perform(patch("/api/v1/admin/exams/{id}/ai-essay-draft", examId)
                        .with(asUser(Permissions.EXAM_MODIFY))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\":true}"))
                .andExpect(status().is5xxServerError());

        Boolean stored = jdbc.queryForObject(
                "SELECT ai_essay_draft FROM exam.exam WHERE id = ?", Boolean.class, examId);
        assertThat(stored).isFalse();
    }
}
