package vn.unicom.thi360.ai.essay;

import static org.assertj.core.api.Assertions.assertThat;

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

class EssayDraftValidationIT extends AbstractIntegrationTest {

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
        fakeProvider.expectKey("sk-essay-val-1111");
        AiTaskTestSupport.configureMain(
                jdbcTemplate,
                secretCipher,
                true,
                1L,
                ProviderKind.CUSTOM,
                ApiStyle.CHAT_COMPLETIONS,
                fakeProvider.baseUrl(),
                "gpt-6.1-terra",
                "sk-essay-val-1111");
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
    void rejectsAllSixInvalidOutputsAfterOneCallAndPromptHasScaledMaxOnly() {
        UUID student = fixtures.createStudent("essay-val");
        UUID examId = fixtures.insertExam(true);
        // Original weights 3 : 3 (ratio 1 : 1) on 10-point question -> scaled max = 5 and 5; raw weight 3 must not appear
        UUID questionId = fixtures.insertEssayQuestion(
                "ESY-VAL",
                "<p>Viết bài nghị luận xã hội.</p>",
                "Chấm theo hai tiêu chí đều nhau.",
                List.of(
                        EssayDraftTestSupport.rubricCriterion("c1", "Lập luận", "3"),
                        EssayDraftTestSupport.rubricCriterion("c2", "Diễn đạt", "3")),
                null,
                null,
                List.of());

        List<String> invalidPayloads = List.of(
                // 1. sum mismatch
                """
                {"criteria":[{"id":"c1","points":3,"reason":"Đủ"},{"id":"c2","points":3,"reason":"Đủ"}],"points":7,"summary":"Tổng lệch.","confidence":"HIGH"}
                """,
                // 2. missing criterion
                """
                {"criteria":[{"id":"c1","points":5,"reason":"Thiếu"}],"points":5,"summary":"Thiếu tiêu chí.","confidence":"HIGH"}
                """,
                // 3. exceeds points_max
                """
                {"criteria":[{"id":"c1","points":6,"reason":"Quá"},{"id":"c2","points":5,"reason":"Đủ"}],"points":11,"summary":"Vượt tối đa.","confidence":"HIGH"}
                """,
                // 4. 5.5 + 4.5 exceeds scaled max 5 on 1:1 10-point question
                """
                {"criteria":[{"id":"c1","points":5.5,"reason":"Vượt 5"},{"id":"c2","points":4.5,"reason":"Dưới 5"}],"points":10,"summary":"Vượt trần quy đổi.","confidence":"HIGH"}
                """,
                // 5. 3.125 on 0.01-unit question
                """
                {"criteria":[{"id":"c1","points":3.125,"reason":"Sai bước"},{"id":"c2","points":1.875,"reason":"Sai bước"}],"points":5,"summary":"Sai đơn vị.","confidence":"MEDIUM"}
                """,
                // 6. contains <a href>
                """
                {"criteria":[{"id":"c1","points":4,"reason":"Tham khảo <a href=\\"https://bad.example\\">link</a>"},{"id":"c2","points":3,"reason":"Ổn"}],"points":7,"summary":"Có link.","confidence":"HIGH"}
                """);

        for (int i = 0; i < invalidPayloads.size(); i++) {
            fakeProvider.clearRequests();
            fakeProvider.chatReply(invalidPayloads.get(i), "gpt-6.1-terra", 80, 30);

            var attempt = fixtures.createGradingAttempt(student, examId);
            UUID itemId = fixtures.insertEssayItem(
                    attempt, 1, questionId, 1, new BigDecimal("10.00"), "<p>Bài làm thử #" + i + "</p>", 4);

            attemptGradingService.gradeFinishedAttempt(attempt.attemptId());
            while (outboxRelay.relayBatch() > 0) {
            }
            worker.drainAll();

            assertThat(fakeProvider.requestCount()).as("case %d calls", i).isEqualTo(1);
            if (i == 0) {
                String promptBody = fakeProvider.lastRequest().bodyAsText();
                assertThat(promptBody).contains("(/ 5)");
                assertThat(promptBody).doesNotContain("(/ 3)");
            }

            Map<String, Object> draftRow = jdbcTemplate.queryForMap(
                    "SELECT state, failure, output_id, draft FROM attempt.essay_ai_draft WHERE item_id = ?", itemId);
            assertThat(draftRow.get("state")).as("case %d state", i).isEqualTo("FAILED");
            assertThat(draftRow.get("failure")).as("case %d failure", i).isEqualTo("INVALID_RESULT");
            assertThat(draftRow.get("output_id")).isNull();
            assertThat(draftRow.get("draft")).isNull();

            Integer publishedOutputs = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM ai.output WHERE feature = 'ESSAY_DRAFT' AND subject->>'itemId' = ? AND published_at IS NOT NULL",
                    Integer.class,
                    itemId.toString());
            assertThat(publishedOutputs).isZero();
        }
    }
}
