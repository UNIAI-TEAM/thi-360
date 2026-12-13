package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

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
import org.springframework.jdbc.core.JdbcTemplate;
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
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.storage.ObjectStorage;

class EssayDraftScaleIT extends AbstractIntegrationTest {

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
        fakeProvider.expectKey("sk-essay-scale-1111");
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-scale-1111");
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
    void acceptsFourDecimalScaledScoresAndRejectsFiveDecimalScore() throws Exception {
        UUID student = fixtures.createStudent("essay-scale");
        UUID examId = fixtures.insertExam(true);
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-SCL",
                "<p>Trả lời ngắn.</p>",
                "Tỷ trọng 1:2 trên thang 0.125.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Ý một", "1"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Ý hai", "2")),
                null,
                null,
                List.of());

        // Valid: 0.0417 + 0.0833 = 0.125 -> READY, preserves 4 decimal digits
        fakeProvider.chatReply(
                """
                {
                  "criteria": [
                    {"id": "c1", "points": 0.0417, "reason": "Đạt ý 1."},
                    {"id": "c2", "points": 0.0833, "reason": "Đạt ý 2."}
                  ],
                  "points": 0.125,
                  "summary": "Đạt tối đa 0,125 điểm.",
                  "confidence": "HIGH"
                }
                """,
                "gpt-6.1-terra",
                80,
                30);
        var okAttempt = fixtures.createGradingAttempt(student, examId);
        UUID okItem = fixtures.insertEssayItem(
                okAttempt, 1, questionId, 1, new BigDecimal("0.1250"), "<p>Bài làm đạt.</p>", 3);
        attemptGradingService.gradeFinishedAttempt(okAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Map<String, Object> okRow = jdbcTemplate.queryForMap(
                "SELECT state, draft::text AS draft_txt FROM attempt.essay_ai_draft WHERE item_id = ?", okItem);
        assertThat(okRow.get("state")).isEqualTo("READY");
        JsonNode draftJson = objectMapper.readTree((String) okRow.get("draft_txt"));
        assertThat(draftJson.path("points").decimalValue()).isEqualByComparingTo("0.125");
        assertThat(draftJson.path("criteria").get(0).path("points").decimalValue()).isEqualByComparingTo("0.0417");
        assertThat(draftJson.path("criteria").get(1).path("points").decimalValue()).isEqualByComparingTo("0.0833");

        // Invalid: 0.04175 for criterion 1 -> FAILED / INVALID_RESULT
        fakeProvider.chatReply(
                """
                {
                  "criteria": [
                    {"id": "c1", "points": 0.04175, "reason": "Sai bước điểm."},
                    {"id": "c2", "points": 0.08325, "reason": "Sai bước điểm."}
                  ],
                  "points": 0.125,
                  "summary": "Sai đơn vị.",
                  "confidence": "HIGH"
                }
                """,
                "gpt-6.1-terra",
                80,
                30);
        var badAttempt = fixtures.createGradingAttempt(student, examId);
        UUID badItem = fixtures.insertEssayItem(
                badAttempt, 1, questionId, 1, new BigDecimal("0.1250"), "<p>Bài làm sai bước.</p>", 4);
        attemptGradingService.gradeFinishedAttempt(badAttempt.attemptId());
        while (outboxRelay.relayBatch() > 0) {
        }
        worker.drainAll();

        Map<String, Object> badRow = jdbcTemplate.queryForMap(
                "SELECT state, failure, output_id FROM attempt.essay_ai_draft WHERE item_id = ?", badItem);
        assertThat(badRow.get("state")).isEqualTo("FAILED");
        assertThat(badRow.get("failure")).isEqualTo("INVALID_RESULT");
        assertThat(badRow.get("output_id")).isNull();
    }
}
