package vn.unicom.thi360.audit.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import vn.unicom.thi360.AbstractIntegrationTest;
import vn.unicom.thi360.attempt.AttemptTestFixtures;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.application.AttemptOverdueCloser;
import vn.unicom.thi360.attempt.application.AttemptStaleWorker;
import vn.unicom.thi360.audit.application.AuditArchiveJob;
import vn.unicom.thi360.audit.infrastructure.AuditPartitionManager.QuarterPartition;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.exam.spi.PublishedExamPort;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.shared.outbox.OutboxRelay;
import vn.unicom.thi360.shared.testapi.MutableClock;
import vn.unicom.thi360.support.PublishedExamSetSupport;

@Import(AttemptTestFixtures.MutableClockConfig.class)
class OperationsSourceFlowsIT extends AbstractIntegrationTest {
    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        PublishedExamSetSupport.useDatabase(registry, POSTGRES);
    }

    @Autowired ApplicationContext context;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired OutboxRelay relay;
    @Autowired AuditArchiveJob archive;
    @Autowired MutableClock clock;
    @Autowired EntitlementGrantService grants;
    @Autowired PublishedExamPort exams;
    @Autowired AttemptOverdueCloser closer;
    @Autowired AttemptGradingService grading;
    @Autowired AttemptStaleWorker stale;
    private UUID learner, exam;
    private int version;

    @BeforeEach
    void source() {
        AttemptTestFixtures.ensureDsBuilt(context);
        clock.setAt(AttemptTestFixtures.DEFAULT_CLOCK_START);
        learner = AttemptTestFixtures.createStudentAccount(jdbc, "event-" + UUID.randomUUID().toString().substring(0, 10));
        exam = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-PART-MATH-MINI");
        version = exams.findServing(exam).orElseThrow().version().versionNo();
    }

    @Test
    void classAssignmentAndRevocationLeavePrivateReasonsOnlyAtSource() throws Exception {
        clock.setAt(Instant.parse("2018-09-30T23:59:59Z"));
        UUID operator = UUID.randomUUID();
        String marker = "private-source-" + UUID.randomUUID();
        var admin = asUser(operator, "class-editor", Permissions.CLASS_MODIFY);
        UUID classroom = UUID.fromString(call(post("/api/v1/admin/classes").with(admin),
                json.createObjectNode().put("code", "E" + UUID.randomUUID().toString().substring(0, 8))
                        .put("name", "Event classroom").toString(), 201).get("id").asText());
        String path = "/api/v1/admin/classes/" + classroom;
        call(post(path + "/members").with(admin), "{\"userIds\":[\"" + learner + "\"]}", 200);
        var command = json.createObjectNode().put("attemptsGranted", 2).put("resultView", "SCORE_AND_ANSWERS")
                .put("autoGrantNewMembers", true).put("note", marker);
        command.putArray("examIds").add(exam.toString());
        String key = UUID.randomUUID().toString();
        var assigned = call(post(path + "/exam-assignments").with(admin).header("Idempotency-Key", key),
                command.toString(), 201);
        UUID assignment = UUID.fromString(assigned.at("/assignments/0/id").asText());
        call(post(path + "/exam-assignments").with(admin).header("Idempotency-Key", key), command.toString(), 201);
        UUID grant = jdbc.queryForObject("SELECT id FROM commerce.entitlement_grant WHERE class_assignment_id=?",
                UUID.class, assignment);
        String revoke = path + "/exam-assignments/" + assignment + "/revoke";
        call(post(revoke).with(admin).header("Idempotency-Key", UUID.randomUUID()), "{\"reason\":\"" + marker + "\"}", 200);
        assertThat(jdbc.queryForObject("SELECT revoke_reason FROM commerce.class_exam_assignment WHERE id=?",
                String.class, assignment)).isEqualTo(marker);
        drain();
        for (String store : List.of("audit_event", "audit_event_archive")) {
            if (store.equals("audit_event_archive")) {
                assertThat(jdbc.queryForObject(
                        "SELECT relowner::regrole::text FROM pg_class WHERE oid='audit.audit_event_2018q3'::regclass",
                        String.class)).isEqualTo("thi360_audit_maint");
                archive.archivePartition(QuarterPartition.of(2018, 3));
            }
            var actual = jdbc.queryForList("SELECT action FROM audit." + store
                    + " WHERE target_id IN (?,?) AND actor_id=? ORDER BY action",
                    String.class, assignment.toString(), grant.toString(), operator);
            assertThat(actual).containsExactlyInAnyOrder("CLASS_EXAM_ASSIGNED", "CLASS_EXAM_ASSIGNMENT_REVOKED",
                    "CLASS_GRANT_CREATED", "CLASS_GRANT_REVOKED");
            assertThat(jdbc.queryForList("SELECT to_jsonb(e)::text FROM audit." + store
                    + " e WHERE target_id IN (?,?)", String.class, assignment.toString(), grant.toString()))
                    .allSatisfy(row -> assertThat(row).doesNotContain(marker));
        }
        assertThat(jdbc.queryForList("""
                SELECT payload::text FROM shared.outbox_event WHERE topic='audit' AND payload->>'targetId' IN (?,?)
                """, String.class, assignment.toString(), grant.toString())).hasSize(4)
                .allSatisfy(payload -> assertThat(payload).doesNotContain(marker));
        assertThat(jdbc.queryForList("""
                SELECT to_jsonb(t)::text FROM audit.operation_transition t WHERE target_id IN (?,?)
                """, String.class, assignment, grant)).hasSize(4).allSatisfy(row -> assertThat(row).doesNotContain(marker));
    }

    @Test
    void submitAndAutomaticGradeRetainExamVersionAndSourceIdentity() throws Exception {
        UUID attempt = start();
        String path = "/api/v1/me/attempts/" + attempt;
        var user = AttemptTestFixtures.asExamUser(learner, "learner");
        UUID session = UUID.fromString(call(post(path + "/session").with(user), null, 200).get("sessionId").asText());
        var rejected = call(put(path + "/answers").with(user).header("X-Attempt-Session", session),
                "{\"changes\":[{\"itemId\":\"" + UUID.randomUUID() + "\",\"seq\":1,\"answer\":null}]}", 200);
        assertThat(rejected.at("/results/0/reason").asText()).isEqualTo("NOT_IN_SCOPE");
        String key = UUID.randomUUID().toString();
        for (int i = 0; i < 2; i++) {
            call(post(path + "/submit").with(user).header("X-Attempt-Session", session).header("Idempotency-Key", key),
                    "{\"finalAnswers\":[]}", 200);
        }
        drain();
        assertEvent(attempt, "STARTED", learner, false);
        assertEvent(attempt, "SAVE_REJECTED", learner, true);
        assertEvent(attempt, "SUBMITTED", learner, false);
        assertEvent(attempt, "GRADED", null, false);
    }

    @Test
    void timeoutAndGradingFailureDiscloseOnlySafeGroupAndVersion() throws Exception {
        UUID attempt = start();
        closer.closeIfOverdue(attempt, clock.instant().plus(Duration.ofDays(3)));
        String marker = "grading-private-marker";
        grading.markGradingError(attempt, marker);
        drain();
        assertEvent(attempt, "TIME_UP", null, false);
        assertEvent(attempt, "GRADING_FAILED", null, true);
        assertThat(jdbc.queryForObject("""
                SELECT payload::text FROM shared.outbox_event WHERE payload->>'action'='ATTEMPT_GRADING_FAILED'
                AND payload->>'targetId'=?
                """, String.class, attempt.toString())).doesNotContain(marker);
    }

    private UUID start() throws Exception {
        var grant = AttemptTestFixtures.grantExam(grants, learner, exam, 2, List.of(), "SCORE_AND_ANSWERS", version);
        var response = call(post("/api/v1/me/attempts").with(AttemptTestFixtures.asExamUser(learner, "learner"))
                        .header("Idempotency-Key", UUID.randomUUID()),
                "{\"entitlementId\":\"" + grant.entitlementId() + "\"}", 202);
        UUID id = UUID.fromString(response.get("attemptId").asText());
        await().atMost(Duration.ofSeconds(25)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT state FROM attempt.attempt WHERE id=?", String.class, id)).isEqualTo("IN_PROGRESS"));
        return id;
    }

    @Test
    void unopenedStaleAttemptRecordsTheWorkerFailureAndSourceVersion() {
        UUID attempt = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,entitlement_id,grant_id,exam_kind_code,exam_name,
                    exam_version_no,scope,timing,navigation_mode,seed,generation_token,state,result_view,created_at)
                VALUES (?,?,?,?,?,'HSA','Stale fixture',?,'FULL','SHARED','FREE',1,?,'STARTING','SCORE',?)
                """, attempt, learner, exam, UUID.randomUUID(), UUID.randomUUID(), version, UUID.randomUUID(),
                java.sql.Timestamp.from(clock.instant().minus(Duration.ofDays(1))));
        assertThat(stale.sweepStaleStarting()).isPositive();
        assertThat(jdbc.queryForObject("SELECT abort_reason FROM attempt.attempt WHERE id=? AND state='ABORTED'",
                String.class, attempt)).isEqualTo("STALE_STARTING");
        drain();
        assertEvent(attempt, "GENERATION_FAILED", null, true);
        assertThat(jdbc.queryForObject("""
                SELECT reason FROM audit.audit_event WHERE target_id=? AND action='ATTEMPT_GENERATION_FAILED'
                """, String.class, attempt.toString())).isEqualTo("STALE_STARTING");
    }

    @Test
    void expiredChoiceAfterFinishingTwoPartsRecordsTheWorkerClose() throws Exception {
        exam = AttemptTestFixtures.dsExamId(jdbc, "DS-HSA-FULL-MINI");
        version = exams.findServing(exam).orElseThrow().version().versionNo();
        UUID attempt = start();
        String path = "/api/v1/me/attempts/" + attempt;
        var user = AttemptTestFixtures.asExamUser(learner, "learner");
        var session = call(post(path + "/session").with(user), null, 200).get("sessionId").asText();
        var parts = jdbc.queryForList("SELECT id FROM attempt.attempt_part WHERE attempt_id=? ORDER BY ord",
                UUID.class, attempt);
        assertThat(parts).hasSize(3);
        for (var part : parts.subList(0, 2)) {
            call(post(path + "/parts/" + part + "/finish").with(user).header("X-Attempt-Session", session), null, 200);
        }
        var deadline = jdbc.queryForObject("""
                SELECT choice_deadline_at FROM attempt.attempt_part WHERE id=? AND state='AWAITING_CHOICE'
                """, java.sql.Timestamp.class, parts.getLast()).toInstant();
        clock.setAt(deadline);
        closer.closeIfOverdue(attempt, deadline);
        assertThat(jdbc.queryForObject("SELECT end_reason FROM attempt.attempt WHERE id=?", String.class, attempt))
                .isEqualTo("CHOICE_TIMEOUT");
        drain();
        assertEvent(attempt, "CHOICE_TIMEOUT", null, false);
    }

    private void assertEvent(UUID attempt, String type, UUID actor, boolean failure) {
        UUID sourceEvent = jdbc.queryForObject("SELECT id FROM attempt.attempt_event WHERE attempt_id=? AND type=?",
                UUID.class, attempt, type);
        String action = "ATTEMPT_" + type;
        var event = jdbc.queryForMap("""
                SELECT e.actor_type,e.actor_id,e.error_code,e.outcome,e.after->>'versionNo' AS version
                FROM audit.operation_transition t JOIN audit.audit_event e ON e.id=t.event_id
                WHERE t.target_id=? AND t.transition_key=? AND e.action=?
                """, attempt, action + ":" + sourceEvent, action);
        assertThat(event.get("version")).isEqualTo(Integer.toString(version));
        assertThat(((Number) event.get("actor_type")).intValue()).isEqualTo(actor == null ? 3 : 1);
        assertThat(event.get("actor_id")).isEqualTo(actor);
        assertThat(((Number) event.get("outcome")).intValue()).isEqualTo(failure ? 2 : 1);
        assertThat(event.get("error_code")).isEqualTo(failure ? type : null);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, String body, int statusCode) throws Exception {
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return json.readTree(mockMvc.perform(request).andExpect(status().is(statusCode))
                .andReturn().getResponse().getContentAsString());
    }

    private void drain() {
        while (relay.relayBatch(500) > 0) {}
    }
}
