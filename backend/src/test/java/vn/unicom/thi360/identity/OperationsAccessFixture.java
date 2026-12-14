package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.JWTParser;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.AbstractKeycloakIntegrationTest;
import vn.unicom.thi360.identity.infrastructure.KeycloakIdentityClient;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.security.SessionStore;

@Import(OperationsAccessFixture.Probe.class)
abstract class OperationsAccessFixture extends AbstractKeycloakIntegrationTest {
    static final String ROOT = "/api/v1/__ops-scope-test";
    @Autowired JdbcTemplate jdbc;
    @Autowired KeycloakIdentityClient keycloak;
    @Autowired OperationsAccess access;
    @Autowired SessionStore sessions;
    @Autowired Probe probe;

    record Actor(UUID id, UUID role, Cookie cookie, Session session) {}

    Actor actor(String... codes) throws Exception {
        String name = "ops." + UUID.randomUUID();
        UUID id = keycloak.createUser(new KeycloakIdentityClient.CreateUserCommand(
                name, null, "Ops", "Fixture", "Valid@1234", true, false, true));
        jdbc.update("""
                INSERT INTO identity.user_account(id,code,username,username_normalized,full_name,source,status)
                VALUES (?, ?, ?, ?, 'Ops Fixture', 1, 2)
                """, id, name, name, name);
        UUID role = UUID.randomUUID();
        String roleCode = "r." + role;
        jdbc.update("INSERT INTO identity.role(id,code,code_normalized,name,access) VALUES (?,?,?,?,1)",
                role, roleCode, roleCode, roleCode);
        jdbc.update("INSERT INTO identity.user_role(user_id,role_id) VALUES (?,?)", id, role);
        for (String code : codes) {
            grant(role, code);
        }
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + name + "\",\"password\":\"Valid@1234\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        Cookie at = response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE);
        String sid = JWTParser.parse(at.getValue()).getJWTClaimsSet().getStringClaim("sid");
        return new Actor(id, role, at, new Session(id, Realm.APP, sid));
    }

    void grant(UUID role, String code) {
        int added = jdbc.update("""
                INSERT INTO identity.role_permission(role_id,permission_id)
                SELECT ?,id FROM identity.permission WHERE code = ?
                """, role, code);
        assertThat(added).isOne();
    }

    void supportGroup(UUID id) {
        String shortId = id.toString().substring(0, 8);
        String nameVi = "Nhóm test " + shortId;
        String nameEn = "Test team " + shortId;
        jdbc.update("""
                INSERT INTO identity.support_group(id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', false)
                ON CONFLICT (id) DO NOTHING
                """, id, nameVi, nameEn, nameVi.toLowerCase(java.util.Locale.ROOT), nameEn.toLowerCase(java.util.Locale.ROOT));
    }

    void group(Actor actor, String kind, String key) {
        if ("QUEUE".equals(kind)) {
            supportGroup(UUID.fromString(key));
        }
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,?,?)",
                actor.id(), kind, key);
    }

    ResultActions request(Actor actor, String path) throws Exception {
        return mockMvc.perform(get(ROOT + path).cookie(actor.cookie()));
    }

    @TestComponent
    @RestController
    static class Probe {
        private final OperationsAccess access;
        private final Map<UUID, UUID> currentQueues = new ConcurrentHashMap<>();
        private final Map<UUID, ExportGrant> jobs = new ConcurrentHashMap<>();

        Probe(OperationsAccess access) {
            this.access = access;
        }

        void route(UUID ticket, UUID queue) {
            currentQueues.put(ticket, queue);
        }

        @GetMapping(ROOT + "/tickets/{ticket}")
        UUID ticket(@PathVariable UUID ticket) {
            if (!access.queues(access.currentSession(), QueueAction.VIEW).contains(currentQueues.get(ticket))) {
                throw new ForbiddenException();
            }
            return ticket;
        }

        @GetMapping(ROOT + "/export")
        UUID export(@RequestParam MetricGroup group, @RequestParam ReportDetail detail) {
            var grant = access.authorizeExport(access.currentSession(), Set.of(group), detail);
            var id = UUID.randomUUID();
            jobs.put(id, grant);
            return id;
        }

        void runJob(UUID id) {
            access.recheckExport(jobs.get(id));
        }

        @GetMapping(ROOT + "/download/{id}")
        String download(@PathVariable UUID id) {
            access.requireDownload(jobs.get(id));
            return "fixture";
        }
    }

    UUID export(Actor actor) throws Exception {
        return UUID.fromString(request(actor, "/export?group=COMMERCE&detail=TOTALS")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString().replace("\"", ""));
    }
}
