package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.JWTParser;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.Change;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Access;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.CurrentUser;
import vn.unicom.thi360.shared.security.CurrentUserAuthenticationToken;
import vn.unicom.thi360.shared.security.PermissionSet;
import vn.unicom.thi360.shared.security.Realm;

class OpsScopeAdministrationIT extends OperationsAccessFixture {
    private static final UUID QUEUE = UUID.randomUUID();
    @Autowired OperationsScopeAdministration admin;

    @DynamicPropertySource
    static void grantAuthority(DynamicPropertyRegistry properties) {
        String prefix = "thi360.identity.operations.scope-administrators[0].";
        properties.add(prefix + "realm", () -> "MASTER");
        properties.add(prefix + "principal-id", () -> KEYCLOAK.getKeycloakAdminClient().realm("master")
                .users().searchByUsername("platform", true).getFirst().getId());
        properties.add(prefix + "queues[0]", QUEUE::toString);
    }

    @Test
    void internalAssignmentIsBoundToTheDesignatedActorAndGroupAndAuditedOnlyOnChange() throws Exception {
        Actor target = actor("SUPPORT.VIEW", "USER.ASSIGN");
        var login = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse();
        var claims = JWTParser.parse(login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue()).getJWTClaimsSet();
        UUID issuer = UUID.fromString(claims.getSubject());
        var context = SecurityContextHolder.createEmptyContext();
        SecurityContextHolder.setContext(context);
        try {
            context.setAuthentication(new CurrentUserAuthenticationToken(
                    new CurrentUser(issuer, "platform", Realm.MASTER, Access.MANAGE, PermissionSet.all()),
                    claims.getStringClaim("sid")));
            assertThatThrownBy(() -> admin.queue(Realm.MASTER, issuer, QUEUE, Change.GRANT, "self"))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> admin.queue(Realm.APP, target.id(), UUID.randomUUID(), Change.GRANT, "other"))
                    .isInstanceOf(ForbiddenException.class);
            assertThatThrownBy(() -> admin.metric(Realm.APP, target.id(), MetricGroup.SUPPORT, Change.GRANT, "metric"))
                    .isInstanceOf(ForbiddenException.class);
            admin.queue(Realm.APP, target.id(), QUEUE, Change.GRANT, "queue coverage");
            long v = access.scopeVersion(target.session());
            admin.queue(Realm.APP, target.id(), QUEUE, Change.GRANT, "retry");
            assertThat(access.scopeVersion(target.session())).isEqualTo(v);
            assertThat(access.queues(target.session(), QueueAction.VIEW)).containsExactly(QUEUE);
            admin.queue(Realm.APP, target.id(), QUEUE, Change.REVOKE, "coverage ended");
            assertThat(access.scopeVersion(target.session())).isGreaterThan(v);
            assertThat(access.queues(target.session(), QueueAction.VIEW)).isEmpty();
            context.setAuthentication(new CurrentUserAuthenticationToken(
                    new CurrentUser(target.id(), "fixture", Realm.APP, Access.MANAGE, PermissionSet.all()),
                    target.session().sessionId()));
            assertThatThrownBy(() -> admin.queue(Realm.MASTER, issuer, QUEUE, Change.GRANT, "not designated"))
                    .isInstanceOf(ForbiddenException.class);
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThat(jdbc.queryForList("""
                SELECT payload->>'action' FROM shared.outbox_event
                WHERE topic='audit' AND payload->>'targetId'=? AND payload->>'actorId'=?
                AND payload->>'action' LIKE 'OPS_SCOPE_%'
                """, String.class, target.id().toString(), issuer.toString()))
                .containsExactlyInAnyOrder("OPS_SCOPE_GRANT", "OPS_SCOPE_REVOKE");
    }
}
