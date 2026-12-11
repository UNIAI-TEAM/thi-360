package vn.unicom.thi360.ai.commentary;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.ai.application.task.MediaStepCoordinator;
import vn.unicom.thi360.ai.domain.MediaKind;
import vn.unicom.thi360.ai.task.AiTaskTestSupport.StubAssetContentPort;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures;
import vn.unicom.thi360.attempt.analysis.AnalysisFixtures.ItemSpec;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.testapi.MutableClock;

public final class CommentaryTestSupport {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CommentaryTestSupport() {}

    @TestConfiguration
    public static class RealGatewayClockAndAssetConfig {

        @Bean
        @Primary
        MutableClock commentaryMutableClock() {
            return new MutableClock();
        }

        @Bean
        @Primary
        StubAssetContentPort commentaryAssetPort() {
            return new StubAssetContentPort();
        }
    }

    public static final class DbHelper {

        private final JdbcTemplate jdbc;
        private final AnalysisFixtures analysis;
        private final List<UUID> createdEntitlements = new ArrayList<>();
        private final List<UUID> createdGrants = new ArrayList<>();
        private final List<UUID> createdUsages = new ArrayList<>();
        private final List<UUID> createdQuestions = new ArrayList<>();
        private final List<UUID> createdAssets = new ArrayList<>();

        public DbHelper(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
            this.analysis = new AnalysisFixtures(jdbc);
        }

        public AnalysisFixtures analysis() {
            return analysis;
        }

        public UUID createStudent(String label) {
            return analysis.createStudent(label);
        }

        public UUID linkGrantForAttempt(
                UUID userId,
                UUID examId,
                UUID attemptId,
                boolean strengthWeaknessBenefit) {
            UUID entitlementId = UUID.randomUUID();
            UUID grantId = UUID.randomUUID();
            UUID usageId = UUID.randomUUID();

            jdbc.update(
                    """
                    INSERT INTO commerce.entitlement (
                        id, user_id, exam_id, source, source_ref, attempts_total, attempts_used
                    ) VALUES (?, ?, ?, 'PURCHASE', ?, 5, 1)
                    """,
                    entitlementId,
                    userId,
                    examId,
                    UUID.randomUUID());
            createdEntitlements.add(entitlementId);

            String benefitsJson = strengthWeaknessBenefit
                    ? "{\"strengthWeakness\":true}"
                    : "{\"aiExplanation\":false,\"strengthWeakness\":false}";

            jdbc.update(
                    """
                    INSERT INTO commerce.entitlement_grant (
                        id, entitlement_id, kind, exam_id, compensation_attempt_id, attempts,
                        attempts_used, benefits, exam_version_no, granted_at, granted_by, reason
                    ) VALUES (?, ?, 'COMPENSATION', ?, ?, 1, 1, ?::jsonb, 1, now(), 'TEST', 'fixture')
                    """,
                    grantId,
                    entitlementId,
                    examId,
                    UUID.randomUUID(),
                    benefitsJson);
            createdGrants.add(grantId);

            jdbc.update(
                    """
                    INSERT INTO commerce.entitlement_usage (id, grant_id, attempt_id, state)
                    VALUES (?, ?, ?, 'USED')
                    """,
                    usageId,
                    grantId,
                    attemptId);
            createdUsages.add(usageId);

            jdbc.update(
                    "UPDATE attempt.attempt SET entitlement_id = ?, grant_id = ? WHERE id = ?",
                    entitlementId,
                    grantId,
                    attemptId);
            return grantId;
        }

        public void revokeGrant(UUID grantId) {
            jdbc.update(
                    "UPDATE commerce.entitlement_grant SET revoked_at = now() WHERE id = ?",
                    grantId);
        }

        public void setFaultFlag(UUID attemptId, String reason) {
            jdbc.update(
                    "UPDATE attempt.attempt SET fault_flag = ? WHERE id = ?",
                    reason,
                    attemptId);
        }

