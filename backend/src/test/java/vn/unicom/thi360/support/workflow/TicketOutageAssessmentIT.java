package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementAdjustments;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.DeadlineKind;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.GrantOption;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.IncidentWindow;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.Snapshot;
import vn.unicom.thi360.support.workflow.spi.OutageEntitlementGrantReader.SourceKind;

/** Commerce's own integration suite exercises the actual adjustment and reserve under the same lock. */
class TicketOutageAssessmentIT extends SupportHttpFixture {
    @MockitoBean OutageEntitlementAdjustments adjustments;
    @MockitoBean OutageEntitlementGrantReader grantReader;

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
        send(operator, null, assess, Map.of("expectedVersion", 99)).andExpect(status().isConflict());
    }

    @Test void listsOwnerGrantsWithLinkedIncidentAndEnforcesPermissions() throws Exception {
        var ticket = create(login(false, ANDROID), ANDROID);
        var learner = account.getId();
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var operator = login(true, null);
        String path = "/api/v1/admin/support/tickets/" + ticket;
        var incident = UUID.fromString(ok(send(operator, null, "/api/v1/admin/support/incidents",
                Map.of("queueId", QUEUE, "title", "Gián đoạn toàn hệ thống"))).required("incidentId").asText());
        ok(send(operator, null, path + "/incident-links", Map.of("incidentId", incident,
                "action", "LINK", "reason", "Platform incident", "expectedVersion", 0)));

        var grantId = UUID.randomUUID();
        var deadline = Instant.parse("2026-12-15T10:00:00Z");
        var lostAt = Instant.parse("2026-12-10T01:00:00Z");
        var restoredAt = Instant.parse("2026-12-12T03:00:00Z");
        when(grantReader.listForTicket(learner, incident, "OTHER", null)).thenReturn(new Snapshot(
                List.of(new GrantOption(
                        grantId, "HSA-01", "Đề đánh giá năng lực 01", SourceKind.CLASS, null,
                        DeadlineKind.LIMITED, deadline, 2, 1, false, true, false,
                        Instant.parse("2026-12-01T00:00:00Z"))),
                new IncidentWindow(lostAt, restoredAt)));

        var body = ok(read(operator, path + "/outage-assessment/grants"));
        assertThat(body.required("incidentId").asText()).isEqualTo(incident.toString());
        assertThat(body.required("incidentCode").asText()).startsWith("SC");
        assertThat(body.required("incidentTitle").asText()).isEqualTo("Gián đoạn toàn hệ thống");
        assertThat(body.required("incidentStatus").asText()).isEqualTo("OPEN");
        assertThat(body.required("incidentPlatformFaultConfirmed").asBoolean()).isFalse();
        assertThat(body.required("incidentScopeCount").asInt()).isZero();
        assertThat(Instant.parse(body.required("incidentLostAt").asText())).isEqualTo(lostAt);
        assertThat(Instant.parse(body.required("incidentRestoredAt").asText())).isEqualTo(restoredAt);
        assertThat(body.required("grants")).hasSize(1);
        var item = body.required("grants").get(0);
        assertThat(item.required("grantId").asText()).isEqualTo(grantId.toString());
        assertThat(item.required("examCode").asText()).isEqualTo("HSA-01");
        assertThat(item.required("examName").asText()).isEqualTo("Đề đánh giá năng lực 01");
        assertThat(item.required("deadlineKind").asText()).isEqualTo("LIMITED");
        assertThat(item.required("suggested").asBoolean()).isTrue();
        assertThat(item.required("alreadyApplied").asBoolean()).isFalse();

        // View-only staff (without SUPPORT.MODIFY) receives 403.
        newAccount();
        staff(QUEUE, "SUPPORT.VIEW");
        var viewer = login(true, null);
        read(viewer, path + "/outage-assessment/grants").andExpect(status().isForbidden());

        // Staff with SUPPORT.MODIFY on another queue receives 404.
        newAccount();
        staff(UUID.randomUUID(), "SUPPORT.VIEW", "SUPPORT.MODIFY");
        var otherQueueStaff = login(true, null);
        read(otherQueueStaff, path + "/outage-assessment/grants").andExpect(status().isNotFound());
    }
}
