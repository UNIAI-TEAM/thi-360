package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.commerce.entitlement.application.EntitlementGrantService;
import vn.unicom.thi360.commerce.spi.EntitlementPort;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.SecurityProperties;

abstract class ScoreCorrectionFixture extends AbstractKeycloakIntegrationTest {
    static final String PASSWORD = UUID.randomUUID() + "aA1!";
    @Autowired JdbcTemplate db;
    @Autowired ObjectMapper json;
    @Autowired KeycloakIdentityClient identities;
    @Autowired SecurityProperties security;
    @Autowired AttemptGradingService grading;
    @Autowired EntitlementPort entitlements;
    @Autowired EntitlementGrantService grants;

    JsonNode response(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsByteArray());
    }

    record Actor(UUID id, String token, String name) {}

    Actor actor(String... permissions) throws Exception {
        var account = ExamRealmAccount.create(db, identities, PASSWORD, permissions);
        return login(account, PASSWORD);
    }

    Actor login(ExamRealmAccount account, String password) throws Exception {
        String username = account.name();
        UUID id = account.id();
        var login = mockMvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(Map.of("identifier", username, "password", password))))
                .andExpect(status().isOk()).andReturn().getResponse();
        return new Actor(id, login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue(), username);
    }

    private static final String QUESTIONS = "/api/v1/admin/questions";

    UUID createQuestion(Actor editor) throws Exception {
        var result = questionCommand(editor, post(QUESTIONS).header("Idempotency-Key", UUID.randomUUID().toString()),
                questionBody(true)).andExpect(status().isCreated());
        return UUID.fromString(response(result).at("/summary/id").asText());
    }

    void editQuestion(Actor editor, UUID id, boolean firstCorrect) throws Exception {
        var body = new java.util.HashMap<>(questionBody(firstCorrect));
        body.put("expectedRevision", questionRevision(id));
        questionCommand(editor, put(QUESTIONS + "/{id}", id), body).andExpect(status().isOk());
    }

    void ready(Actor editor, UUID id) throws Exception {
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

    String publishedSnapshot(UUID id, int version) {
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

    UUID attempt(UUID question, int version) {
        return attempt(question, version, UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
    }

    UUID scoredAttemptOf(UUID question, int version, Actor learner) {
        UUID exam = UUID.randomUUID(), id = UUID.randomUUID();
        AttemptTestFixtures.bindJdbc(db);
        var grant = AttemptTestFixtures.grantExam(grants, learner.id(), exam, 1, List.of(), "SCORE", 1);
        assertThat(entitlements.reserve(learner.id(), grant.entitlementId(), id).grantId()).isEqualTo(grant.grantId());
        entitlements.confirmUse(id);
        return attempt(question, version, learner.id(), exam, grant.entitlementId(), grant.grantId(), id);
    }

    private UUID attempt(UUID question, int version, UUID learner, UUID exam, UUID entitlement, UUID grant, UUID id) {
        UUID part = UUID.randomUUID();
        db.update("""
                INSERT INTO attempt.attempt(id,user_id,exam_id,exam_version_no,entitlement_id,grant_id,exam_name,
                 exam_kind_code,scope,timing,navigation_mode,seed,generation_token,state,started_at,finished_at,
                 result_view,practice_scoring,max_score,raw_score,display_score,result,graded_at)
                VALUES (?,?,?,1,?,?,'Exam fixture','HSA','PART','SHARED','SEQUENTIAL',1,?,'GRADING',now(),now(),
                 'SCORE','RAW',1,null,null,null,null)
                """, id, learner, exam, entitlement, grant, UUID.randomUUID());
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

    BigDecimal score(UUID attemptId) {
        return db.queryForObject("SELECT display_score FROM attempt.attempt WHERE id=?", BigDecimal.class, attemptId);
    }

    int publications(UUID correction) {
        return db.queryForObject("SELECT count(*) FROM attempt.score_publication WHERE correction_id=?",
                Integer.class, correction);
    }
}
