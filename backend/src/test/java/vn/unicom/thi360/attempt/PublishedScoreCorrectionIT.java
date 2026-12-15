package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;

@TestPropertySource(properties = "thi360.attempt.score-corrections.enabled=true")
class PublishedScoreCorrectionIT extends ScoreCorrectionFixture {
    private static final String PATH = "/api/v1/admin/grading/corrections";
    @MockitoSpyBean AttemptGradingService gradingSpy;
    @Autowired OfficialGradeSource grades;

    @Test
    void independentApprovalPublishesOnlyIssuedVersionAndReplayRetainsOriginals() throws Exception {
        Actor maker = actor("GRADING.MODIFY");
        Actor reviewer = actor("GRADING.MANAGE");
        Actor modifierOnly = actor("GRADING.MODIFY");
        Actor editor = actor("QUESTION.MODIFY", "QUESTION.VIEW");
        Actor learner = actor();
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID a = scoredAttemptOf(question, 1, learner), b = scoredAttemptOf(question, 1, learner);
        editQuestion(editor, question, false);
        var initial = OfficialGradeAt.at(db, grades, a, java.time.Instant.now()).orElseThrow();
        assertThat(initial.initialIssuance()).isTrue();
        assertThat(initial.previousId()).isNull();
        assertThat(initial.displayScore()).isZero();
        assertThat(initial.scaleMax()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(OfficialGradeAt.at(db, grades, a, initial.effectiveAt().minusNanos(1000))).isEmpty();
        assertThat(initial.items()).singleElement().satisfies(i -> assertThat(i.knowledge())
                .isInstanceOf(OfficialGradeSource.Knowledge.Unobserved.class));
        UUID correction = UUID.fromString(response(call(maker, "", Map.of("questionId", question, "issuedVersion", 1,
                "ruleVersion", 2, "evidenceId", UUID.randomUUID())).andExpect(status().isOk())).path("id").asText());
        String entry = "/" + correction;
        call(maker, entry + "/publication", Map.of("version", 0)).andExpect(status().isConflict());
        var working = response(call(maker, entry + "/preview", Map.of("version", 0)).andExpect(status().isConflict()));
        assertThat(working.path("code").asText()).isEqualTo("CORRECTION_RULE_UNAVAILABLE");
        assertThat(publications(correction)).isZero();
        ready(editor, question);
        UUID untouched = scoredAttemptOf(question, 2, learner);
        String approvedRule = publishedSnapshot(question, 2);
        JsonNode preview = response(call(maker, entry + "/preview", Map.of("version", 0)).andExpect(status().isOk()));
        assertThat(preview.path("targets")).hasSize(2);
        var ids = List.of(a, b).stream().sorted().toList();
        assertThat(preview.findValuesAsText("attemptId")).containsExactlyInAnyOrder(a.toString(), b.toString());
        for (var row : preview.path("targets")) {
            assertThat(row.path("beforeScore").decimalValue()).isZero();
            assertThat(row.path("previewScore").decimalValue()).isEqualByComparingTo(BigDecimal.ONE);
        }
        Map<String, Object> approval = Map.of("version", 1, "attemptIds", ids, "decision", "APPROVE");
        call(maker, entry + "/approval", approval).andExpect(status().isForbidden());
        call(modifierOnly, entry + "/approval", approval).andExpect(status().isForbidden());
        call(reviewer, entry + "/approval", Map.of("version", 1, "attemptIds", List.of(a), "decision", "APPROVE"))
                .andExpect(status().isConflict());
        call(reviewer, entry + "/approval", approval).andExpect(status().isOk());
        for (UUID id : List.of(a, b, untouched)) {
            assertThat(learnerHistory(learner, id)).isEmpty();
            assertThat(learnerScore(learner, id)).isZero();
        }
        assertThat(score(a)).isZero();
        assertThat(score(b)).isZero();
        assertThat(publications(correction)).isZero();

        AtomicInteger writes = new AtomicInteger();
        doAnswer(invocation -> {
            if (writes.incrementAndGet() == 2) throw new IllegalStateException("Disposable fixture: interrupted publication");
            return invocation.callRealMethod();
        }).when(gradingSpy).publishCorrection(any(), any(), any());
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isInternalServerError());
        assertThat(publications(correction)).isOne();
        var retained = db.queryForMap("SELECT id, attempt_id FROM attempt.score_publication WHERE correction_id=?", correction);
        assertThat(score((UUID) retained.get("attempt_id"))).isEqualByComparingTo("1");
        assertThat(score(a.equals(retained.get("attempt_id")) ? b : a)).isZero();
        editQuestion(editor, question, true);
        ready(editor, question);
        assertThat(publishedSnapshot(question, 2)).isEqualTo(approvedRule);
        var pool = Executors.newFixedThreadPool(2);
        try {
            Callable<Integer> publish = () -> call(maker, entry + "/publication", Map.of("version", 2))
                    .andReturn().getResponse().getStatus();
            var results = pool.invokeAll(List.of(publish, publish));
            for (var result : results) assertThat(result.get()).isEqualTo(200);
        } finally {
            pool.shutdownNow();
        }
        assertThat(publications(correction)).isEqualTo(2);
        assertThat(db.queryForObject("SELECT id FROM attempt.score_publication WHERE correction_id=? AND attempt_id=?",
                UUID.class, correction, retained.get("attempt_id"))).isEqualTo(retained.get("id"));
        var corrected = OfficialGradeAt.at(db, grades, a, java.time.Instant.now()).orElseThrow();
        assertThat(corrected.previousId()).isEqualTo(initial.id());
        assertThat(corrected.revision()).isEqualTo(initial.revision() + 1);
        assertThat(corrected.correctionPublicationId()).isEqualTo(corrected.id());
        assertThat(corrected.source()).isEqualTo(OfficialGradeSource.Kind.CORRECTION);
        assertThat(corrected.displayScore()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(OfficialGradeAt.at(db, grades, a, initial.effectiveAt())).contains(initial);
        assertThat(OfficialGradeAt.at(db, grades, a, corrected.effectiveAt())).contains(corrected);
        assertThat(grades.revision(initial.id())).contains(initial);
        assertThat(initial.items().getFirst().outcome()).isEqualTo(OfficialGradeSource.Outcome.WRONG);
        assertThat(corrected.items().getFirst().outcome()).isEqualTo(OfficialGradeSource.Outcome.CORRECT);
        assertThat(OfficialGradeAt.at(db, grades, untouched, corrected.effectiveAt()).orElseThrow().revision()).isOne();
        assertThat(score(a)).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(score(b)).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(score(untouched)).isZero();
        assertThat(db.queryForList("""
                SELECT (before_result->>'displayScore')::numeric FROM attempt.score_publication WHERE correction_id=?
                """, BigDecimal.class, correction)).allSatisfy(s -> assertThat(s).isZero());
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isOk());
        for (UUID id : List.of(a, b)) {
            var revisions = learnerHistory(learner, id);
            assertThat(revisions).hasSize(1);
            var revision = revisions.get(0);
            assertThat(revision.required("previousScore").decimalValue()).isZero();
            assertThat(revision.required("publishedScore").decimalValue()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(revision.required("publishedVersion").longValue()).isGreaterThan(revision.required("previousVersion").longValue());
            assertThat(UUID.fromString(revision.required("publicationId").asText())).isEqualTo(
                    db.queryForObject("SELECT id FROM attempt.score_publication WHERE correction_id=? AND attempt_id=?", UUID.class, correction, id));
            assertThat(learnerScore(learner, id)).isEqualByComparingTo(BigDecimal.ONE);
        }
        assertThat(learnerHistory(learner, untouched)).isEmpty();
        assertThat(learnerScore(learner, untouched)).isZero();
        revokeGradingManage(reviewer.id());
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isForbidden());
        assertThat(publications(correction)).isEqualTo(2);
    }