        public UUID insertQuestionVersion(
                UUID subjectItemId,
                QuestionType type,
                UUID parentId,
                String contentHtml,
                List<String> optionHtmls,
                List<UUID> attachmentIds) {
            UUID questionId = UUID.randomUUID();
            String code = "QCM-" + questionId.toString().substring(0, 8);
            jdbc.update(
                    """
                    INSERT INTO questionbank.question (
                        id, code, type, status, parent_id, position, subject_item_id, current_version_no
                    ) VALUES (?, ?, ?, 'READY', ?, ?, ?, 1)
                    """,
                    questionId,
                    code,
                    type.name(),
                    parentId,
                    parentId == null ? null : 0,
                    subjectItemId);
            createdQuestions.add(questionId);

            Map<String, Object> body = new LinkedHashMap<>();
            if (type == QuestionType.QUESTION_SET) {
                body.put("type", "QUESTION_SET");
                body.put("passage", contentHtml);
                body.put("children", List.of());
            } else {
                body.put("type", "SINGLE_CHOICE");
                List<Map<String, Object>> opts = new ArrayList<>();
                for (int i = 0; i < optionHtmls.size(); i++) {
                    opts.add(Map.of("key", String.valueOf((char) ('A' + i)), "content", optionHtmls.get(i)));
                }
                body.put("options", opts);
            }
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("content", type == QuestionType.QUESTION_SET ? "" : contentHtml);
            snapshot.put("attachmentIds", attachmentIds.stream().map(UUID::toString).toList());
            snapshot.put("body", body);

            try {
                jdbc.update(
                        """
                        INSERT INTO questionbank.question_version (question_id, version_no, snapshot, ready_at)
                        VALUES (?, 1, ?::jsonb, now())
                        """,
                        questionId,
                        MAPPER.writeValueAsString(snapshot));
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
            return questionId;
        }

        public void insertQuestionAttachmentRow(UUID assetId, String fileName, String mime, int sizeBytes) {
            jdbc.update(
                    """
                    INSERT INTO questionbank.question_asset (
                        id, kind, object_key, file_name, mime, size, sha256, uploaded_by, created_at
                    ) VALUES (?, 'ATTACHMENT', ?, ?, ?, ?, ?, ?, now())
                    """,
                    assetId,
                    "test-attachments/" + assetId,
                    fileName,
                    mime,
                    sizeBytes,
                    new byte[32],
                    UUID.randomUUID());
            createdAssets.add(assetId);
        }

        public void insertMediaText(UUID assetId, byte[] bytes, MediaKind kind, String text, String model) {
            String digest = MediaStepCoordinator.mediaDigest(bytes, kind);
            jdbc.update(
                    """
                    INSERT INTO ai.media_text (id, asset_id, content_digest, kind, text, model, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (asset_id, content_digest, kind) DO NOTHING
                    """,
                    UUID.randomUUID(),
                    assetId,
                    digest,
                    kind.name(),
                    text,
                    model);
        }

        public List<UUID> seedTwoAttemptsForNeedsWorkTopic(
                UUID student,
                UUID examId,
                UUID subjectId,
                UUID leafId,
                Instant baseTime,
                boolean withBenefit,
                int attempt1WrongCount,
                int attempt1CorrectCount,
                int attempt2WrongCount,
                int attempt2CorrectCount) {
            List<ItemSpec> items1 = new ArrayList<>();
            int seq = 0;
            for (int i = 0; i < attempt1WrongCount; i++) {
                items1.add(ItemSpec.simple(
                        UUID.randomUUID(), subjectId, ItemOutcome.WRONG,
                        baseTime.minusSeconds(3600L - (seq++ * 10L)), List.of(leafId)));
            }
            for (int i = 0; i < attempt1CorrectCount; i++) {
                items1.add(ItemSpec.simple(
                        UUID.randomUUID(), subjectId, ItemOutcome.CORRECT,
                        baseTime.minusSeconds(3600L - (seq++ * 10L)), List.of(leafId)));
            }
            UUID a1 = analysis.insertAttempt(
                    student, examId, 1, "HSA Toán 1", "HSA", "SUBJECT", subjectId,
                    AttemptState.SCORED, null, baseTime.minusSeconds(1800),
                    BigDecimal.valueOf(attempt1CorrectCount), BigDecimal.valueOf(items1.size()), items1);
            linkGrantForAttempt(student, examId, a1, withBenefit);

            List<ItemSpec> items2 = new ArrayList<>();
            for (int i = 0; i < attempt2WrongCount; i++) {
                items2.add(ItemSpec.simple(
                        UUID.randomUUID(), subjectId, ItemOutcome.WRONG,
                        baseTime.minusSeconds(1200L - (seq++ * 10L)), List.of(leafId)));
            }
            for (int i = 0; i < attempt2CorrectCount; i++) {
                items2.add(ItemSpec.simple(
                        UUID.randomUUID(), subjectId, ItemOutcome.CORRECT,
                        baseTime.minusSeconds(1200L - (seq++ * 10L)), List.of(leafId)));
            }
            UUID a2 = analysis.insertAttempt(
                    student, examId, 1, "HSA Toán 2", "HSA", "SUBJECT", subjectId,
                    AttemptState.SCORED, null, baseTime.minusSeconds(300),
                    BigDecimal.valueOf(attempt2CorrectCount), BigDecimal.valueOf(items2.size()), items2);
            linkGrantForAttempt(student, examId, a2, withBenefit);

            return List.of(a1, a2);
        }

        public void cleanup() {
            for (UUID usageId : createdUsages) {
                jdbc.update("DELETE FROM commerce.entitlement_usage WHERE id = ?", usageId);
            }
            createdUsages.clear();
            for (UUID grantId : createdGrants) {
                jdbc.update("DELETE FROM commerce.entitlement_grant WHERE id = ?", grantId);
            }
            createdGrants.clear();
            for (UUID entId : createdEntitlements) {
                jdbc.update("DELETE FROM commerce.entitlement WHERE id = ?", entId);
            }
            createdEntitlements.clear();
            for (int i = createdQuestions.size() - 1; i >= 0; i--) {
                UUID qId = createdQuestions.get(i);
                jdbc.update("DELETE FROM questionbank.question_version WHERE question_id = ?", qId);
                jdbc.update("DELETE FROM questionbank.question WHERE id = ?", qId);
            }
            createdQuestions.clear();
            for (UUID assetId : createdAssets) {
                jdbc.update("DELETE FROM questionbank.question_asset WHERE id = ?", assetId);
            }
            createdAssets.clear();
            analysis.cleanup();
        }
    }

