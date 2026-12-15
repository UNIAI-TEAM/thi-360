package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupRecord;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

@Import(SupportReportScopeIT.Aggregates.class)
class SupportReportScopeIT extends OperationsAccessFixture {
    @Autowired SupportReportScope scope;
    @Autowired SupportGroupAdministration groupAdmin;
    @Autowired OperationsScopeAdministration scopeAdmin;
    @Autowired ObjectMapper mapper;
    @Value("${thi360.security.admin-origins[0]}") String adminOrigin;

    @Test
    void aggregateOnlyReaderKeepsExactlyItsOwnCurrentQueuesWithoutSourceDetail() throws Exception {
        Actor reader = actor("REPORT.VIEW"), other = actor("REPORT.VIEW");
        UUID queue = UUID.randomUUID(), foreign = UUID.randomUUID(), ticket = UUID.randomUUID();
        group(reader, "METRIC", "SUPPORT");
        group(other, "QUEUE", foreign.toString());
        jdbc.update("""
                INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key)
                VALUES ('MASTER',?,'QUEUE',?)
                """, reader.id(), foreign.toString());
        request(reader, "/aggregate/" + foreign).andExpect(status().isOk()).andExpect(content().string("false"));
        group(reader, "QUEUE", queue.toString());
        request(reader, "/aggregate/" + queue).andExpect(status().isOk()).andExpect(content().string("true"));
        request(reader, "/aggregate/" + foreign).andExpect(status().isOk()).andExpect(content().string("false"));
        probe.route(ticket, queue);
        request(reader, "/tickets/" + ticket).andExpect(status().isForbidden());
    }

