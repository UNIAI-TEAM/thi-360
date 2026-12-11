package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.domain.EssayAiDraftRecord;
import vn.unicom.thi360.attempt.domain.EssayAssignment;
import vn.unicom.thi360.attempt.domain.EssayGrade;
import vn.unicom.thi360.attempt.domain.RegradeCase;
import vn.unicom.thi360.attempt.domain.RegradeCaseItem;
import vn.unicom.thi360.attempt.domain.grading.EssayAiAutoDecision;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.Confidence;
import vn.unicom.thi360.attempt.domain.grading.EssayAiDraft.CriterionDraft;
import vn.unicom.thi360.attempt.domain.grading.EssayAiState;
import vn.unicom.thi360.attempt.domain.grading.GradingRound;
import vn.unicom.thi360.attempt.domain.grading.RegradeSource;
import vn.unicom.thi360.attempt.domain.grading.RegradeState;
import vn.unicom.thi360.attempt.infrastructure.EssayAiDraftRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayAssignmentRepository;
import vn.unicom.thi360.attempt.infrastructure.EssayGradeRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseItemRepository;
import vn.unicom.thi360.attempt.infrastructure.RegradeCaseRepository;
import vn.unicom.thi360.exam.spi.ExamAiSettingsPort;
import vn.unicom.thi360.shared.ids.Ids;

class EssayOperationsSchemaIT extends AbstractIntegrationTest {

    @Autowired private JdbcTemplate jdbc;
    @Autowired private EssayAiDraftRepository essayAiDraftRepository;
    @Autowired private EssayAssignmentRepository essayAssignmentRepository;
    @Autowired private EssayGradeRepository essayGradeRepository;
    @Autowired private RegradeCaseRepository regradeCaseRepository;
    @Autowired private RegradeCaseItemRepository regradeCaseItemRepository;
    @Autowired private ExamAiSettingsPort examAiSettingsPort;
    @Autowired private PlatformTransactionManager transactionManager;

    private final List<UUID> attemptIds = new java.util.ArrayList<>();
    private final List<UUID> examIds = new java.util.ArrayList<>();
    private final List<UUID> aiTaskIds = new java.util.ArrayList<>();

    @AfterEach
    void cleanup() {
        for (UUID attemptId : attemptIds) {
            jdbc.update("DELETE FROM attempt.attempt_item WHERE attempt_id = ?", attemptId);
            jdbc.update("DELETE FROM attempt.attempt_part WHERE attempt_id = ?", attemptId);
            jdbc.update("DELETE FROM attempt.attempt WHERE id = ?", attemptId);
            jdbc.update("DELETE FROM attempt.student_notification WHERE attempt_id = ?", attemptId);
        }
        attemptIds.clear();
        for (UUID taskId : aiTaskIds) {
            jdbc.update("DELETE FROM ai.output WHERE task_id = ?", taskId);
            jdbc.update("DELETE FROM ai.model_call WHERE task_id = ?", taskId);
            jdbc.update("DELETE FROM ai.task WHERE id = ?", taskId);
        }
        aiTaskIds.clear();
        for (UUID examId : examIds) {
            jdbc.update("DELETE FROM exam.exam WHERE id = ?", examId);
        }
        examIds.clear();
    }

    @Test
    void schemaColumnsAndTypesMatchContract() {
        Map<String, Object> aiPointsCol = jdbc.queryForMap("""
                SELECT data_type, numeric_precision, numeric_scale
                FROM information_schema.columns
                WHERE table_schema = 'attempt'
                  AND table_name = 'essay_grade'
                  AND column_name = 'ai_points'
                """);
        assertThat(aiPointsCol.get("data_type")).isEqualTo("numeric");
        assertThat(((Number) aiPointsCol.get("numeric_precision")).intValue()).isEqualTo(10);
        assertThat(((Number) aiPointsCol.get("numeric_scale")).intValue()).isEqualTo(4);

        assertColumnExists("attempt", "essay_grade", "ai_output_id", "uuid");
        assertColumnExists("attempt", "essay_grade", "round", "text");
        assertColumnExists("attempt", "essay_grade", "regrade_case_id", "uuid");
        assertColumnExists("attempt", "essay_grade", "sla_start_at", "timestamp with time zone");
        assertColumnExists("attempt", "essay_grade", "due_at", "timestamp with time zone");
        assertColumnExists("attempt", "essay_grade", "previous_final_id", "uuid");
        assertColumnExists("attempt", "essay_grade", "matches_ai", "boolean");
        assertColumnExists("attempt", "essay_ai_draft", "output_id", "uuid");
        assertColumnExists("exam", "exam", "ai_essay_draft", "boolean");
    }

