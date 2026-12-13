package vn.unicom.thi360.ai.essay;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.entitlement.application.GrantLine;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderCommand;
import vn.unicom.thi360.commerce.entitlement.application.GrantOrderResult;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.questionbank.domain.QuestionAsset;
import vn.unicom.thi360.questionbank.domain.QuestionAssetKind;
import vn.unicom.thi360.questionbank.infrastructure.QuestionAssetRepository;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.ids.Ids;
import vn.unicom.thi360.shared.storage.ObjectStorage;

public final class EssayDraftTestSupport {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EntitlementGrantService grantService;
    private final EntitlementPort entitlementPort;
    private final QuestionAssetRepository assetRepository;
    private final ObjectStorage objectStorage;

    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<UUID> createdExams = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> createdAssets = new ArrayList<>();

    public EssayDraftTestSupport(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            EntitlementGrantService grantService,
            EntitlementPort entitlementPort,
            QuestionAssetRepository assetRepository,
            ObjectStorage objectStorage) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.grantService = grantService;
        this.entitlementPort = entitlementPort;
        this.assetRepository = assetRepository;
        this.objectStorage = objectStorage;
    }

    public record AttemptHandle(UUID attemptId, UUID partId, UUID ownerId, UUID examId, UUID grantId) {}

    public UUID createStudent(String label) {
        UUID userId = AttemptTestFixtures.createStudentAccount(jdbc, label);
        createdUsers.add(userId);
        return userId;
    }

    public UUID createStudentWithProfile(String username, String fullName, String email) {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email.toLowerCase(),
                now,
                userId,
                now,
                userId);
        createdUsers.add(userId);
        return userId;
    }

    public UUID insertExam(boolean aiEssayDraft) {
        UUID examId = Ids.newId();
        String code = "ESY-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO exam.exam (
                    id, code, code_normalized, name, scope, timing, practice_scoring, status,
                    check_status, has_essay, ai_essay_draft, created_at, updated_at, revision
                ) VALUES (?, ?, ?, ?, 'FULL', 'SHARED', 'RAW', 'PUBLISHED', 'VALID', true, ?, ?, ?, 0)
                """,
                examId,
                code,
                code.toLowerCase(),
                "Essay AI Test " + code,
                aiEssayDraft,
                now,
                now);
        createdExams.add(examId);
        return examId;
    }

    public void setExamAiEssayDraftSql(UUID examId, boolean enabled) {
        jdbc.update("UPDATE exam.exam SET ai_essay_draft = ? WHERE id = ?", enabled, examId);
    }

    public UUID insertEssayQuestion(
            String codePrefix,
            String stemHtml,
            String gradingGuide,
            List<Map<String, Object>> rubric,
            String sampleAnswer,
            Integer wordLimit,
            List<UUID> attachmentIds) {
        UUID questionId = Ids.newId();
        String code = codePrefix + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, points, current_version_no,
                    content_text, search_text, has_solution, created_at, updated_at, revision
                ) VALUES (?, ?, 'ESSAY', 'READY', 10.00, 1, 'Essay question', ?, false, ?, ?, 0)
                """,
                questionId,
                code,
                code.toLowerCase(),
                now,
                now);
        insertEssayVersion(questionId, 1, stemHtml, gradingGuide, rubric, sampleAnswer, wordLimit, attachmentIds);
        createdQuestions.add(questionId);
        return questionId;
    }

    public void insertEssayVersion(
            UUID questionId,
            int versionNo,
            String stemHtml,
            String gradingGuide,
            List<Map<String, Object>> rubric,
            String sampleAnswer,
            Integer wordLimit,
            List<UUID> attachmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "ESSAY");
        body.put("gradingGuide", gradingGuide);
        if (rubric != null) {
            body.put("rubric", rubric);
        }
        if (sampleAnswer != null) {
            body.put("sampleAnswer", sampleAnswer);
        }
        if (wordLimit != null) {
            body.put("wordLimit", wordLimit);
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("content", stemHtml);
        snapshot.put(
                "attachmentIds",
                attachmentIds == null
                        ? List.of()
                        : attachmentIds.stream().map(UUID::toString).toList());
        snapshot.put("body", body);

        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO questionbank.question_version (question_id, version_no, snapshot, saved_at)
                VALUES (?, ?, ?::jsonb, ?)
                """,
                questionId,
                versionNo,
                writeJson(snapshot),
                now);
        jdbc.update(
                "UPDATE questionbank.question SET current_version_no = ? WHERE id = ?",
                versionNo,
                questionId);
    }

    public UUID saveAsset(
            UUID actor, QuestionAssetKind kind, String fileName, String mime, byte[] bytes, boolean storeBytes)
            throws Exception {
        UUID id = Ids.newId();
        String objectKey = "questions/essay-ai-test/" + id + "-" + fileName;
        if (storeBytes) {
            objectStorage.put(objectKey, bytes, mime);
        }
        byte[] sha256 = MessageDigest.getInstance("SHA-256").digest(bytes);
        assetRepository.saveAndFlush(new QuestionAsset(
                id,
                kind,
                objectKey,
                fileName,
                mime,
                bytes.length,
                sha256,
                kind == QuestionAssetKind.IMAGE ? 8 : null,
                kind == QuestionAssetKind.IMAGE ? 8 : null,
                actor,
                Instant.now()));
        createdAssets.add(id);
        return id;
    }

    public AttemptHandle createGradingAttempt(UUID ownerId, UUID examId) {
        return createAttempt(ownerId, examId, "GRADING");
    }

    public AttemptHandle createAttempt(UUID ownerId, UUID examId, String state) {
        UUID orderId = Ids.newId();
        String orderCode = "ESY-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, ownerId, examId, orderCode);
        UUID orderLineId = CommerceTestFixtures.lineIdsOf(jdbc, orderId).getFirst();
        GrantOrderResult.Line line = grantService
                .grantForOrder(new GrantOrderCommand(
                        orderId,
                        orderCode,
                        ownerId,
                        List.of(new GrantLine(orderLineId, examId, 1, 5, List.of(), Map.of()))))
                .lines()
                .getFirst();

        UUID attemptId = Ids.newId();
        entitlementPort.reserve(ownerId, line.entitlementId(), attemptId);
        entitlementPort.confirmUse(attemptId);

        Integer nextNo = jdbc.queryForObject(
                "SELECT COALESCE(MAX(attempt_no), 0) + 1 FROM attempt.attempt WHERE user_id = ? AND exam_id = ?",
                Integer.class,
                ownerId,
                examId);
        int attemptNo = nextNo == null ? 1 : nextNo;
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO attempt.attempt (
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, attempt_no,
                    exam_name, exam_kind_code, scope, timing, navigation_mode, choices,
                    seed, generation_token, state, regrading, started_at, finished_at, graded_at, version
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, ?,
                    'Essay AI Exam', 'HSA', 'FULL', 'SHARED', 'FREE', '{}'::jsonb,
                    1, ?, ?, false, ?, ?, NULL, 0
                )
                """,
                attemptId,
                ownerId,
                examId,
                line.entitlementId(),
                line.grantId(),
                attemptNo,
                Ids.newId(),
                state,
                now,
                now);

        UUID partId = Ids.newId();
        jdbc.update(
                """
                INSERT INTO attempt.attempt_part (
                    id, attempt_id, part_code, part_name, ord, state, seed, generation_tries, version
                ) VALUES (?, ?, 'P1', 'Phần 1', 1, 'CLOSED', 1, 0, 0)
                """,
                partId,
                attemptId);
        return new AttemptHandle(attemptId, partId, ownerId, examId, line.grantId());
    }

    public UUID insertEssayItem(
            AttemptHandle handle,
            int ord,
            UUID questionId,
            int questionVersionNo,
            BigDecimal pointsMax,
            String answerHtml,
            int wordCount) {
        UUID itemId = Ids.newId();
        Timestamp now = Timestamp.from(Instant.now());
        Map<String, Object> answer = Map.of("type", "ESSAY", "html", answerHtml, "wordCount", wordCount);
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item (
                    id, attempt_id, part_id, section_id, block_id, parent_item_id, ord, display_no,
                    unit_count, question_id, question_version_no, question_type, points_max,
                    option_order, in_scope, answer, answer_seq, answer_received_at, flagged,
                    earned_points, outcome, grading_detail, version
                ) VALUES (
                    ?, ?, ?, 'SEC1', 'BLK1', NULL, ?, ?,
                    1, ?, ?, ?, ?,
                    NULL, true, ?::jsonb, 1, ?, false,
                    NULL, NULL, NULL, 0
                )
                """,
                itemId,
                handle.attemptId(),
                handle.partId(),
                ord,
                ord,
                questionId,
                questionVersionNo,
                QuestionType.ESSAY.name(),
                pointsMax,
                writeJson(answer),
                now);
        return itemId;
    }

    public void cleanup() {
        for (UUID userId : createdUsers) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUsers.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestions);
        createdQuestions.clear();
        for (UUID examId : createdExams) {
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();
        for (UUID assetId : createdAssets) {
            assetRepository.findById(assetId).ifPresent(asset -> {
                try {
                    objectStorage.delete(asset.getObjectKey());
                } catch (RuntimeException ignored) {
                }
            });
            jdbc.update("DELETE FROM questionbank.question_asset WHERE id = ?", assetId);
        }
        createdAssets.clear();
    }

    public String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Failed to serialize JSON", ex);
        }
    }

    public static Map<String, Object> rubricCriterion(String id, String description, String weight) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("description", description);
        m.put("points", new BigDecimal(weight));
        return m;
    }
}
