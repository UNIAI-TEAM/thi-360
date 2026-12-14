package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.support.LegacyShapeDatabase;
import vn.unicom.thi360.support.intake.spi.PublishedAiFeedback;
import vn.unicom.thi360.support.intake.spi.SupportReferenceSource;

class ExamSupportReferenceIT extends AbstractAttemptDsIT {
    @Autowired @Qualifier("examResultReferenceSource") SupportReferenceSource results;
    @Autowired @Qualifier("examAttemptReferenceSource") SupportReferenceSource attempts;
    @Autowired AttemptGradingService grading;

    @Test
    void genuineProvidersUseIssuedGrantAndPublishedScoreWithoutRevealingThePaper() throws Exception {
        UUID learner = createStudent("support-owner"), other = createStudent("support-other");
        var line = grant(learner, "DS-HSA-PART-MATH-MINI", 1, List.of());
        var attempt = startAndAwaitOpen(learner, UUID.randomUUID().toString(), line.entitlementId(), null);
        UUID id = attempt.getId();
        assertThat(context.getBeansOfType(PublishedAiFeedback.class)).hasSize(1);
        assertThat(attempts.suggestions(learner, 10)).contains(id);
        assertThat(attempts.deskLabel(learner, id)).isPresent().get().asString()
                .contains(" · ")
                .doesNotContain(id.toString());
        assertThat(attempts.visibleTo(other, id)).isFalse();
        assertThat(results.suggestions(learner, 10)).isEmpty();
        var session = claimSession(learner, id);
        assertThat(performSubmit(learner, id, UUID.randomUUID().toString(), session, new SubmitAttemptRequest(List.of()))
                .getResponse().getStatus()).isEqualTo(200);
        grading.gradeFinishedAttempt(id);
        var revision = results.suggestions(learner, 1).getFirst();
        assertThat(revision).isNotEqualTo(id);
        assertThat(results.deskLabel(learner, revision)).isPresent().get().asString()
                .contains(" · ")
                .doesNotContain(revision.toString());
        var result = mockMvc.perform(get("/api/v1/me/attempts/{id}/result", id)
                .with(AttemptTestFixtures.asExamUser(learner, "learner"))).andReturn();
        assertThat(json(result).required("officialRevisionId").asText()).isEqualTo(revision.toString());
        assertThat(results.visibleTo(other, revision)).isFalse();
        assertThat(results.visibleTo(learner, revision)).isTrue();
        String path = "/api/v1/me/attempts/result-revisions/{id}";
        var opened = mockMvc.perform(get(path, revision).with(AttemptTestFixtures.asExamUser(learner,"learner"))).andReturn();
        assertThat(opened.getResponse().getStatus()).isEqualTo(200);
        JsonNode score = json(opened);
        assertThat(score.required("attemptId").asText()).isEqualTo(id.toString());
        assertThat(score.required("displayScore").decimalValue()).isZero();
        assertThat(score.toString()).doesNotContain("answer", "solution", "content", "questionId", "asset");
        assertThat(mockMvc.perform(get(path, revision).with(AttemptTestFixtures.asExamUser(other,"other")))
                .andReturn().getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void legacyPreMigrationResultTicketSurvivesResultViewDropMigration() {
        String dbName = "support_ref_legacy_" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        UUID ownerId = UUID.randomUUID();
        UUID examId = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID entId = UUID.randomUUID();
        UUID grantId = UUID.randomUUID();
        UUID attemptId = UUID.randomUUID();
        UUID revisionId = UUID.randomUUID();
        UUID ticketId = UUID.randomUUID();
        try {
            String url = LegacyShapeDatabase.createAndSeed(POSTGRES, dbName, legacyDb -> {
                LegacyShapeDatabase.insertStudent(legacyDb, ownerId, "sr.legacy", "Support Legacy");
                legacyDb.update("""
                        INSERT INTO commerce.purchase_order
                            (id, code, user_id, buyer_username, buyer_full_name, product_type, exam_id, exam_version_no,
                             product_code, product_name, list_price_vnd, discount_applied, amount_due_vnd, attempts_granted,
                             benefits, result_view, payment_method, state, paid_at, fulfilled_at, created_at, updated_at, version)
                        VALUES (?, 'SR-LEG-01', ?, 'sr.legacy', 'Support Legacy', 'EXAM', ?, 1,
                                'SR-EXAM', 'Legacy Exam', 0, 'NONE', 0, 1, '{}'::jsonb, 'SCORE',
                                'FREE', 'FULFILLED', now(), now(), now(), now(), 0)
                        """, orderId, ownerId, examId);
                legacyDb.update("""
                        INSERT INTO commerce.entitlement (id, user_id, exam_id, source, attempts_total, attempts_used)
                        VALUES (?, ?, ?, 'PURCHASE', 1, 1)
                        """, entId, ownerId, examId);
                legacyDb.update("""
                        INSERT INTO commerce.entitlement_grant
                            (id, entitlement_id, kind, order_id, order_code, exam_id, attempts, attempts_used,
                             benefits, result_view, exam_version_no, granted_at, granted_by)
                        VALUES (?, ?, 'PURCHASE', ?, 'SR-LEG-01', ?, 1, 1, '{}'::jsonb, 'SCORE', 1, now(), 'seed')
                        """, grantId, entId, orderId, examId);
                legacyDb.update("""
                        INSERT INTO attempt.attempt
                            (id, user_id, exam_id, exam_version_no, entitlement_id, grant_id, exam_name,
                             exam_kind_code, scope, timing, navigation_mode, seed, generation_token,
                             state, regrading, result_view, practice_scoring, max_score,
                             raw_score, display_score, started_at, finished_at, graded_at)
                        VALUES (?, ?, ?, 1, ?, ?, 'Legacy Exam',
                                'HSA', 'FULL', 'SHARED', 'SEQUENTIAL', 1, gen_random_uuid(),
                                'SCORED', false, 'SCORE', 'RAW', 10, 5, 5, now() - interval '10 minutes', now(), now())
                        """, attemptId, ownerId, examId, entId, grantId);
                legacyDb.update("""
                        INSERT INTO commerce.entitlement_usage (id, grant_id, attempt_id, state)
                        VALUES (?, ?, ?, 'USED')
                        """, UUID.randomUUID(), grantId, attemptId);
                legacyDb.update("""
                        INSERT INTO attempt.official_grade_revision
                            (id, attempt_id, revision_no, previous_id, attempt_version, initial_issuance,
                             source_kind, effective_at, exam_id, exam_version_no, exam_kind_code, scope,
                             grant_id, scoring_method, raw_score, display_score, raw_max, scale_max, end_reason)
                        VALUES (?, ?, 1, NULL, 1, true, 'AUTOMATIC', now(), ?, 1, 'HSA', 'FULL',
                                ?, 'RAW', 5.00, 5.00, 10.00, 10.00, 'SUBMITTED')
                        """, revisionId, attemptId, examId, grantId);
                legacyDb.update("""
                        INSERT INTO support.ticket
                            (id, owner_id, request_key, fingerprint, queue_id, category, channel,
                             source_id, state, version, received_at)
                        VALUES (?, ?, 'sr-legacy-key', decode('01020304', 'hex'), ?, 'RESULT', 'WEB',
                                ?, 'NEW', 0, now())
                        """, ticketId, ownerId, UUID.randomUUID(), revisionId);
            });

            var ds = new DriverManagerDataSource(url, POSTGRES.getUsername(), POSTGRES.getPassword());
            Flyway.configure()
                    .dataSource(ds)
                    .defaultSchema("shared")
                    .schemas(ApplicationFlyway.schemas())
                    .table("flyway_schema_history")
                    .locations("classpath:db/migration")
                    .placeholders(Map.of("auditAppRole", POSTGRES.getUsername()))
                    .load()
                    .migrate();

            JdbcTemplate migrated = new JdbcTemplate(ds);
            assertThat(migrated.queryForObject(
                    "SELECT source_id FROM support.ticket WHERE id = ?", UUID.class, ticketId))
                    .isEqualTo(revisionId);
            assertThat(migrated.queryForObject("""
                    SELECT count(*) FROM attempt.attempt a
                    JOIN attempt.official_grade_revision r ON r.attempt_id = a.id AND r.grant_id = a.grant_id
                    JOIN commerce.entitlement_usage u ON u.attempt_id = a.id AND u.grant_id = a.grant_id
                    JOIN commerce.entitlement_grant g ON g.id = u.grant_id
                    JOIN commerce.entitlement e ON e.id = g.entitlement_id AND e.exam_id = g.exam_id
                    WHERE a.user_id = ? AND r.id = ? AND a.started_at IS NOT NULL AND u.state IN ('RESERVED','USED')
                    """, Integer.class, ownerId, revisionId)).isEqualTo(1);
        } finally {
            jdbc.execute("DROP DATABASE IF EXISTS " + dbName + " WITH (FORCE)");
        }
    }
}