    @Test
    void examAiEssayDraftFlagAndAiAndReportingFeatureChecksWork() {
        UUID examId = Ids.newId();
        examIds.add(examId);
        String code = "EX-T1-" + examId.toString().substring(0, 8);
        jdbc.update("""
                INSERT INTO exam.exam
                    (id, code, code_normalized, name, scope, timing, practice_scoring, status, check_status)
                VALUES (?, ?, ?, 'T1 Schema Exam', 'FULL', 'SHARED', 'RAW', 'DRAFT', 'UNCHECKED')
                """, examId, code, code.toLowerCase());

        assertThat(examAiSettingsPort.essayDraftEnabled(examId)).isFalse();
        jdbc.update("UPDATE exam.exam SET ai_essay_draft = true WHERE id = ?", examId);
        assertThat(examAiSettingsPort.essayDraftEnabled(examId)).isTrue();
        assertThat(examAiSettingsPort.essayDraftEnabled(Ids.newId())).isFalse();

        UUID taskId = Ids.newId();
        aiTaskIds.add(taskId);
        jdbc.update("""
                INSERT INTO ai.task (id, feature, result_key, subject, fingerprint, state)
                VALUES (?, 'ESSAY_DRAFT', ?, '{}'::jsonb, 'fp-1', 'COMPLETED')
                """, taskId, "rk-" + taskId);
        jdbc.update("""
                INSERT INTO ai.model_call (id, task_id, usage_feature, call_no, model_sent)
                VALUES (?, ?, 'ESSAY_DRAFT', 1, 'gpt-test')
                """, Ids.newId(), taskId);
        jdbc.update("""
                INSERT INTO ai.output
                    (id, task_id, feature, result_key, fingerprint, subject, content, schema_version, prompt_version)
                VALUES (?, ?, 'ESSAY_DRAFT', ?, 'fp-1', '{}'::jsonb, '{}'::jsonb, 1, 1)
                """, Ids.newId(), taskId, "rk-" + taskId);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO ai.task (id, feature, result_key, subject, fingerprint, state)
                VALUES (?, 'UNKNOWN_FEATURE', ?, '{}'::jsonb, 'fp-2', 'REQUESTED')
                """, Ids.newId(), "rk-bad-" + Ids.newId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        Boolean metricFactExists = jdbc.queryForObject("""
                SELECT EXISTS (
                    SELECT 1 FROM information_schema.tables
                    WHERE table_schema = 'reporting' AND table_name = 'metric_event_fact'
                )
                """, Boolean.class);
        assertThat(metricFactExists).isFalse();
    }

    @Test
    void regradeCaseUniqueOpenIndexAndChecksEnforced() {
        Fixture f = insertMinimalAttemptAndEssayItem();
        Instant now = Instant.parse("2026-12-12T08:00:00Z");
        UUID requester = Ids.newId();

        RegradeCase first = RegradeCase.openStaffRequest(Ids.newId(), f.attemptId(), requester, "Need review", now);
        regradeCaseRepository.saveAndFlush(first);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO attempt.regrade_case
                    (id, attempt_id, source, state, requested_by, reason, submitted_at)
                VALUES (?, ?, 'APPEAL', 'SUBMITTED', ?, 'Duplicate open appeal', now())
                """, Ids.newId(), f.attemptId(), Ids.newId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23505"));

        assertThatThrownBy(() -> jdbc.update("""
                UPDATE attempt.regrade_case
                SET decided_by = requested_by, self_approved = false
                WHERE id = ?
                """, first.getId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        jdbc.update("""
                UPDATE attempt.regrade_case
                SET decided_by = requested_by, self_approved = true, state = 'REJECTED', decided_at = now()
                WHERE id = ?
                """, first.getId());

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO attempt.regrade_case
                    (id, attempt_id, source, state, requested_by, submitted_at)
                VALUES (?, ?, 'STAFF', 'SUBMITTED', ?, now())
                """, Ids.newId(), f.attemptId(), Ids.newId()))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        String idemKey = "idem-" + Ids.newId();
        RegradeCase appeal = RegradeCase.openAppeal(
                Ids.newId(), f.attemptId(), Ids.newId(), "Appeal reason long enough", now, idemKey);
        regradeCaseRepository.saveAndFlush(appeal);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO attempt.regrade_case
                    (id, attempt_id, source, state, requested_by, submitted_at, idempotency_key)
                VALUES (?, ?, 'APPEAL', 'REJECTED', ?, now(), ?)
                """, Ids.newId(), f.attemptId(), Ids.newId(), idemKey))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23505"));
    }