    public static String validTopicCommentaryJson(
            UUID topicId,
            int correct,
            int total,
            int attempts,
            String summary) {
        return validTopicCommentaryJson(topicId, correct, total, attempts, summary, null);
    }

    public static String validTopicCommentaryJson(
            UUID topicId,
            int correct,
            int total,
            int attempts,
            String summary,
            String trend) {
        String trendField = trend == null ? "" : ",\n  \"trend\": \"" + trend + "\"";
        return """
                {
                  "summary": "%s",
                  "priorities": [
                    {
                      "targetKind": "TOPIC",
                      "targetId": "%s",
                      "focus": "Cấp số cộng",
                      "evidence": "Đúng %d/%d câu qua %d lượt làm trong 90 ngày gần đây",
                      "observation": "Sai tập trung ở bước tìm công sai và tổng n số hạng đầu",
                      "whyPriority": "Tỷ lệ đúng hiện thấp hơn ngưỡng ổn định",
                      "nextAction": "Xem lại các câu sai và làm thêm một đề luyện cùng chủ đề",
                      "selfCheck": "Tính lại u_n và S_n từ điều kiện ban đầu",
                      "practicePlan": "Luyện thêm 10 câu mới cho chủ đề này."
                    }
                  ],
                  "strengths": [],
                  "notEnoughData": {
                    "whatIsMissing": "Môn Toán học cần thêm câu mới và lượt làm để đủ điều kiện gắn nhãn cấp môn.",
                    "recommendedNextStep": "Hoàn thành thêm lượt làm đề Toán học."
                  }%s
                }
                """.formatted(summary, topicId, correct, total, attempts, trendField);
    }

    public static String validNotEnoughDataJson(String summary) {
        return """
                {
                  "summary": "%s",
                  "priorities": [],
                  "strengths": [],
                  "notEnoughData": {
                    "whatIsMissing": "Chưa đủ số câu khác nhau và số lượt làm để xếp nhãn",
                    "recommendedNextStep": "Hoàn thành thêm các lượt làm trong phạm vi này"
                  }
                }
                """.formatted(summary);
    }

    public static String validPreliminarySingleNoteJson(
            String summary, String targetKind, UUID targetId, String group, String observation, String nextAction) {
        return """
                {
                  "summary": "%s",
                  "priorities": [],
                  "strengths": [],
                  "preliminaryNotes": [
                    {
                      "targetKind": "%s",
                      "targetId": "%s",
                      "group": "%s",
                      "focus": "Kết quả bước đầu cần theo dõi thêm.",
                      "observation": "%s",
                      "nextAction": "%s"
                    }
                  ],
                  "notEnoughData": {
                    "whatIsMissing": "Chưa đủ số câu khác nhau và số lượt làm để đánh giá chính thức.",
                    "recommendedNextStep": "Hoàn thành thêm các lượt làm trong phạm vi này."
                  }
                }
                """.formatted(summary, targetKind, targetId, group, observation, nextAction);
    }
}
