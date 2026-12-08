package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import vn.unicom.thi360.attempt.api.SubmitAttemptRequest;
import vn.unicom.thi360.attempt.application.AttemptGradingService;
import vn.unicom.thi360.support.aireference.PublishedAiFeedback;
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
        assertThat(context.getBeansOfType(PublishedAiFeedback.class)).isEmpty();
        assertThat(attempts.suggestions(learner, 10)).contains(id);
        assertThat(attempts.visibleTo(other, id)).isFalse();
        assertThat(results.suggestions(learner, 10)).isEmpty();
        var session = claimSession(learner, id);
        assertThat(performSubmit(learner, id, UUID.randomUUID().toString(), session, new SubmitAttemptRequest(List.of()))
                .getResponse().getStatus()).isEqualTo(200);
        grading.gradeFinishedAttempt(id);
        var revision = results.suggestions(learner, 1).getFirst();
        assertThat(revision).isNotEqualTo(id);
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
}