    @Test
    void finalEssayGradeImmutableTriggerRejectsUpdateButAllowsSuperseding() {
        Fixture f = insertMinimalAttemptAndEssayItem();
        Instant now = Instant.parse("2026-12-12T09:00:00Z");
        UUID gradeId = Ids.newId();
        UUID aiOutputId = Ids.newId();

        jdbc.update("""
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, points, state, claimed_at, last_activity_at, finalized_at,
                     round, sla_start_at, due_at, ai_output_id, ai_points, matches_ai)
                VALUES (?, ?, ?, 7.5000, 'FINAL', ?, ?, ?, 'FIRST', ?, ?, ?, 7.2500, false)
                """,
                gradeId,
                f.itemId(),
                Ids.newId(),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now.plusSeconds(86400)),
                aiOutputId);

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE attempt.essay_grade SET round = 'APPEAL' WHERE id = ?",
                gradeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        assertThatThrownBy(() -> jdbc.update(
                "UPDATE attempt.essay_grade SET ai_points = 8.0000 WHERE id = ?",
                gradeId))
                .isInstanceOf(DataIntegrityViolationException.class)
                .satisfies(ex -> assertThat(sqlState(ex)).isEqualTo("23514"));

        EssayGrade loaded = essayGradeRepository.findById(gradeId).orElseThrow();
        assertThat(loaded.getRound()).isEqualTo(GradingRound.FIRST);
        assertThat(loaded.getAiOutputId()).isEqualTo(aiOutputId);
        assertThat(loaded.getAiPoints()).isEqualByComparingTo("7.2500");
        assertThat(loaded.getMatchesAi()).isFalse();