    @Test
    void rejectedScopeCannotBePublishedAndARevokedReviewerCannotDecide() throws Exception {
        Actor maker = actor("GRADING.MODIFY"), reviewer = actor("GRADING.MANAGE");
        Actor editor = actor("QUESTION.VIEW", "QUESTION.MODIFY");
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID attemptId = attempt(question, 1);
        editQuestion(editor, question, false);
        ready(editor, question);
        List<UUID> scope = List.of(attemptId);
        var create = Map.of("questionId", question, "issuedVersion", 1,
                "ruleVersion", 2, "evidenceId", UUID.randomUUID());
        var reject = Map.of("version", 1, "attemptIds", scope, "decision", "REJECT");
        UUID first = UUID.fromString(response(call(maker, "", create).andExpect(status().isOk())).required("id").asText());
        String path = "/" + first;
        call(maker, path + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        var stale = response(call(reviewer, path + "/approval", Map.of("version", 0, "attemptIds", scope,
                "decision", "REJECT")).andExpect(status().isConflict()));
        assertThat(stale.required("code").asText()).isEqualTo("CORRECTION_STATE_CHANGED");
        var denied = response(call(reviewer, path + "/approval", reject).andExpect(status().isOk()));
        assertThat(denied.required("state").asText()).isEqualTo("REJECTED");
        assertThat(denied.required("version").asLong()).isEqualTo(2);
        assertThat(db.queryForMap("SELECT reviewer_id, reviewer_realm FROM attempt.score_correction WHERE id=?", first))
                .containsEntry("reviewer_id", reviewer.id()).containsEntry("reviewer_realm", "APP");
        call(maker, path + "/publication", Map.of("version", 2)).andExpect(status().isConflict());
        assertThat(publications(first)).isZero();

        UUID second = UUID.fromString(response(call(maker, "", create).andExpect(status().isOk())).required("id").asText());
        call(maker, "/" + second + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        revokeGradingManage(reviewer.id());
        call(reviewer, "/" + second + "/approval", Map.of("version", 1, "attemptIds", scope, "decision", "APPROVE"))
                .andExpect(status().isForbidden());
        assertThat(db.queryForObject("SELECT state FROM attempt.score_correction WHERE id=?", String.class, second))
                .isEqualTo("IN_REVIEW");
        assertThat(publications(second)).isZero();
        assertThat(score(attemptId)).isZero();
    }

    @Test
    void gradingManagerApprovesWithoutDelegationAndBlocksSelfOrRevokedPublish() throws Exception {
        Actor maker = actor("GRADING.MODIFY");
        Actor reviewer = actor("GRADING.MANAGE");
        Actor anotherModifier = actor("GRADING.MODIFY");
        Actor editor = actor("QUESTION.VIEW", "QUESTION.MODIFY");
        Actor learner = actor();
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID a = scoredAttemptOf(question, 1, learner);
        editQuestion(editor, question, false);
        ready(editor, question);

        UUID caseId = UUID.fromString(response(call(maker, "", Map.of(
                "questionId", question, "issuedVersion", 1, "ruleVersion", 2, "evidenceId", UUID.randomUUID()))
                .andExpect(status().isOk())).required("id").asText());
        String entry = "/" + caseId;
        call(maker, entry + "/preview", Map.of("version", 0)).andExpect(status().isOk());

        mockMvc.perform(get(PATH + entry).header(HttpHeaders.AUTHORIZATION, "Bearer " + reviewer.token()))
                .andExpect(status().isOk());

        Map<String, Object> approval = Map.of("version", 1, "attemptIds", List.of(a), "decision", "APPROVE");
        call(maker, entry + "/approval", approval).andExpect(status().isForbidden());
        call(anotherModifier, entry + "/approval", approval).andExpect(status().isForbidden());
        call(reviewer, entry + "/approval", Map.of("version", 0, "attemptIds", List.of(a), "decision", "APPROVE"))
                .andExpect(status().isConflict());
        call(reviewer, entry + "/approval", Map.of("version", 1, "attemptIds", List.of(UUID.randomUUID()), "decision", "APPROVE"))
                .andExpect(status().isConflict());
        call(reviewer, entry + "/approval", approval).andExpect(status().isOk());
        call(reviewer, entry + "/publication", Map.of("version", 2)).andExpect(status().isForbidden());

        db.update("""
                DELETE FROM identity.role_permission
                WHERE role_id IN (SELECT role_id FROM identity.user_role WHERE user_id = ?)
                  AND permission_id = (SELECT id FROM identity.permission WHERE code = 'GRADING.MANAGE')
                """, reviewer.id());
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isForbidden());
        assertThat(publications(caseId)).isZero();

        Actor secondReviewer = actor("GRADING.MANAGE");
        UUID case2 = UUID.fromString(response(call(maker, "", Map.of(
                "questionId", question, "issuedVersion", 1, "ruleVersion", 2, "evidenceId", UUID.randomUUID()))
                .andExpect(status().isOk())).required("id").asText());
        call(maker, "/" + case2 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        call(secondReviewer, "/" + case2 + "/approval", approval).andExpect(status().isOk());
        String reviewerSession = db.queryForObject(
                "SELECT reviewer_session FROM attempt.score_correction WHERE id = ?", String.class, case2);
        sessionStore.deleteSession(reviewerSession);
        call(maker, "/" + case2 + "/publication", Map.of("version", 2)).andExpect(status().isForbidden());
        assertThat(publications(case2)).isZero();

        Actor platform = platformActor();
        UUID platformCase = UUID.fromString(response(call(platform, "", Map.of(
                "questionId", question, "issuedVersion", 1, "ruleVersion", 2, "evidenceId", UUID.randomUUID()))
                .andExpect(status().isOk())).required("id").asText());
        call(platform, "/" + platformCase + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        call(platform, "/" + platformCase + "/approval", approval).andExpect(status().isForbidden());

        UUID case3 = UUID.fromString(response(call(maker, "", Map.of(
                "questionId", question, "issuedVersion", 1, "ruleVersion", 2, "evidenceId", UUID.randomUUID()))
                .andExpect(status().isOk())).required("id").asText());
        call(maker, "/" + case3 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        call(platform, "/" + case3 + "/approval", approval).andExpect(status().isOk());
        call(maker, "/" + case3 + "/publication", Map.of("version", 2)).andExpect(status().isOk());
        assertThat(publications(case3)).isOne();
    }

    @Test
    void revocationDuringLockWaitBlocksDecideAndPublishOne() throws Exception {
        Actor maker = actor("GRADING.MODIFY");
        Actor reviewer1 = actor("GRADING.MANAGE");
        Actor reviewer2 = actor("GRADING.MANAGE");
        Actor reviewer3 = actor("GRADING.MANAGE");
        Actor maker2 = actor("GRADING.MODIFY");
        Actor reviewer4 = actor("GRADING.MANAGE");
        Actor editor = actor("QUESTION.VIEW", "QUESTION.MODIFY");
        Actor learner = actor();
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID attemptId = scoredAttemptOf(question, 1, learner);
        editQuestion(editor, question, false);
        ready(editor, question);

        Map<String, Object> createBody = Map.of(
                "questionId", question, "issuedVersion", 1, "ruleVersion", 2, "evidenceId", UUID.randomUUID());
        Map<String, Object> approveBody = Map.of("version", 1, "attemptIds", List.of(attemptId), "decision", "APPROVE");
        Map<String, Object> rejectBody = Map.of("version", 1, "attemptIds", List.of(attemptId), "decision", "REJECT");

        UUID case1 = UUID.fromString(response(call(maker, "", createBody).andExpect(status().isOk()))
                .required("id").asText());
        call(maker, "/" + case1 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        int decideApproveStatus = runWhileRowLocked(
                "SELECT id FROM attempt.attempt WHERE id = ? FOR UPDATE",
                attemptId,
                () -> call(reviewer1, "/" + case1 + "/approval", approveBody).andReturn().getResponse().getStatus(),
                () -> revokeGradingManage(reviewer1.id()));
        assertThat(decideApproveStatus).isEqualTo(403);
        assertThat(db.queryForObject("SELECT state FROM attempt.score_correction WHERE id = ?", String.class, case1))
                .isEqualTo("IN_REVIEW");

        UUID case2 = UUID.fromString(response(call(maker, "", createBody).andExpect(status().isOk()))
                .required("id").asText());
        call(maker, "/" + case2 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        String reviewer2Sid = sessionIdOf(reviewer2);
        int decideRejectStatus = runWhileRowLocked(
                "SELECT id FROM attempt.score_correction WHERE id = ? FOR UPDATE",
                case2,
                () -> call(reviewer2, "/" + case2 + "/approval", rejectBody).andReturn().getResponse().getStatus(),
                () -> sessionStore.deleteSession(reviewer2Sid));
        assertThat(decideRejectStatus).isEqualTo(403);
        assertThat(db.queryForObject("SELECT state FROM attempt.score_correction WHERE id = ?", String.class, case2))
                .isEqualTo("IN_REVIEW");

        UUID case3 = UUID.fromString(response(call(maker, "", createBody).andExpect(status().isOk()))
                .required("id").asText());
        call(maker, "/" + case3 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        call(reviewer3, "/" + case3 + "/approval", approveBody).andExpect(status().isOk());
        String reviewer3Sid = sessionIdOf(reviewer3);
        int publishReviewerRevokedStatus = runWhileRowLocked(
                "SELECT id FROM attempt.attempt WHERE id = ? FOR UPDATE",
                attemptId,
                () -> call(maker, "/" + case3 + "/publication", Map.of("version", 2))
                        .andReturn().getResponse().getStatus(),
                () -> sessionStore.deleteSession(reviewer3Sid));
        assertThat(publishReviewerRevokedStatus).isEqualTo(403);
        assertThat(publications(case3)).isZero();
        assertThat(score(attemptId)).isZero();

        UUID case4 = UUID.fromString(response(call(maker2, "", createBody).andExpect(status().isOk()))
                .required("id").asText());
        call(maker2, "/" + case4 + "/preview", Map.of("version", 0)).andExpect(status().isOk());
        call(reviewer4, "/" + case4 + "/approval", approveBody).andExpect(status().isOk());
        int publishMakerRevokedStatus = runWhileRowLocked(
                "SELECT id FROM attempt.attempt WHERE id = ? FOR UPDATE",
                attemptId,
                () -> call(maker2, "/" + case4 + "/publication", Map.of("version", 2))
                        .andReturn().getResponse().getStatus(),
                () -> revokePermission(maker2.id(), "GRADING.MODIFY"));
        assertThat(publishMakerRevokedStatus).isEqualTo(403);
        assertThat(publications(case4)).isZero();
        assertThat(score(attemptId)).isZero();
    }

    private int runWhileRowLocked(String lockSql, UUID rowId, Callable<Integer> action, Runnable onBlocked)
            throws Exception {
        var pool = Executors.newSingleThreadExecutor();
        try (Connection gate = db.getDataSource().getConnection()) {
            gate.setAutoCommit(false);
            int blockerPid;
            try (var pidStmt = gate.prepareStatement("SELECT pg_backend_pid()");
                    var rs = pidStmt.executeQuery()) {
                rs.next();
                blockerPid = rs.getInt(1);
            }
            try (var lockStmt = gate.prepareStatement(lockSql)) {
                lockStmt.setObject(1, rowId);
                lockStmt.executeQuery().close();
            }
            Future<Integer> pending = pool.submit(action);
            try {
                boolean blocked = false;
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (System.nanoTime() < deadline) {
                    if (pending.isDone()) break;
                    Boolean waiting = db.queryForObject(
                            "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class, blockerPid);
                    if (Boolean.TRUE.equals(waiting)) {
                        blocked = true;
                        break;
                    }
                    Thread.sleep(25);
                }
                assertThat(blocked).as("request should block on row lock before revocation").isTrue();
                onBlocked.run();
            } finally {
                gate.rollback();
            }
            return pending.get(15, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private String sessionIdOf(Actor actor) throws Exception {
        return com.nimbusds.jwt.JWTParser.parse(actor.token()).getJWTClaimsSet().getStringClaim("sid");
    }

    private void revokePermission(UUID userId, String code) {
        db.update("""
                DELETE FROM identity.role_permission
                WHERE role_id IN (SELECT role_id FROM identity.user_role WHERE user_id = ?)
                  AND permission_id = (SELECT id FROM identity.permission WHERE code = ?)
                """, userId, code);
    }

    private Actor platformActor() throws Exception {
        var login = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("identifier", "platform", "password", TEST_PLATFORM_PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse();
        String token = login.getCookie(vn.unicom.thi360.shared.security.AuthCookieService.ACCESS_TOKEN_COOKIE).getValue();
        UUID id = UUID.fromString(com.nimbusds.jwt.JWTParser.parse(token).getJWTClaimsSet().getSubject());
        return new Actor(id, token, "platform");
    }

    @Autowired vn.unicom.thi360.shared.security.SessionStore sessionStore;

    private JsonNode learnerHistory(Actor learner, UUID attempt) throws Exception {
        var rows = response(mockMvc.perform(get("/api/v1/me/attempts/{id}/result/revisions", attempt)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + learner.token())).andExpect(status().isOk()));
        assertThat(rows.isArray()).isTrue();
        return rows;
    }

    private BigDecimal learnerScore(Actor learner, UUID attempt) throws Exception {
        var current = response(mockMvc.perform(get("/api/v1/me/attempts/{id}/result", attempt)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + learner.token())).andExpect(status().isOk()));
        assertThat(current.required("reviewAvailable").asBoolean()).isTrue();
        return current.required("displayScore").decimalValue();
    }

    private void revokeGradingManage(UUID userId) {
        db.update("""
                DELETE FROM identity.role_permission
                WHERE role_id IN (SELECT role_id FROM identity.user_role WHERE user_id = ?)
                  AND permission_id = (SELECT id FROM identity.permission WHERE code = 'GRADING.MANAGE')
                """, userId);
    }

    private ResultActions call(Actor actor, String route, Object body) throws Exception {
        return mockMvc.perform(post(PATH + route).header(HttpHeaders.AUTHORIZATION, "Bearer " + actor.token())
                .header(HttpHeaders.ORIGIN, security.adminOrigins().getFirst())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

}
