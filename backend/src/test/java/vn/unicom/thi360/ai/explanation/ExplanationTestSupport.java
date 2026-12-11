package vn.unicom.thi360.ai.explanation;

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
import org.springframework.test.web.servlet.request.RequestPostProcessor;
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
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;
import vn.unicom.thi360.shared.storage.ObjectStorage;

public final class ExplanationTestSupport {

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final EntitlementGrantService grantService;
    private final EntitlementPort entitlementPort;
    private final QuestionAssetRepository assetRepository;
    private final ObjectStorage objectStorage;

    private final List<UUID> createdUsers = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> allCreatedQuestions = new ArrayList<>();
    private final List<UUID> createdAssets = new ArrayList<>();

    public ExplanationTestSupport(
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

    public UUID createStudentWithProfile(String label, String fullName, String email, String phone) {
        UUID userId = UUID.randomUUID();
        Long seq = jdbc.queryForObject("SELECT nextval('identity.user_code_seq')", Long.class);
        String username = label + "." + userId.toString().substring(0, 8);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO identity.user_account
                    (id, code, username, username_normalized, full_name, email, email_normalized, phone,
                     source, status, must_change_password, created_at, created_by, updated_at, updated_by, version)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 2, false, ?, ?, ?, ?, 0)
                """,
                userId,
                String.format("U%06d", seq),
                username,
                username.toLowerCase(),
                fullName,
                email,
                email.toLowerCase(),
                phone,
                now,
                userId,
                now,
                userId);
        createdUsers.add(userId);
        return userId;
    }

    public static final UUID PLATFORM_ADMIN_ID =
            UUID.fromString("00000000-0000-7000-8000-0000000000ff");

    public void enablePlatformAdminDeskSession(SessionStore sessionStore) {
        jdbc.update(
                """
                INSERT INTO identity.platform_admin (id, username)
                VALUES (?, 'platform')
                ON CONFLICT (id) DO NOTHING
                """,
                PLATFORM_ADMIN_ID);
        sessionStore.createSession("test-sid", PLATFORM_ADMIN_ID, Realm.MASTER);
    }

    public RequestPostProcessor asStudent(UUID userId) {
        return AttemptTestFixtures.asExamUser(userId, "learner-" + userId.toString().substring(0, 6));
    }

    public UUID saveAsset(
            UUID actor, QuestionAssetKind kind, String fileName, String mime, byte[] bytes, boolean storeBytes)
            throws Exception {
        UUID id = Ids.newId();
        String objectKey = "questions/aix-test/" + id + "-" + fileName;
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

    public UUID insertQuestion(
            String codePrefix,
            QuestionType type,
            UUID parentId,
            Integer position,
            int versionNo,
            Map<String, Object> snapshot) {
        UUID questionId = Ids.newId();
        String code = codePrefix + "-" + questionId.toString().substring(0, 8).toUpperCase();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, parent_id, position, points,
                    current_version_no, content_text, search_text, has_solution,
                    created_at, updated_at, revision
                ) VALUES (?, ?, ?, 'READY', ?, ?, 1.00, ?, 'AIX question', ?, true, ?, ?, 0)
                """,
                questionId,
                code,
                type.name(),
                parentId,
                position,
                versionNo,
                code.toLowerCase(),
                now,
                now);
        insertQuestionVersion(questionId, versionNo, snapshot);
        allCreatedQuestions.add(questionId);
        if (parentId == null) {
            createdQuestions.add(questionId);
        }
        return questionId;
    }

    public void insertQuestionVersion(UUID questionId, int versionNo, Map<String, Object> snapshot) {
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

    public Map<String, Object> singleChoiceSnapshot(
            String contentHtml,
            String solutionHtml,
            List<Map<String, Object>> options,
            List<UUID> attachmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "SINGLE_CHOICE");
        body.put("options", options);
        body.put("shuffle", true);
        return baseSnapshot(contentHtml, solutionHtml, attachmentIds, body);
    }

    public Map<String, Object> essaySnapshot(String contentHtml, String solutionHtml) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "ESSAY");
        body.put("gradingGuide", "<p>Secret rubric</p>");
        body.put("criteria", List.of());
        body.put("wordLimit", 300);
        return baseSnapshot(contentHtml, solutionHtml, List.of(), body);
    }

    public Map<String, Object> questionSetSnapshot(
            String contentHtml,
            String passageHtml,
            List<UUID> attachmentIds) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("type", "QUESTION_SET");
        body.put("passage", passageHtml);
        body.put("children", List.of());
        return baseSnapshot(contentHtml, null, attachmentIds, body);
    }

    public Map<String, Object> baseSnapshot(
            String contentHtml,
            String solutionHtml,
            List<UUID> attachmentIds,
            Map<String, Object> body) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("points", BigDecimal.ONE);
        snapshot.put("knowledge", List.of());
        snapshot.put("tagItemIds", List.of());
        snapshot.put("content", contentHtml);
        snapshot.put("solution", solutionHtml);
        snapshot.put("commonMistakes", List.of());
        snapshot.put(
                "attachmentIds",
                attachmentIds == null
                        ? List.of()
                        : attachmentIds.stream().map(UUID::toString).toList());
        snapshot.put("body", body);
        return snapshot;
    }

    public AttemptHandle createAttempt(UUID ownerId, boolean aiExplanationBenefit, String state) {
        return createAttempt(ownerId, aiExplanationBenefit, state, null);
    }

    public AttemptHandle createAttempt(
            UUID ownerId, boolean aiExplanationBenefit, String state, String faultFlag) {
        UUID examId = Ids.newId();
        UUID orderId = Ids.newId();
        String orderCode = "AIX-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase();
        CommerceTestFixtures.insertMinimalStubOrder(jdbc, orderId, ownerId, examId, orderCode);
        UUID orderLineId = CommerceTestFixtures.lineIdsOf(jdbc, orderId).getFirst();
        Map<String, Object> benefits = aiExplanationBenefit
                ? Map.of("aiExplanation", true)
                : Map.of("aiExplanation", false);
        GrantOrderResult.Line line = grantService
                .grantForOrder(new GrantOrderCommand(
                        orderId, orderCode, ownerId,
                        List.of(new GrantLine(orderLineId, examId, 1, 2, List.of(), benefits))))
                .lines()
                .getFirst();

        UUID attemptId = Ids.newId();
        entitlementPort.reserve(ownerId, line.entitlementId(), attemptId);
        entitlementPort.confirmUse(attemptId);

        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO attempt.attempt (
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, attempt_no,
                    exam_name, exam_kind_code, scope, timing, navigation_mode, choices,
                    seed, generation_token, state, regrading, started_at, finished_at, graded_at,
                    fault_flag, version
                ) VALUES (
                    ?, ?, ?, 1, ?, ?, 1,
                    'AIX Test Exam', 'HSA', 'FULL', 'SHARED', 'FREE', '{}'::jsonb,
                    1, ?, ?, false, ?, ?, ?, ?, 0
                )
                """,
                attemptId,
                ownerId,
                examId,
                line.entitlementId(),
                line.grantId(),
                Ids.newId(),
                state,
                now,
                now,
                "SCORED".equals(state) ? now : null,
                faultFlag);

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

    public UUID insertAttemptItem(
            AttemptHandle handle,
            UUID parentItemId,
            int ord,
            Integer displayNo,
            UUID questionId,
            int questionVersionNo,
            QuestionType questionType,
            List<String> optionOrder,
            boolean inScope,
            Map<String, Object> answer,
            String outcome,
            Map<String, Object> gradingDetail) {
        UUID itemId = Ids.newId();
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(
                """
                INSERT INTO attempt.attempt_item (
                    id, attempt_id, part_id, section_id, block_id, parent_item_id, ord, display_no,
                    unit_count, question_id, question_version_no, question_type, points_max,
                    option_order, in_scope, answer, answer_seq, answer_received_at, flagged,
                    earned_points, outcome, grading_detail, version
                ) VALUES (
                    ?, ?, ?, 'SEC1', 'BLK1', ?, ?, ?,
                    ?, ?, ?, ?, 1.00,
                    ?::jsonb, ?, ?::jsonb, ?, ?, false,
                    ?, ?, ?::jsonb, 0
                )
                """,
                itemId,
                handle.attemptId(),
                handle.partId(),
                parentItemId,
                ord,
                displayNo,
                questionType == QuestionType.QUESTION_SET ? 0 : 1,
                questionId,
                questionVersionNo,
                questionType.name(),
                optionOrder == null ? null : writeJson(optionOrder),
                inScope,
                answer == null ? null : writeJson(answer),
                answer == null ? 0L : 1L,
                answer == null ? null : now,
                "CORRECT".equals(outcome) ? BigDecimal.ONE : BigDecimal.ZERO,
                outcome,
                gradingDetail == null ? null : writeJson(gradingDetail));
        return itemId;
    }

    public void regradeItem(UUID itemId, String newOutcome, Map<String, Object> newGradingDetail) {
        jdbc.update(
                """
                UPDATE attempt.attempt_item
                SET outcome = ?,
                    earned_points = ?,
                    grading_detail = ?::jsonb
                WHERE id = ?
                """,
                newOutcome,
                "CORRECT".equals(newOutcome) ? BigDecimal.ONE : BigDecimal.ZERO,
                newGradingDetail == null ? null : writeJson(newGradingDetail),
                itemId);
    }

    public void cleanup() {
        cleanupQuestionConflictTickets();
        for (UUID userId : createdUsers) {
            AttemptTestFixtures.cleanupUser(jdbc, userId);
        }
        createdUsers.clear();
        AttemptTestFixtures.cleanupSyntheticQuestions(jdbc, createdQuestions);
        createdQuestions.clear();
        allCreatedQuestions.clear();
        for (UUID assetId : createdAssets) {
            AttemptTestFixtures.cleanupSyntheticAsset(jdbc, objectStorage, assetId);
        }
        createdAssets.clear();
    }

    private void cleanupQuestionConflictTickets() {
        for (UUID questionId : allCreatedQuestions) {
            List<UUID> ticketIds = jdbc.queryForList(
                    "SELECT ticket_id FROM support.question_conflict WHERE question_id = ?",
                    UUID.class,
                    questionId);
            for (UUID ticketId : ticketIds) {
                deleteSupportTicket(jdbc, ticketId);
            }
        }
    }

    public static void deleteSupportTicket(JdbcTemplate jdbc, UUID ticketId) {
        jdbc.update("DELETE FROM support.question_conflict_report WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.question_conflict WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.ticket_outage_assessment WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.refund_clock_evidence WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.channel_receipt WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.workflow_change WHERE ticket_id = ?", ticketId);
        jdbc.update(
                """
                DELETE FROM support.evidence_hold
                WHERE file_id IN (
                    SELECT e.id FROM support.evidence e
                    JOIN support.message m ON m.id = e.message_id
                    WHERE m.ticket_id = ?
                )
                """,
                ticketId);
        jdbc.update(
                """
                DELETE FROM support.evidence_erasure
                WHERE file_id IN (
                    SELECT e.id FROM support.evidence e
                    JOIN support.message m ON m.id = e.message_id
                    WHERE m.ticket_id = ?
                )
                """,
                ticketId);
        jdbc.update(
                "DELETE FROM support.evidence WHERE message_id IN (SELECT id FROM support.message WHERE ticket_id = ?)",
                ticketId);
        jdbc.update(
                "DELETE FROM support.message_file WHERE message_id IN (SELECT id FROM support.message WHERE ticket_id = ?)",
                ticketId);
        jdbc.update("DELETE FROM support.message WHERE ticket_id = ?", ticketId);
        jdbc.update("DELETE FROM support.ticket WHERE id = ?", ticketId);
    }

    public String writeJson(Object obj) {
        try {
            return objectMapper.writeValueAsString(obj);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