        UUID draftId = Ids.newId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("UPDATE attempt.essay_grade SET superseded_by = ? WHERE id = ?", draftId, gradeId);
            jdbc.update("""
                    INSERT INTO attempt.essay_grade
                        (id, attempt_item_id, grader_id, state, claimed_at, last_activity_at)
                    VALUES (?, ?, ?, 'DRAFT', ?, ?)
                    """,
                    draftId,
                    f.itemId(),
                    Ids.newId(),
                    java.sql.Timestamp.from(now.plusSeconds(60)),
                    java.sql.Timestamp.from(now.plusSeconds(60)));
        });
        assertThat(essayGradeRepository.findById(gradeId).orElseThrow().getSupersededBy()).isEqualTo(draftId);
    }

    @Test
    void jpaEntitiesPersistEssayAiDraftAssignmentAndRegradeCaseItem() {
        Fixture f = insertMinimalAttemptAndEssayItem();
        Instant now = Instant.parse("2026-12-12T10:00:00Z");

        EssayAiDraftRecord aiDraft = EssayAiDraftRecord.forAutoDecision(
                f.itemId(), EssayAiAutoDecision.REQUESTED, now);
        aiDraft.markGenerating("rk-1", now);
        UUID outputId = Ids.newId();
        aiDraft.publish(
                new EssayAiDraft(
                        List.of(new CriterionDraft("c1", new BigDecimal("0.0417"), "Tốt")),
                        new BigDecimal("0.0417"),
                        "Đạt yêu cầu",
                        Confidence.HIGH),
                outputId,
                now);
        essayAiDraftRepository.saveAndFlush(aiDraft);

        EssayAiDraftRecord reloadedDraft = essayAiDraftRepository.findById(f.itemId()).orElseThrow();
        assertThat(reloadedDraft.getState()).isEqualTo(EssayAiState.READY);
        assertThat(reloadedDraft.getOutputId()).isEqualTo(outputId);
        assertThat(reloadedDraft.getDraft().points()).isEqualByComparingTo("0.0417");
        assertThat(reloadedDraft.getDraft().criteria()).hasSize(1);
        assertThat(reloadedDraft.getDraft().confidence()).isEqualTo(Confidence.HIGH);

        EssayAssignment assignment = EssayAssignment.openFirstRound(
                f.itemId(), now, now.plusSeconds(3 * 86400L));
        essayAssignmentRepository.saveAndFlush(assignment);
        assertThat(essayAssignmentRepository.findById(f.itemId()).orElseThrow().getRound())
                .isEqualTo(GradingRound.FIRST);

        UUID baseFinalId = Ids.newId();
        jdbc.update("""
                INSERT INTO attempt.essay_grade
                    (id, attempt_item_id, grader_id, points, state, claimed_at, last_activity_at, finalized_at)
                VALUES (?, ?, ?, 5.0000, 'FINAL', ?, ?, ?)
                """,
                baseFinalId,
                f.itemId(),
                Ids.newId(),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now),
                java.sql.Timestamp.from(now));

        RegradeCase regradeCase = RegradeCase.openStaffRequest(
                Ids.newId(), f.attemptId(), Ids.newId(), "Check score", now);
        regradeCaseRepository.saveAndFlush(regradeCase);
        RegradeCaseItem caseItem = new RegradeCaseItem(regradeCase.getId(), f.itemId(), baseFinalId);
        regradeCaseItemRepository.saveAndFlush(caseItem);

        List<RegradeCaseItem> loadedItems = regradeCaseItemRepository.findByCaseIdOrderByItemIdAsc(regradeCase.getId());
        assertThat(loadedItems).hasSize(1);
        assertThat(loadedItems.getFirst().getBaseFinalId()).isEqualTo(baseFinalId);
        assertThat(regradeCase.getSource()).isEqualTo(RegradeSource.STAFF);
        assertThat(regradeCase.getState()).isEqualTo(RegradeState.PENDING);
    }

    private void assertColumnExists(String schema, String table, String column, String expectedDataType) {
        String dataType = jdbc.queryForObject("""
                SELECT data_type
                FROM information_schema.columns
                WHERE table_schema = ? AND table_name = ? AND column_name = ?
                """, String.class, schema, table, column);
        assertThat(dataType).isEqualTo(expectedDataType);
    }

    private Fixture insertMinimalAttemptAndEssayItem() {
        UUID attemptId = Ids.newId();
        UUID partId = Ids.newId();
        UUID itemId = Ids.newId();
        attemptIds.add(attemptId);

        jdbc.update("""
                INSERT INTO attempt.attempt
                    (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name, exam_kind_code,
                     scope, timing, navigation_mode, seed, generation_token, state)
                VALUES (?, ?, ?, 1, ?, ?, 'T1 Schema Attempt', 'BCA', 'FULL', 'SHARED', 'SEQUENTIAL', 1, ?, 'PENDING_REVIEW')
                """, attemptId, Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId(), Ids.newId());

        jdbc.update("""
                INSERT INTO attempt.attempt_part
                    (id, attempt_id, part_code, part_name, ord, state, seed)
                VALUES (?, ?, 'P1', 'Part 1', 0, 'CLOSED', 1)
                """, partId, attemptId);

        jdbc.update("""
                INSERT INTO attempt.attempt_item
                    (id, attempt_id, part_id, section_id, block_id, ord, question_id, question_version_no, question_type, points_max)
                VALUES (?, ?, ?, 'sec-1', 'blk-1', 0, ?, 1, 'ESSAY', 10.0000)
                """, itemId, attemptId, partId, Ids.newId());

        return new Fixture(attemptId, partId, itemId);
    }

    private static String sqlState(Throwable ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof SQLException sqlEx && sqlEx.getSQLState() != null) {
                return sqlEx.getSQLState();
            }
            cur = cur.getCause();
        }
        return null;
    }

    private record Fixture(UUID attemptId, UUID partId, UUID itemId) {}
}
