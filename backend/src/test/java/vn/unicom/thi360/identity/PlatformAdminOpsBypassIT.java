package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

/** UNI-3082: the platform admin bypasses every operations scope (support queues and report metric groups). */
class PlatformAdminOpsBypassIT extends OperationsAccessFixture {

    @Autowired private SupportGroupAdministration supportGroups;

    private Cookie platform() throws Exception {
        return platformLogin().getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
    }

    private org.springframework.mock.web.MockHttpServletResponse platformLogin() throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
    }

    @Test
    void platformAdminWithoutAnyScopeSeesOperationsAndReachesEveryKnownQueueAndMetricGroup() throws Exception {
        Cookie admin = platform();
        mockMvc.perform(get("/api/v1/admin/operations/entries").cookie(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desk").value(true))
                .andExpect(jsonPath("$.reports").value(true))
                .andExpect(jsonPath("$.journal").value(true));

        Actor operator = actor("SUPPORT.VIEW");
        UUID queue = UUID.randomUUID(), ticket = UUID.randomUUID();
        group(operator, "QUEUE", queue.toString());
        probe.route(ticket, queue);
        mockMvc.perform(get(ROOT + "/tickets/" + ticket).cookie(admin)).andExpect(status().isOk());

        for (String group : new String[] {"COMMERCE", "EXAM_LEARNING", "AI", "SUPPORT"}) {
            mockMvc.perform(get(ROOT + "/export?group=" + group + "&detail=TOTALS").cookie(admin))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void platformAdminAppliesTheSupportReportEvenWithoutAnyQueue() throws Exception {
        var login = platformLogin();
        Cookie admin = login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        Cookie xsrf = login.getCookie(AuthCookieService.XSRF_COOKIE);
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE kind = 'QUEUE'");
        mockMvc.perform(post("/api/v1/admin/reports/snapshots").cookie(admin, xsrf)
                        .header(AuthCookieService.XSRF_HEADER, xsrf.getValue()).header("Origin", "http://localhost:3001")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"filterVersion\":1,\"filter\":{\"group\":\"SUPPORT\",\"fromDate\":\"2026-12-08\",\"toDate\":\"2026-12-08\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.snapshotId").exists());
    }

    @Test
    void appAccountStillNeedsItsOwnScope() throws Exception {
        Actor reader = actor("SUPPORT.VIEW", "REPORT.VIEW", "REPORT.EXPORT");
        Actor other = actor("SUPPORT.VIEW");
        UUID queue = UUID.randomUUID(), ticket = UUID.randomUUID();
        group(other, "QUEUE", queue.toString());
        probe.route(ticket, queue);
        request(reader, "/tickets/" + ticket).andExpect(status().isForbidden());
        request(reader, "/export?group=COMMERCE&detail=TOTALS").andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/admin/operations/entries").cookie(reader.cookie()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.desk").value(false))
                .andExpect(jsonPath("$.reports").value(false));
    }

    @Test
    void platformAdminImmediatelySeesNewlyCreatedUnassignedSupportGroup() throws Exception {
        var login = platformLogin();
        Cookie admin = login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        var claims = JWTParser.parse(admin.getValue()).getJWTClaimsSet();
        Session platformSession = new Session(
                UUID.fromString(claims.getSubject()), Realm.MASTER, claims.getStringClaim("sid"));

        String suffix = UUID.randomUUID().toString().substring(0, 8);
        var created = supportGroups.create("Nhóm mới chưa gán " + suffix, "Unassigned group " + suffix);

        assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM identity.ops_group_grant WHERE kind = 'QUEUE' AND group_key = ?",
                Integer.class, created.id().toString())).isZero();
        assertThat(access.queues(platformSession, QueueAction.VIEW)).contains(created.id());
        assertThat(access.queues(platformSession, QueueAction.MODIFY)).contains(created.id());

        UUID ticket = UUID.randomUUID();
        probe.route(ticket, created.id());
        mockMvc.perform(get(ROOT + "/tickets/" + ticket).cookie(admin)).andExpect(status().isOk());
    }
}