    @Test
    void storedSelectionRequiresItsOriginalQueueAndLiveOwnerSession() throws Exception {
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT");
        UUID selected = UUID.randomUUID(), retained = UUID.randomUUID();
        group(owner, "METRIC", "SUPPORT");
        group(owner, "QUEUE", selected.toString());
        group(owner, "QUEUE", retained.toString());
        scope.requireAggregateQueue(owner.session(), selected);
        jdbc.update("""
                DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=?
                AND kind='QUEUE' AND group_key=?
                """, owner.id(), selected.toString());
        assertThatThrownBy(() -> scope.requireAggregateQueue(owner.session(), selected)).isInstanceOf(ForbiddenException.class);
        scope.requireAggregateQueue(owner.session(), retained);
        request(owner, "/aggregate/" + selected).andExpect(status().isOk()).andExpect(content().string("false"));
        sessions.deleteSession(owner.session().sessionId());
        assertThatThrownBy(() -> scope.requireAggregateQueue(owner.session(), retained)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void aggregateAndStoredSelectionBothRequireTheSupportMetricGrantAndCurrentReportView() throws Exception {
        Actor reader = actor("REPORT.VIEW", "SUPPORT.VIEW");
        UUID queue = UUID.randomUUID();
        group(reader, "QUEUE", queue.toString());
        group(reader, "METRIC", "COMMERCE");
        request(reader, "/aggregate/" + queue).andExpect(status().isForbidden());
        assertThatThrownBy(() -> scope.requireAggregateQueue(reader.session(), queue)).isInstanceOf(ForbiddenException.class);
        group(reader, "METRIC", "SUPPORT");
        scope.requireAggregateQueue(reader.session(), queue);
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE realm='APP' AND principal_id=? AND kind='METRIC' AND group_key='SUPPORT'",
                reader.id());
        assertThatThrownBy(() -> scope.requireAggregateQueue(reader.session(), queue)).isInstanceOf(ForbiddenException.class);
        group(reader, "METRIC", "SUPPORT");
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id=?
                AND permission_id=(SELECT id FROM identity.permission WHERE code='REPORT.VIEW')
                """, reader.role());
        request(reader, "/aggregate/" + queue).andExpect(status().isForbidden());
        assertThatThrownBy(() -> scope.requireAggregateQueue(reader.session(), queue)).isInstanceOf(ForbiddenException.class);
    }

    @Test
    void reportTeamFilterAndTotalsWorkWithoutSupportViewAndStopImmediatelyAfterRevocation() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord group1 = groupAdmin.create("Tiếp nhận báo cáo " + suffix, "Report intake " + suffix);
        SupportGroupRecord group2 = groupAdmin.create("Nhóm ngoài báo cáo " + suffix, "Report other " + suffix);

        Instant inPeriod = Instant.parse("2025-11-11T04:00:00Z");
        insertSupportTicket(group1.id(), inPeriod);
        insertSupportTicket(group1.id(), inPeriod.plusSeconds(60));
        insertSupportTicket(group2.id(), inPeriod.plusSeconds(120));
        insertSupportTicket(group2.id(), inPeriod.plusSeconds(180));
        insertSupportTicket(group2.id(), inPeriod.plusSeconds(240));

        Actor reader = actor("REPORT.VIEW");
        group(reader, "METRIC", "SUPPORT");
        group(reader, "QUEUE", group1.id().toString());

        var teamsRes = mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(reader.cookie()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode teams = mapper.readTree(teamsRes);
        assertThat(teams).hasSize(1);
        assertThat(teams.get(0).required("id").asText()).isEqualTo(group1.id().toString());
        assertThat(teams.get(0).required("nameVi").asText()).isEqualTo(group1.nameVi());
        assertThat(teams.get(0).required("nameEn").asText()).isEqualTo(group1.nameEn());

        String applyGroup1Body = mapper.writeValueAsString(Map.of(
                "filterVersion", 1,
                "filter", Map.of(
                        "group", "SUPPORT",
                        "fromDate", "2025-11-10",
                        "toDate", "2025-11-12",
                        "zone", "Asia/Ho_Chi_Minh",
                        "teamId", group1.id().toString())));
        var snapshotRes = mockMvc.perform(postWithCsrf("/api/v1/admin/reports/snapshots", reader, applyGroup1Body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotId").isNotEmpty())
                .andExpect(jsonPath("$.totals.received.availability").value("DATA"))
                .andExpect(jsonPath("$.totals.received.value").value(2))
                .andReturn().getResponse().getContentAsByteArray();
        String snapshotId = mapper.readTree(snapshotRes).required("snapshotId").asText();

        mockMvc.perform(get("/api/v1/admin/reports/snapshots/" + snapshotId).cookie(reader.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totals.received.availability").value("DATA"))
                .andExpect(jsonPath("$.totals.received.value").value(2));

        String applyGroup2Body = mapper.writeValueAsString(Map.of(
                "filterVersion", 1,
                "filter", Map.of(
                        "group", "SUPPORT",
                        "fromDate", "2025-11-10",
                        "toDate", "2025-11-12",
                        "zone", "Asia/Ho_Chi_Minh",
                        "teamId", group2.id().toString())));
        mockMvc.perform(postWithCsrf("/api/v1/admin/reports/snapshots", reader, applyGroup2Body))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/support/tickets").cookie(reader.cookie()))
                .andExpect(status().isForbidden());

        ActorRef platform = loginPlatformAdminRef();
        scopeAdmin.revoke(platform, reader.id(), new QueueScope(group1.id()), "Thu hồi phạm vi nhóm báo cáo");

        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(reader.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        mockMvc.perform(postWithCsrf("/api/v1/admin/reports/snapshots", reader, applyGroup1Body))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/admin/reports/snapshots/" + snapshotId).cookie(reader.cookie()))
                .andExpect(status().isForbidden());

        Actor commerceOnly = actor("REPORT.VIEW");
        group(commerceOnly, "METRIC", "COMMERCE");
        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(commerceOnly.cookie()))
                .andExpect(status().isForbidden());
    }

    @Test
    void reportManageAndSupportManageDoNotOpenReportMetricsOrSupportTickets() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        SupportGroupRecord team = groupAdmin.create("Nhóm không mở dữ liệu " + suffix, "No data leak team " + suffix);
        insertSupportTicket(team.id(), Instant.parse("2025-11-11T04:00:00Z"));
        Actor target = actor("SUPPORT.VIEW", "REPORT.VIEW");
        Actor manager = actor(
                "USER.ASSIGN",
                "SUPPORT.VIEW", "SUPPORT.MODIFY", "SUPPORT.MANAGE",
                "REPORT.VIEW", "REPORT.EXPORT", "REPORT.MANAGE");

        String applySupportBody = mapper.writeValueAsString(Map.of(
                "filterVersion", 1,
                "filter", Map.of(
                        "group", "SUPPORT",
                        "fromDate", "2025-11-10",
                        "toDate", "2025-11-12",
                        "zone", "Asia/Ho_Chi_Minh",
                        "teamId", team.id().toString())));

        assertThat(access.queues(manager.session(), vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction.VIEW)).isEmpty();
        assertThat(access.reportGroups(manager.session())).isEmpty();
        request(manager, "/aggregate/" + team.id()).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/support/tickets").cookie(manager.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(manager.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(postWithCsrf("/api/v1/admin/reports/snapshots", manager, applySupportBody))
                .andExpect(status().isForbidden());

        ActorRef managerRef = ActorRef.from(manager.session(), "manager");
        scopeAdmin.grant(managerRef, target.id(), new QueueScope(team.id()), "Cấp cho B");
        scopeAdmin.grant(
                managerRef,
                target.id(),
                new vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope(
                        vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.SUPPORT),
                "Cấp báo cáo cho B");

        assertThat(access.queues(manager.session(), vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction.VIEW)).isEmpty();
        assertThat(access.reportGroups(manager.session())).isEmpty();
        request(manager, "/aggregate/" + team.id()).andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/support/tickets").cookie(manager.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mockMvc.perform(get("/api/v1/admin/reports/support-teams").cookie(manager.cookie()))
                .andExpect(status().isForbidden());
        mockMvc.perform(postWithCsrf("/api/v1/admin/reports/snapshots", manager, applySupportBody))
                .andExpect(status().isForbidden());
    }

    private void insertSupportTicket(UUID queueId, Instant receivedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support.ticket
                    (id, owner_id, request_key, fingerprint, queue_id, category, channel, state, received_at)
                VALUES (?, ?, ?, decode('01020304', 'hex'), ?, 'OTHER', 'WEB', 'NEW', ?)
                """, id, UUID.randomUUID(), "rk-" + id, queueId, Timestamp.from(receivedAt));
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder postWithCsrf(
            String url, Actor actor, String body) {
        String xsrf = "it-xsrf-token";
        return post(url)
                .header("Origin", adminOrigin)
                .header(AuthCookieService.XSRF_HEADER, xsrf)
                .cookie(actor.cookie(), new Cookie(AuthCookieService.XSRF_COOKIE, xsrf))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private ActorRef loginPlatformAdminRef() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        var claims = JWTParser.parse(at.getValue()).getJWTClaimsSet();
        return new ActorRef(Realm.MASTER, UUID.fromString(claims.getSubject()), "platform", claims.getStringClaim("sid"));
    }

    @TestComponent
    @RestController
    record Aggregates(SupportReportScope scope) {
        @GetMapping(ROOT + "/aggregate/{queue}")
        boolean matches(@PathVariable UUID queue) {
            return scope.currentAggregateQueueIds().contains(queue);
        }
    }
}
