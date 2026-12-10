package vn.unicom.thi360.attempt.analysis;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.attempt.domain.ItemOutcome;
import vn.unicom.thi360.questionbank.spi.QuestionType;

/** Shared fixture builder for practice analysis (T18), suggestions (T19), and AI commentary (T20) ITs. */
public final class AnalysisFixtures {

    public static final UUID KNOWLEDGE_GROUP_ID = UUID.fromString("00000000-0000-7000-8100-000000000009");
    public static final UUID HSA_KIND_ID = UUID.fromString("00000000-0000-7000-8200-000000000101");
    public static final UUID QDA_KIND_ID = UUID.fromString("00000000-0000-7000-8200-000000000102");
    public static final UUID TOAN_ID = UUID.fromString("00000000-0000-7000-8200-000000000201");
    public static final UUID VAN_ID = UUID.fromString("00000000-0000-7000-8200-000000000202");
    public static final UUID ANH_ID = UUID.fromString("00000000-0000-7000-8200-000000000203");
    public static final UUID LY_ID = UUID.fromString("00000000-0000-7000-8200-000000000204");

    public record KnowledgeChain(UUID chapterId, UUID topicId, UUID leafId) {}

    public record TopicQuotaSpec(String name, String enforcement, Set<UUID> nodeIds) {}

    public record ItemSpec(
            UUID itemId,
            UUID questionId,
            UUID subjectItemId,
            QuestionType questionType,
            UUID parentItemId,
            boolean inScope,
            ItemOutcome outcome,
            Instant answeredAt,
            List<UUID> mapidIds) {

        public static ItemSpec simple(
                UUID questionId, UUID subjectItemId, ItemOutcome outcome, Instant answeredAt, List<UUID> mapidIds) {
            return new ItemSpec(
                    UUID.randomUUID(), questionId, subjectItemId, QuestionType.SINGLE_CHOICE,
                    null, true, outcome, answeredAt, mapidIds);
        }
    }

    private final JdbcTemplate jdbc;
    private final List<UUID> createdAttempts = new ArrayList<>();
    private final List<UUID> createdExams = new ArrayList<>();
    private final List<UUID> createdCatalogNodes = new ArrayList<>();
    private final List<UUID> createdQuestions = new ArrayList<>();
    private final List<UUID> createdUsers = new ArrayList<>();

    public AnalysisFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID createStudent(String label) {
        UUID userId = AttemptTestFixtures.createStudentAccount(jdbc, label);
        createdUsers.add(userId);
        return userId;
    }

    public UUID insertKnowledgeNode(UUID parentId, short depth, String codePrefix, String nameVi, String nameEn) {
        UUID id = UUID.randomUUID();
        String code = codePrefix + "-" + id.toString().substring(0, 8);
        String path;
        if (parentId == null) {
            path = "/" + id + "/";
        } else {
            String parentPath = jdbc.queryForObject(
                    "SELECT path FROM catalog.catalog_item WHERE id = ?", String.class, parentId);
            path = parentPath + id + "/";
        }
        Integer maxVal = jdbc.queryForObject(
                "SELECT COALESCE(MAX(value), 0) FROM catalog.catalog_item WHERE group_id = ?",
                Integer.class,
                KNOWLEDGE_GROUP_ID);
        int value = (maxVal == null ? 0 : maxVal) + 1;
        jdbc.update(
                """
                INSERT INTO catalog.catalog_item (
                    id, group_id, code, code_normalized, value, name_vi, name_en,
                    display_order, status, is_system, parent_id, depth, path
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 0, 1, false, ?, ?, ?)
                """,
                id, KNOWLEDGE_GROUP_ID, code, code.toLowerCase(Locale.ROOT), value,
                nameVi, nameEn, parentId, depth, path);
        createdCatalogNodes.add(id);
        return id;
    }

    public KnowledgeChain insertKnowledgeChain(String tag, String chapterName, String topicName, String leafName) {
        UUID ch = insertKnowledgeNode(null, (short) 1, "CH-" + tag, chapterName, chapterName);
        UUID topic = insertKnowledgeNode(ch, (short) 2, "BAI-" + tag, topicName, topicName);
        UUID leaf = insertKnowledgeNode(topic, (short) 3, "LA-" + tag, leafName, leafName);
        return new KnowledgeChain(ch, topic, leaf);
    }

    public void moveKnowledgeLeaf(UUID leafId, UUID newTopicId) {
        String topicPath = jdbc.queryForObject(
                "SELECT path FROM catalog.catalog_item WHERE id = ?", String.class, newTopicId);
        jdbc.update(
                "UPDATE catalog.catalog_item SET parent_id = ?, path = ?, depth = 3 WHERE id = ?",
                newTopicId, topicPath + leafId + "/", leafId);
    }

    public void deleteKnowledgeNode(UUID nodeId) {
        jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", nodeId);
        createdCatalogNodes.remove(nodeId);
    }

