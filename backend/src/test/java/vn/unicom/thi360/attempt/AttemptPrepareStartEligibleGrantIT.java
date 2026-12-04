package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.commerce.spi.EntitlementPort;

class AttemptPrepareStartEligibleGrantIT extends AbstractAttemptDsIT {
    private static final String EXAM = "DS-SPT-INFORMATICS-MINI";
    @Autowired EntitlementPort port;

    @Test
    void prepareAndStartSkipCompensationWhoseOriginalSourceWasRevoked() throws Exception {
        UUID learner = createStudent("eligible-source");
        var first = grant(learner, EXAM, 1, List.of("CS"));
        UUID original = UUID.randomUUID();
        port.reserve(learner, first.entitlementId(), original);
        port.confirmUse(original);
        var replacement = port.compensate(original, UUID.randomUUID(), "system fault");
        grantService.revokeUnused(first.grantId());
        var second = grant(learner, EXAM, 1, List.of("ICT"));

        var card = mockMvc.perform(get("/api/v1/me/exams").with(AttemptTestFixtures.asExamUser(learner, "learner")))
                .andReturn();
        assertThat(card.getResponse().getStatus()).isEqualTo(200);
        JsonNode prep = prepared(learner, second.entitlementId());
        assertThat(prep.at("/preChoice/options")).hasSize(1);
        String option = prep.at("/preChoice/options/0/code").asText();
        assertThat(option).as("derived from the first still-valid source").isEqualTo("ICT");
        assertThat(json(card).at("/items/0/attemptsLeft").intValue()).isOne();
        assertThat(usageCount(second.entitlementId())).isOne();
        assertThat(attemptCount(learner)).isZero();

        String key = UUID.randomUUID().toString();
        MvcResult start = start(learner, second.entitlementId(), prep, key);
        assertThat(start.getResponse().getStatus()).isEqualTo(202);
        UUID id = UUID.fromString(json(start).path("attemptId").asText());
        assertThat(awaitTerminalStartState(id, AttemptState.IN_PROGRESS).getGrantId()).isEqualTo(second.grantId());
        assertThat(json(start(learner, second.entitlementId(), prep, key)).path("attemptId").asText()).isEqualTo(id.toString());
        assertThat(usageCount(second.entitlementId())).isEqualTo(2);
        assertThat(countEntitlementUsageForGrant(replacement.grantId(), "RESERVED")).isZero();
        assertThat(attemptCount(learner)).isOne();
    }

    @Test
    void changedGrantWithIdenticalOptionsRequiresFreshPreparation() throws Exception {
        UUID learner = createStudent("stale-grant");
        var first = grant(learner, EXAM, 1, List.of("CS"));
        var second = grant(learner, EXAM, 1, List.of("CS"));
        JsonNode prep = prepared(learner, first.entitlementId());
        grantService.revokeUnused(first.grantId());
        MvcResult stale = start(learner, second.entitlementId(), prep, UUID.randomUUID().toString());
        assertThat(stale.getResponse().getStatus()).isEqualTo(409);
        assertThat(usageCount(second.entitlementId())).isZero();
        assertThat(attemptCount(learner)).isZero();
        JsonNode fresh = prepared(learner, second.entitlementId());
        MvcResult accepted = start(learner, second.entitlementId(), fresh, UUID.randomUUID().toString());
        assertThat(accepted.getResponse().getStatus()).isEqualTo(202);
        UUID id = UUID.fromString(json(accepted).path("attemptId").asText());
        assertThat(awaitTerminalStartState(id, AttemptState.IN_PROGRESS).getGrantId()).isEqualTo(second.grantId());
    }

    private JsonNode prepared(UUID user, UUID entitlement) throws Exception {
        var result = performPrepare(user, entitlement);
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return json(result);
    }

    private MvcResult start(UUID user, UUID entitlement, JsonNode prep, String key) throws Exception {
        var payload = objectMapper.createObjectNode().put("entitlementId", entitlement.toString());
        payload.set("preChoice", objectMapper.valueToTree(Map.of("optionCode", prep.at("/preChoice/options/0/code").textValue())));
        if (prep.hasNonNull("preparationToken")) {
            payload.set("preparationToken", prep.get("preparationToken"));
        }
        return mockMvc.perform(post("/api/v1/me/attempts").with(AttemptTestFixtures.asExamUser(user, "learner"))
                .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsBytes(payload))).andReturn();
    }

    private int usageCount(UUID entitlement) {
        return jdbc.queryForObject("""
                SELECT count(*) FROM commerce.entitlement_usage u JOIN commerce.entitlement_grant g ON g.id = u.grant_id
                WHERE g.entitlement_id = ?
                """, Integer.class, entitlement);
    }

    private int attemptCount(UUID user) {
        return jdbc.queryForObject("SELECT count(*) FROM attempt.attempt WHERE user_id = ?", Integer.class, user);
    }
}
