package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;

/** Commerce's own integration suite exercises the actual adjustment and reserve under the same lock. */
class TicketOutageAssessmentIT extends SupportHttpFixture {
    @MockitoBean OutageEntitlementAdjustments adjustments;

    @Test void retryReturnsTheRecordedTransitionForTheLinkedIncident() throws Exception {
        var ticket = create(login(false, ANDROID), ANDROID);
        var learner = account.getId();
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var operator = login(true, null);
        String path = "/api/v1/admin/support/tickets/" + ticket;
        var incident = UUID.fromString(ok(send(operator, null, "/api/v1/admin/support/incidents",
                Map.of("queueId", QUEUE, "title", "Outage fixture"))).required("incidentId").asText());
        var grant = UUID.randomUUID();
        String assess = path + "/incidents/" + incident + "/grants/" + grant + "/outage-assessment";
        send(operator, null, assess, Map.of("expectedVersion", 0)).andExpect(status().isNotFound());
        ok(send(operator, null, path + "/incident-links", Map.of("incidentId", incident,
                "action", "LINK", "reason", "Platform incident", "expectedVersion", 0)));
        var deadline = Instant.parse("2026-12-10T10:00:00Z");
        var extended = deadline.plusSeconds(48 * 3600);
        when(adjustments.adjust(learner, grant, incident)).thenReturn(new OutageEntitlementAdjustments.Result(
                OutageEntitlementAdjustments.Status.APPLIED, "PLATFORM_OUTAGE", deadline, extended,
                grant, QUEUE, deadline.minusSeconds(49 * 3600), deadline.minusSeconds(3600)));
        var first = ok(send(operator, null, assess, Map.of("expectedVersion", 1)));
        assertThat(first.required("ticketVersion").asLong()).isEqualTo(2);
        assertThat(Instant.parse(first.at("/decision/effectiveDeadline").asText())).isEqualTo(extended);
        assertThat(ok(send(operator, null, assess, Map.of("expectedVersion", 1)))).isEqualTo(first);
        verify(adjustments).adjust(learner, grant, incident);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support.ticket_outage_assessment WHERE ticket_id=?",
                Integer.class, ticket)).isOne();
    }
}