    public UUID insertPublishedExamVersion(
            UUID kindItemId,
            String kindCode,
            String scope,
            UUID subjectItemId,
            String name,
            Map<String, List<TopicQuotaSpec>> quotasBySubjectCode) {
        UUID examId = UUID.randomUUID();
        String code = "AN-" + examId.toString().substring(0, 8);
        jdbc.update(
                """
                INSERT INTO exam.exam (
                    id, code, code_normalized, name, kind_item_id, scope, subject_item_id,
                    timing, duration_minutes, max_score, practice_scoring, status, serving_version, check_status
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'PER_PART', 60, 100, 'RAW', 'PUBLISHED', 1, 'VALID')
                """,
                examId, code, code.toLowerCase(Locale.ROOT), name, kindItemId, scope,
                "SUBJECT".equals(scope) ? subjectItemId : null);
        createdExams.add(examId);

        String configJson = """
                {"code":"%s","name":"%s","kindItemId":"%s","kindCode":"%s","scope":"%s","timing":"PER_PART","buildMode":"STANDARD"}
                """.formatted(code, escape(name), kindItemId, kindCode, scope);

        StringBuilder sectionsJson = new StringBuilder();
        int idx = 0;
        for (Map.Entry<String, List<TopicQuotaSpec>> entry : quotasBySubjectCode.entrySet()) {
            if (idx++ > 0) {
                sectionsJson.append(',');
            }
            String quotasJson = entry.getValue().stream()
                    .map(q -> {
                        String enforcementPart = q.enforcement() == null
                                ? ""
                                : ",\"enforcement\":\"" + escape(q.enforcement()) + "\"";
                        return """
                                {"id":"%s","name":"%s","nodeIds":[%s],"count":5,"basis":"QUESTION"%s}
                                """.formatted(
                                UUID.randomUUID(),
                                escape(q.name()),
                                q.nodeIds().stream().map(u -> "\"" + u + "\"").collect(Collectors.joining(",")),
                                enforcementPart);
                    })
                    .collect(Collectors.joining(","));
            sectionsJson.append("""
                    {"id":"sec-%d","subjectCode":"%s","questionCount":50,"blocks":[],"topicQuotas":[%s]}
                    """.formatted(idx, entry.getKey(), quotasJson));
        }
        String partsJson = """
                {"parts":[{"id":"p1","order":1,"name":"Phần 1","durationMinutes":60,"questionCount":50,
                "participation":{"mode":"ALL"},"sections":[%s],"options":[]}]}
                """.formatted(sectionsJson);

        jdbc.update(
                """
                INSERT INTO exam.exam_version (
                    id, exam_id, version_no, config, parts, published_path_ids, serving_path_ids,
                    check_run_id, state, status, published_at, published_by
                )
                VALUES (?, ?, 1, ?::jsonb, ?::jsonb, ARRAY['default']::text[], ARRAY['default']::text[],
                        ?, 'SERVING', 'PUBLISHED', now(), ?)
                """,
                UUID.randomUUID(), examId, configJson, partsJson, UUID.randomUUID(), UUID.randomUUID());
        return examId;
    }

