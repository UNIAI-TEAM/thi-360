package vn.unicom.thi360.attempt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import vn.unicom.thi360.attempt.domain.Attempt;
import vn.unicom.thi360.attempt.domain.AttemptState;
import vn.unicom.thi360.identity.spi.Permissions;

class VerifiedFaultCompensationIT extends AbstractAttemptDsIT {
    @Test
    void openAttemptWithFaultFlagCannotMintCompensation() throws Exception {
        Attempt attempt = openAttempt("fault-open-flag");
        jdbc.update("UPDATE attempt.attempt SET fault_flag='SYSTEM_FAULT' WHERE id=?", attempt.getId());
        var result = mockMvc.perform(post("/api/v1/admin/attempts/{id}/compensate", attempt.getId())
                .with(asUser(createManager("fault-flag-manager"), "ops", Permissions.ATTEMPT_COMPENSATE))
                .header("Idempotency-Key", UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Fixture incident\"}")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM commerce.entitlement_grant WHERE compensation_attempt_id=?",
                Integer.class, attempt.getId())).isZero();
        assertThat(attemptRepository.findById(attempt.getId()).orElseThrow().getState()).isEqualTo(AttemptState.IN_PROGRESS);
    }

    @Test
    void operatorReasonAloneCannotCloseWorkingAttempt() throws Exception {
        Attempt attempt = openAttempt("fault-claim-only");
        var result = mockMvc.perform(post("/api/v1/admin/attempts/{id}/fault", attempt.getId())
                .with(asUser(createManager("fault-claim-manager"), "ops", Permissions.ATTEMPT_COMPENSATE))
                .contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"Fixture device disconnected\"}")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        Attempt unchanged = attemptRepository.findById(attempt.getId()).orElseThrow();
        assertThat(unchanged.getState()).isEqualTo(AttemptState.IN_PROGRESS);
        assertThat(unchanged.getFaultFlag()).isNull();
        assertThat(unchanged.getFinishedAt()).isNull();
        assertThat(countEntitlementUsage(attempt.getId(), "RESERVED")).isOne();
    }

    private Attempt openAttempt(String label) throws Exception {
        UUID learner = createStudent(label);
        var grant = grant(learner, "DS-HSA-PART-MATH-MINI", 1, List.of());
        return startAndAwaitOpen(learner, UUID.randomUUID().toString(), grant.entitlementId(), null);
    }
}
