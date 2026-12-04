package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.SecurityProperties;

@TestPropertySource(properties = "thi360.attempt.score-corrections.enabled=true")
class PublishedScoreCorrectionIT extends AbstractKeycloakIntegrationTest {
    private static final String PATH = "/api/v1/admin/grading/corrections";
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired KeycloakIdentityClient identities;
    @Autowired SecurityProperties security;
    @MockitoSpyBean AttemptGradingService grading;
    @Autowired OfficialGradeSource grades;

    @Test
    void independentApprovalPublishesOnlyIssuedVersionAndReplayRetainsOriginals() throws Exception {
        Actor maker = actor("GRADING.MODIFY");
        Actor reviewer = actor("GRADING.MODIFY");
        Actor editor = actor("QUESTION.MODIFY", "QUESTION.VIEW");
        UUID question = createQuestion(editor);
        ready(editor, question);
        UUID a = attempt(question, 1), b = attempt(question, 1);
        editQuestion(editor, question, false);
        var initial = grades.at(a, java.time.Instant.now()).orElseThrow();
        assertThat(initial.initialIssuance()).isTrue();
        assertThat(initial.previousId()).isNull();
        assertThat(initial.displayScore()).isZero();
        assertThat(initial.scaleMax()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(grades.at(a, initial.effectiveAt().minusNanos(1000))).isEmpty();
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
        UUID untouched = attempt(question, 2);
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
        call(reviewer, entry + "/approval", approval).andExpect(status().isForbidden());
        UUID mandate = delegate(reviewer, maker, correction, question, ids);
        call(reviewer, entry + "/approval", Map.of("version", 1, "attemptIds", List.of(a), "decision", "APPROVE"))
                .andExpect(status().isConflict());
        call(reviewer, entry + "/approval", approval).andExpect(status().isOk());
        assertThat(score(a)).isZero();
        assertThat(score(b)).isZero();
        assertThat(publications(correction)).isZero();

        AtomicInteger writes = new AtomicInteger();
        doAnswer(invocation -> {
            if (writes.incrementAndGet() == 2) throw new IllegalStateException("Disposable fixture: interrupted publication");
            return invocation.callRealMethod();
        }).when(grading).publishCorrection(any(), any(), any());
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
        var corrected = grades.at(a, java.time.Instant.now()).orElseThrow();
        assertThat(corrected.previousId()).isEqualTo(initial.id());
        assertThat(corrected.revision()).isEqualTo(initial.revision() + 1);
        assertThat(corrected.correctionPublicationId()).isEqualTo(corrected.id());
        assertThat(corrected.source()).isEqualTo(OfficialGradeSource.Kind.CORRECTION);
        assertThat(corrected.displayScore()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(grades.at(a, initial.effectiveAt())).contains(initial);
        assertThat(grades.at(a, corrected.effectiveAt())).contains(corrected);
        assertThat(grades.revision(initial.id())).contains(initial);
        assertThat(initial.items().getFirst().outcome()).isEqualTo(OfficialGradeSource.Outcome.WRONG);
        assertThat(corrected.items().getFirst().outcome()).isEqualTo(OfficialGradeSource.Outcome.CORRECT);
        assertThat(grades.at(untouched, corrected.effectiveAt()).orElseThrow().revision()).isOne();
        assertThat(score(a)).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(score(b)).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(score(untouched)).isZero();
        assertThat(db.queryForList("""
                SELECT (before_result->>'displayScore')::numeric FROM attempt.score_publication WHERE correction_id=?
                """, BigDecimal.class, correction)).allSatisfy(s -> assertThat(s).isZero());
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isOk());
        db.update("""
                UPDATE identity.ops_delegation SET revoked_at=clock_timestamp(), version=2, revoker_id=?,
                  revoker_realm='MASTER', revocation_basis_id=? WHERE id=?
                """, UUID.randomUUID(), UUID.randomUUID(), mandate);
        call(maker, entry + "/publication", Map.of("version", 2)).andExpect(status().isForbidden());
        assertThat(publications(correction)).isEqualTo(2);
    }

    private ResultActions call(Actor actor, String route, Object body) throws Exception {
        return mockMvc.perform(post(PATH + route).header(HttpHeaders.AUTHORIZATION, "Bearer " + actor.token())
                .header(HttpHeaders.ORIGIN, security.adminOrigins().getFirst())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    private JsonNode response(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    private record Actor(UUID id, String token) {}

    private Actor actor(String... permissions) throws Exception {
        String username = "ex." + UUID.randomUUID();
        UUID id = identities.createUser(new KeycloakIdentityClient.CreateUserCommand(
                username, null, "Exam", "Fixture", "Valid@1234", true, false, true));
        db.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?,?,?,?,'Exam Fixture',1,2)
                """, id, username, username, username);
        UUID role = UUID.randomUUID();
        db.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role, username, username, username);
        db.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", id, role);
        for (String permission : permissions) {
            assertThat(db.update("""
                    INSERT INTO identity.role_permission(role_id,permission_id) SELECT ?,id FROM identity.permission
                    WHERE code=?
                    """, role, permission)).isOne();
        }
        var login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("identifier", username, "password", "Valid@1234"))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Actor(id, login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue());
    }

    private UUID delegate(Actor reviewer, Actor maker, UUID correction, UUID question, List<UUID> attempts) {
        UUID id = UUID.randomUUID();
        db.update("""
                INSERT INTO identity.ops_delegation(id,owner_realm,owner_id,action,case_id,source_id,source_revision,
                   item_ids,maker_realm,maker_id,valid_from,valid_until,grantor_realm,grantor_id,basis_id)
                VALUES (?,'APP',?,'APPROVE_SCORE_CORRECTION',?,?,1,?,'APP',?,clock_timestamp()-interval '1 minute',
                   clock_timestamp()+interval '1 hour','MASTER',?,?)
                """, id, reviewer.id(), correction, question, new org.springframework.jdbc.support.SqlArrayValue("uuid",
                        attempts.toArray()), maker.id(), UUID.randomUUID(), UUID.randomUUID());
        return id;
    }

    private static final String QUESTIONS = "/api/v1/admin/questions";

    private UUID createQuestion(Actor editor) throws Exception {
        var result = questionCommand(editor, post(QUESTIONS).header("Idempotency-Key", UUID.randomUUID().toString()),
                questionBody(true)).andExpect(status().isCreated());
        return UUID.fromString(response(result).at("/summary/id").asText());
    }

    private void editQuestion(Actor editor, UUID id, boolean firstCorrect) throws Exception {
        var body = new java.util.HashMap<>(questionBody(firstCorrect));
        body.put("expectedRevision", questionRevision(id));
        questionCommand(editor, put(QUESTIONS + "/{id}", id), body).andExpect(status().isOk());
    }

    private void ready(Actor editor, UUID id) throws Exception {
        questionCommand(editor, post(QUESTIONS + "/{id}/ready", id), Map.of("expectedRevision", questionRevision(id)))
                .andExpect(status().isOk());
    }

    private ResultActions questionCommand(Actor editor, MockHttpServletRequestBuilder method, Object body) throws Exception {
        return mockMvc.perform(method.header(HttpHeaders.AUTHORIZATION, "Bearer " + editor.token())
                .header(HttpHeaders.ORIGIN, security.adminOrigins().getFirst())
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }

    private long questionRevision(UUID id) {
        return db.queryForObject("SELECT revision FROM questionbank.question WHERE id=?", Long.class, id);
    }

    private String publishedSnapshot(UUID id, int version) {
        return db.queryForObject("SELECT snapshot::text FROM questionbank.question_version WHERE question_id=? AND version_no=? AND ready_at IS NOT NULL",
                String.class, id, version);
    }

    private Map<String,Object> questionBody(boolean firstCorrect) {
        return Map.of("type","SINGLE_CHOICE","subjectCode","TOAN","gradeCode","G10","difficultyCode","NB",
                "taskTypeCode","SINGLE","points",1,"content","<p>Correction fixture</p>",
                "body", Map.of("type","SINGLE_CHOICE","options",List.of(
                    Map.of("id","a","content","<p>A</p>","correct",firstCorrect),
                    Map.of("id","b","content","<p>B</p>","correct",!firstCorrect))));
    }

    private UUID attempt(UUID question, int version) {
        UUID id = UUID.randomUUID(), part = UUID.randomUUID();
        db.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,exam_name,
                 exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,started_at,finished_at,
                 result_view,practice_scoring,max_score,raw_score,display_score,result,graded_at)
                VALUES (?,?,?,1,?,?,'Exam fixture','HSA','PART','SHARED','SEQUENTIAL',1,?,'GRADING',now(),now(),
                 'SCORE','RAW',1,null,null,null,null)
                """, id, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        db.update("""
                INSERT INTO attempt.attempt_part(id,attempt_id,part_code,part_name,ord,max_points,question_count_required,state,seed)
                VALUES (?,?,'P','P',0,1,1,'CLOSED',1)
                """, part, id);
        db.update("""
                INSERT INTO attempt.attempt_item(id,attempt_id,part_id,section_id,block_id,ord,unit_count,question_id,
                 question_version_no,question_type,points_max,answer,earned_points,outcome)
                VALUES (?,?,?,'s','b',0,1,?,?,'SINGLE_CHOICE',1,?::jsonb,null,null)
                """, UUID.randomUUID(), id, part, question, version,
                "{\"type\":\"SINGLE_CHOICE\",\"optionId\":\"" + (version == 1 ? "b" : "a") + "\"}");
        grading.gradeFinishedAttempt(id);
        return id;
    }

    private BigDecimal score(UUID attemptId) {
        return db.queryForObject("SELECT display_score FROM attempt.attempt WHERE id=?", BigDecimal.class, attemptId);
    }

    private int publications(UUID correction) {
        return db.queryForObject("SELECT count(*) FROM attempt.score_publication WHERE correction_id=?",
                Integer.class, correction);
    }
}
