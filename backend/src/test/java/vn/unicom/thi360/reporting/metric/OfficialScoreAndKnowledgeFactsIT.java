package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.Duration;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.attempt.api.*;
import vn.unicom.thi360.attempt.domain.AnswerValue;
import vn.unicom.thi360.attempt.regrade.RegradeTestSupport;
import vn.unicom.thi360.attempt.spi.OfficialGradeSource;
import vn.unicom.thi360.identity.spi.Permissions;
import vn.unicom.thi360.questionbank.spi.QuestionType;
import vn.unicom.thi360.shared.outbox.OutboxRelay;

/** Drives issuance, submission and two essay decisions through EXAM; METRIC reads them only through the published SPI. */
class OfficialScoreAndKnowledgeFactsIT extends AbstractAttemptDsIT {
    @Autowired OfficialGradeSource source;
    @Autowired OutboxRelay relay;

    @Test
    void savedZeroAndIssuedObservationsSurviveReopeningAndSecondOfficialDecision() throws Exception {
        UUID learner = createStudent("metric-grade"), first = createManager("metric-first"), second = createManager("metric-second");
        var grant = grant(learner,"DS-BCA-FULL-MINI",2,List.of());
        UUID id = startAndAwaitOpen(learner,UUID.randomUUID().toString(),grant.entitlementId(),null).getId();
        var session = claimSession(learner,id);
        var parts = attemptPartRepository.findByAttemptIdOrderByOrdAsc(id);
        var essay = attemptItemRepository.findByAttemptIdOrderByPartIdAscOrdAsc(id).stream()
                .filter(i -> i.getQuestionType() == QuestionType.ESSAY).findFirst().orElseThrow();
        var response = new FinalAnswerChange(essay.getId(),1L,new AnswerValue.Essay("<p>Metric fixture</p>",null));
        for (var part : parts) {
            if (part.equals(parts.getLast())) {
                confirmChoiceAndAwaitOpen(learner, id, part.getId(), session, "CA2");
            }
            var changes = part.getId().equals(essay.getPartId()) ? List.of(response) : List.<FinalAnswerChange>of();
            var sent = part.equals(parts.getLast())
                    ? performSubmit(learner,id,UUID.randomUUID().toString(),session,new SubmitAttemptRequest(changes))
                    : performFinishPart(learner,id,part.getId(),session,new FinishPartRequest(changes));
            assertThat(sent.getResponse().getStatus()).isEqualTo(200);
        }
        while (relay.relayBatch(500) > 0) { /* Drain the private fixture's committed events. */ }
        assertThat(latest(id,mutableClock.instant())).isEmpty();
        command(first,essay.getId(),"claim",null);
        command(first,essay.getId(),"finalize",new FinalizeEssayRequest(null,null,BigDecimal.ZERO,"First"));
        var atFirst = mutableClock.instant();
        var m1 = latest(id,atFirst).orElseThrow();
        assertThat(m1.displayScore().signum()).isZero();
        assertThat(m1.items()).isNotEmpty().allSatisfy(item ->
                assertThat(item.knowledge()).isInstanceOf(OfficialGradeSource.Knowledge.Observed.class));
        assertThat(source.revision(m1.id())).contains(m1);

        mutableClock.advance(Duration.ofMinutes(2));
        RegradeTestSupport.approveStaffRegrade(
                mockMvc,
                objectMapper,
                jdbc,
                first,
                second,
                second,
                id,
                essay.getId(),
                "Fixture second decision",
                (uid, perm) -> asUser(uid, "grader", perm));
        assertThat(latest(id,mutableClock.instant())).contains(m1);
        mutableClock.advance(Duration.ofMinutes(1));
        var changed = command(second,essay.getId(),"finalize",new FinalizeEssayRequest(null,null,new BigDecimal("12.00"),"Second"));
        var expectedScore = new BigDecimal(changed.required("displayScore").asText()).stripTrailingZeros();
        assertThat(expectedScore).isPositive();
        var m2 = latest(id,mutableClock.instant()).orElseThrow();
        assertThat(m2.id()).isNotEqualTo(m1.id());
        assertThat(m2.displayScore().stripTrailingZeros()).isEqualTo(expectedScore);
        assertThat(latest(id,atFirst)).contains(m1);
        assertThat(source.revision(m1.id())).contains(m1);
    }

    /** The official decision in force at a cutoff, read back through the published SPI by its identity. */
    private Optional<OfficialGradeSource.Revision> latest(UUID attempt, Instant cutoff) {
        return jdbc.query("""
                SELECT id FROM attempt.official_grade_revision WHERE attempt_id = ? AND effective_at <= ?
                ORDER BY effective_at DESC, revision_no DESC LIMIT 1
                """, (rs, n) -> rs.getObject(1, UUID.class), attempt, Timestamp.from(cutoff))
                .stream().findFirst().flatMap(source::revision);
    }

    private JsonNode command(UUID grader, UUID item, String action, Object body) throws Exception {
        var req = post("/api/v1/admin/grading/items/{id}/{action}",item,action)
                .with(asUser(grader,"grader",Permissions.GRADING_MODIFY));
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsBytes(body));
        return json(mockMvc.perform(req).andExpect(status().isOk()).andReturn());
    }
}