    public UUID insertAttempt(
            UUID userId,
            UUID examId,
            int examVersionNo,
            String examName,
            String examKindCode,
            String scope,
            UUID subjectItemId,
            AttemptState state,
            String faultFlag,
            Instant finishedAt,
            BigDecimal displayScore,
            BigDecimal maxScore,
            List<ItemSpec> items) {
        UUID attemptId = UUID.randomUUID();
        UUID partId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        UUID entitlementId = UUID.randomUUID();

        jdbc.update(
                """
                INSERT INTO attempt.attempt (
                    id, user_id, exam_id, exam_version_no, entitlement_id, grant_id,
                    exam_name, exam_kind_code, scope, subject_item_id, timing, navigation_mode,
                    choices, seed, generation_token, state, regrading,
                    started_at, finished_at, graded_at, max_score, raw_score, display_score,
                    fault_flag, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PER_PART', 'SEQUENTIAL',
                        '{}'::jsonb, 1, ?, ?, false,
                        ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                attemptId, userId, examId, examVersionNo, entitlementId, grantId,
                examName, examKindCode, scope, subjectItemId, UUID.randomUUID(), state.name(),
                finishedAt != null ? Timestamp.from(finishedAt.minusSeconds(600)) : Timestamp.from(Instant.now()),
                finishedAt != null ? Timestamp.from(finishedAt) : null,
                state == AttemptState.SCORED && finishedAt != null ? Timestamp.from(finishedAt) : null,
                maxScore, displayScore, displayScore, faultFlag,
                Timestamp.from(finishedAt != null ? finishedAt.minusSeconds(600) : Instant.now()),
                Timestamp.from(finishedAt != null ? finishedAt : Instant.now()));
        createdAttempts.add(attemptId);

        jdbc.update(
                """
                INSERT INTO attempt.attempt_part (
                    id, attempt_id, part_code, part_name, ord, state, seed
                )
                VALUES (?, ?, 'P1', 'Phần 1', 1, 'CLOSED', 1)
                """,
                partId, attemptId);

        if (!items.isEmpty()) {
            jdbc.batchUpdate(
                    """
                    INSERT INTO attempt.attempt_item (
                        id, attempt_id, part_id, subject_item_id, section_id, block_id,
                        parent_item_id, ord, unit_count, question_id, question_version_no,
                        question_type, points_max, in_scope, answer_seq, answer_received_at,
                        outcome, issued_mapid_ids
                    )
                    VALUES (?, ?, ?, ?, 'sec-1', 'blk-1', ?, ?, 1, ?, 1, ?, 1.0, ?, 1, ?, ?, ?)
                    """,
                    items,
                    500,
                    (ps, item) -> {
                        int ord = items.indexOf(item) + 1;
                        ps.setObject(1, item.itemId());
                        ps.setObject(2, attemptId);
                        ps.setObject(3, partId);
                        ps.setObject(4, item.subjectItemId());
                        ps.setObject(5, item.parentItemId());
                        ps.setInt(6, ord);
                        ps.setObject(7, item.questionId());
                        ps.setString(8, item.questionType().name());
                        ps.setBoolean(9, item.inScope());
                        ps.setTimestamp(10, item.answeredAt() != null ? Timestamp.from(item.answeredAt()) : null);
                        ps.setString(11, item.outcome() != null ? item.outcome().name() : null);
                        if (item.mapidIds() == null || item.mapidIds().isEmpty()) {
                            ps.setArray(12, null);
                        } else {
                            Array arr = ps.getConnection().createArrayOf("uuid", item.mapidIds().toArray(UUID[]::new));
                            ps.setArray(12, arr);
                        }
                    });
        }
        return attemptId;
    }

    public UUID levelIdByCode(String code) {
        return jdbc.queryForObject(
                """
                SELECT ci.id
                FROM catalog.catalog_item ci
                JOIN catalog.catalog_group cg ON cg.id = ci.group_id
                WHERE cg.code_normalized = 'question_level'
                  AND ci.code_normalized = ?
                """,
                UUID.class,
                code.trim().toLowerCase(Locale.ROOT));
    }

    public UUID insertQuestion(UUID subjectItemId, QuestionType type, UUID levelItemId) {
        return insertQuestion(null, null, subjectItemId, type, levelItemId);
    }

    public UUID insertQuestion(UUID parentId, Integer position, UUID subjectItemId, QuestionType type, UUID levelItemId) {
        UUID questionId = UUID.randomUUID();
        String code = "QAN-" + questionId.toString().substring(0, 8);
        jdbc.update(
                """
                INSERT INTO questionbank.question (
                    id, code, type, status, parent_id, position, subject_item_id, level_item_id, current_version_no
                )
                VALUES (?, ?, ?, 'READY', ?, ?, ?, ?, 1)
                """,
                questionId, code, type.name(), parentId, position, subjectItemId, levelItemId);
        createdQuestions.add(questionId);
        return questionId;
    }

    public void updateQuestionLevel(UUID questionId, UUID levelItemId) {
        jdbc.update("UPDATE questionbank.question SET level_item_id = ? WHERE id = ?", levelItemId, questionId);
    }

    public int countAnalysisRuns(UUID ownerId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM attempt.analysis_run WHERE owner_id = ?", Integer.class, ownerId);
        return count == null ? 0 : count;
    }

    public Integer ruleVersionOfRun(UUID runId) {
        return jdbc.queryForObject(
                "SELECT rule_version FROM attempt.analysis_run WHERE id = ?", Integer.class, runId);
    }

    public void cleanup() {
        for (UUID userId : createdUsers) {
            jdbc.update("DELETE FROM attempt.analysis_run WHERE owner_id = ?", userId);
        }
        for (UUID attemptId : createdAttempts) {
            jdbc.update("DELETE FROM attempt.attempt WHERE id = ?", attemptId);
        }
        createdAttempts.clear();
        for (int i = createdQuestions.size() - 1; i >= 0; i--) {
            jdbc.update("DELETE FROM questionbank.question WHERE id = ?", createdQuestions.get(i));
        }
        createdQuestions.clear();
        for (UUID examId : createdExams) {
            jdbc.update("DELETE FROM exam.exam_version WHERE exam_id = ?", examId);
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        createdExams.clear();
        for (int i = createdCatalogNodes.size() - 1; i >= 0; i--) {
            jdbc.update("DELETE FROM catalog.catalog_item WHERE id = ?", createdCatalogNodes.get(i));
        }
        createdCatalogNodes.clear();
        for (UUID userId : createdUsers) {
            jdbc.update("DELETE FROM identity.user_account WHERE id = ?", userId);
        }
        createdUsers.clear();
    }

    private static String escape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
