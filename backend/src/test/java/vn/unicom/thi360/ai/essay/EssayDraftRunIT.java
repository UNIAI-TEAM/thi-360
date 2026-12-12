package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.ai.application.task.AiTaskWorker;
import vn.unicom.thi360.ai.domain.ApiStyle;
import vn.unicom.thi360.ai.domain.ProviderKind;
import vn.unicom.thi360.ai.infrastructure.AiSecretCipher;
import vn.unicom.thi360.ai.support.FakeAiProvider;
import vn.unicom.thi360.ai.task.AiTaskTestSupport;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftRunIT extends AbstractIntegrationTest {

    private static final String VALID_JSON = """
            {
              "criteria": [
                {"id": "c1", "points": 4, "reason": "Đủ ý chính."},
                {"id": "c2", "points": 4, "reason": "Diễn đạt tốt."}
              ],
              "points": 8,
              "summary": "Bài viết tốt.",
              "confidence": "HIGH"
            }
            """;

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private EntitlementGrantService grantService;
    @Autowired private EntitlementPort entitlementPort;
    @Autowired private QuestionAssetRepository assetRepository;
    @Autowired private ObjectStorage objectStorage;
    @Autowired private AiSecretCipher secretCipher;
    @Autowired private AttemptGradingService attemptGradingService;
    @Autowired private OutboxRelay outboxRelay;
    @Autowired private AiTaskWorker worker;

    private EssayDraftTestSupport fixtures;
    private FakeAiProvider fakeProvider;

    @BeforeEach
    void setUp() throws Exception {
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
        fixtures = new EssayDraftTestSupport(
                jdbcTemplate, objectMapper, grantService, entitlementPort, assetRepository, objectStorage);
        fakeProvider = new FakeAiProvider();
        fakeProvider.expectKey("sk-essay-run-1111").chatReply(VALID_JSON, "gpt-6.1-terra", 100, 40);
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-run-1111");
    }

    @AfterEach
    void tearDown() {
        if (fakeProvider != null) {
            fakeProvider.close();
        }
        fixtures.cleanup();
        AiTaskTestSupport.cleanAiRuntimeTables(jdbcTemplate);
        jdbcTemplate.update("DELETE FROM shared.outbox_event WHERE topic = 'attempt.essay-pending'");
    }

    @Test
    void enforcesR4StateTablePermissionsAndAssignmentScope() throws Exception {
        UUID student = fixtures.createStudent("essay-run");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-RUN",
                "<p>Viết đoạn văn nghị luận.</p>",
                "Chấm theo 2 tiêu chí.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "5"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "5")),
                null,
                null,
                List.of());

        // 1. FAILED -> manual run creates new task, valid result -> READY; GENERATING & READY -> 409
        fakeProvider.chatReply("bad-json", "gpt-6.1-terra", 50, 10);
        var failedAttempt = fixtures.createGradingAttempt(student, examId);
        UUID failedItem = fixtures.insertEssayItem(
                failedAttempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài cần chạy lại.</p>", 4);
        attemptGradingService.gradeFinishedAttempt(failedAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, failedItem))
                .isEqualTo("FAILED");

        // Missing GRADING.MODIFY -> 403
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", failedItem)
                        .with(asUser(Permissions.GRADING_VIEW)))
                .andExpect(status().isForbidden());

        // Assigned to another grader -> non-platform admin with GRADING.MODIFY gets 404
        UUID otherGrader = UUID.randomUUID();
        UUID callerGrader = UUID.randomUUID();
        Timestamp now = Timestamp.from(Instant.now());
        jdbcTemplate.update(
                """
                INSERT INTO attempt.essay_assignment (item_id, assignee_id, round, sla_start_at, due_at, version)
                VALUES (?, ?, 'FIRST', ?, ?, 0)
                ON CONFLICT (item_id) DO UPDATE SET
                    assignee_id = EXCLUDED.assignee_id,
                    round = EXCLUDED.round,
                    sla_start_at = EXCLUDED.sla_start_at,
                    due_at = EXCLUDED.due_at,
                    version = attempt.essay_assignment.version + 1
                """,
                failedItem,
                otherGrader,
                now,
                Timestamp.from(Instant.now().plusSeconds(86400)));
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", failedItem)
                        .with(asUser(callerGrader, "grader-other", Permissions.GRADING_MODIFY)))
                .andExpect(status().isNotFound());

        // Platform admin bypasses assignment scope -> 202 ACCEPTED
        fakeProvider.chatReply(VALID_JSON, "gpt-6.1-terra", 100, 40);
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", failedItem)
                        .with(asPlatformAdmin()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("GENERATING"));

        // While GENERATING -> 409 AI_DRAFT_NOT_RUNNABLE
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", failedItem)
                        .with(asPlatformAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        worker.drainAll();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, failedItem))
                .isEqualTo("READY");
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                        Integer.class,
                        failedItem.toString()))
                .isEqualTo(2);

        // Already READY -> 409 AI_DRAFT_NOT_RUNNABLE
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", failedItem)
                        .with(asPlatformAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        // 2. Submitted when global AI paused -> 409 while paused; re-enable -> 202 runnable
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                false,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-run-1111");
        var pausedAttempt = fixtures.createGradingAttempt(student, examId);
        UUID pausedItem = fixtures.insertEssayItem(
                pausedAttempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài lúc AI tạm ngưng.</p>", 5);
        attemptGradingService.gradeFinishedAttempt(pausedAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT auto_decision FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, pausedItem))
                .isEqualTo("SKIPPED_AI_PAUSED");

        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", pausedItem)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                3L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-run-1111");
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", pausedItem)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("GENERATING"));
        worker.drainAll();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT state FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, pausedItem))
                .isEqualTo("READY");

        // 3. Unreadable image (no VISION configured and no cached media_text) -> SKIPPED_MEDIA and manual run -> 409
        UUID imgAsset = fixtures.saveAsset(
                student, QuestionAssetKind.IMAGE, "fig.png", "image/png", new byte[] {1, 2, 3, 4}, true);
        UUID imgQuestion = fixtures.insertEssayQuestion(
                "ESY-IMG",
                "<p>Phân tích ảnh <img data-asset-id=\"" + imgAsset + "\"/></p>",
                "Chấm theo ảnh.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "5"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "5")),
                null,
                null,
                List.of(imgAsset));
        var imgAttempt = fixtures.createGradingAttempt(student, examId);
        UUID imgItem = fixtures.insertEssayItem(
                imgAttempt, 1, imgQuestion, 1, new BigDecimal("10.00"), "<p>Bài làm về ảnh.</p>", 4);
        attemptGradingService.gradeFinishedAttempt(imgAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT auto_decision FROM attempt.essay_ai_draft WHERE item_id = ?", String.class, imgItem))
                .isEqualTo("SKIPPED_MEDIA");
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", imgItem)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        // 4. FINAL item -> 409 and no new task
        UUID examOffId = fixtures.insertExam(false);
        var finalAttempt = fixtures.createGradingAttempt(student, examOffId);
        UUID finalItem = fixtures.insertEssayItem(
                finalAttempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài đã chốt.</p>", 3);
        attemptGradingService.gradeFinishedAttempt(finalAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }

        MvcResult claimRes = mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/claim", finalItem)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        long version = objectMapper.readTree(claimRes.getResponse().getContentAsString()).path("version").asLong();
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/finalize", finalItem)
                        .with(asPlatformAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "expectedVersion": %d,
                                  "points": 8,
                                  "criteria": [{"id":"c1","points":4},{"id":"c2","points":4}],
                                  "comment": "Chốt xong"
                                }
                                """.formatted(version)))
                .andExpect(status().isOk());

        fixtures.setExamAiEssayDraftSql(examOffId, true);
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", finalItem)
                        .with(asPlatformAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                        Integer.class,
                        finalItem.toString()))
                .isZero();
    }

    @Test
    void audit() throws Exception {
        UUID student = fixtures.createStudent("essay-run-audit");
        UUID examId = fixtures.insertExam(false);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-AUD",
                "<p>Viết đoạn văn.</p>",
                "Chấm theo tiêu chí.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "5"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "5")),
                null,
                null,
                List.of());

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài kiểm audit.</p>", 3);
        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }

        // 403 does not record audit
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asUser(Permissions.GRADING_VIEW)))
                .andExpect(status().isForbidden());

        // 409 (exam still off) does not record audit
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isConflict());

        // Enable exam and run -> 202 records ESSAY_AI_DRAFT_RUN_REQUESTED
        fixtures.setExamAiEssayDraftSql(examId, true);
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isAccepted());

        while (outboxRelay.relayBatch() > 0) {
        }

        List<Map<String, Object>> events = jdbcTemplate.queryForList(
                """
                SELECT actor_id, target_type, target_id
                FROM audit.audit_event
                WHERE action = 'ESSAY_AI_DRAFT_RUN_REQUESTED' AND target_id = ?
                """,
                itemId.toString());
        assertThat(events).hasSize(1);
        assertThat(events.getFirst().get("actor_id")).isNotNull();
        assertThat(events.getFirst().get("target_type")).isEqualTo("ATTEMPT_ITEM");
    }

    @Test
    void globalAiPausedHidesCanRunAiUntilReenabledAndSuperAdminCannotBypass() throws Exception {
        UUID student = fixtures.createStudent("essay-ac24");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-AC24",
                "<p>Viết đoạn văn kiểm tra AC-24.</p>",
                "Chấm theo 2 tiêu chí.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Nội dung", "5"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "5")),
                null,
                null,
                List.of());

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                false,
                2L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-run-1111");

        var attempt = fixtures.createGradingAttempt(student, examId);
        UUID itemId = fixtures.insertEssayItem(
                attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài nộp khi AI toàn hệ thống tắt.</p>", 8);
        attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }

        MvcResult pausedDetailRes = mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isOk())
                .andReturn();
        var pausedDetail = objectMapper.readTree(pausedDetailRes.getResponse().getContentAsString());
        assertThat(pausedDetail.path("aiDraft").path("state").asText()).isEqualTo("NONE");
        assertThat(pausedDetail.path("aiDraft").path("decision").asText()).isEqualTo("SKIPPED_AI_PAUSED");
        assertThat(pausedDetail.path("canRunAi").asBoolean())
                .withFailMessage("AC-24: expected canRunAi=false while global AI is paused, but was true")
                .isFalse();

        MvcResult pausedAdminRes = mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId)
                        .with(asPlatformAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(pausedAdminRes.getResponse().getContentAsString()).path("canRunAi").asBoolean())
                .withFailMessage("AC-24: platform admin must also see canRunAi=false while global AI is paused")
                .isFalse();

        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asPlatformAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        jdbcTemplate.update("UPDATE ai.config SET enabled = true, version = 3 WHERE id = 1");
        MvcResult unconfiguredDetailRes = mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(unconfiguredDetailRes.getResponse().getContentAsString())
                        .path("canRunAi")
                        .asBoolean())
                .isFalse();
        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asPlatformAdmin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("AI_DRAFT_NOT_RUNNABLE"));

        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                4L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-run-1111");
        MvcResult resumedDetailRes = mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readTree(resumedDetailRes.getResponse().getContentAsString())
                        .path("canRunAi")
                        .asBoolean())
                .isTrue();

        mockMvc.perform(post("/api/v1/admin/grading/items/{itemId}/ai-draft/run", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.state").value("GENERATING"));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM ai.task WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ?",
                        Integer.class,
                        itemId.toString()))
                .isEqualTo(1);

        worker.drainAll();
        MvcResult readyDetailRes = mockMvc.perform(get("/api/v1/admin/grading/items/{itemId}", itemId)
                        .with(asUser(Permissions.GRADING_MODIFY)))
                .andExpect(status().isOk())
                .andReturn();
        var readyDetail = objectMapper.readTree(readyDetailRes.getResponse().getContentAsString());
        assertThat(readyDetail.path("aiDraft").path("state").asText()).isEqualTo("READY");
        assertThat(readyDetail.path("canRunAi").asBoolean()).isFalse();
    }
}
