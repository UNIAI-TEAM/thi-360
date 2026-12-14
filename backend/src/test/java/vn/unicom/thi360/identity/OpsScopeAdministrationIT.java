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
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.application.supportgroup.SupportGroupAdministration;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

class OpsScopeAdministrationIT extends OperationsAccessFixture {

    @Autowired OperationsScopeAdministration admin;
    @Autowired SupportGroupAdministration supportGroups;

    @Test
    void scopeAssignmentFollowsPermissionRulesAndAuditsOnlyOnChange() throws Exception {
        UUID queue = createSupportGroup("Nhóm kiểm thử", "Test team");
        UUID otherQueue = createSupportGroup("Nhóm kiểm thử", "Test team");
        Actor target = actor("SUPPORT.VIEW", "USER.ASSIGN");

        var login = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var claims = JWTParser.parse(login.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue()).getJWTClaimsSet();
        UUID platformId = UUID.fromString(claims.getSubject());
        ActorRef platform = new ActorRef(Realm.MASTER, platformId, "platform", claims.getStringClaim("sid"));
        ActorRef targetActor = ActorRef.from(target.session(), "fixture");

        assertThat(admin.grant(platform, target.id(), new QueueScope(queue), "queue coverage"))
                .isEqualTo(ScopeChange.CHANGED);
        long v = access.scopeVersion(target.session());
        assertThat(admin.grant(platform, target.id(), new QueueScope(queue), "retry"))
                .isEqualTo(ScopeChange.UNCHANGED);
        assertThat(access.scopeVersion(target.session())).isEqualTo(v);
        assertThat(access.queues(target.session(), QueueAction.VIEW)).containsExactly(queue);

        Actor peer = actor("SUPPORT.VIEW");
        assertThat(admin.grant(targetActor, peer.id(), new QueueScope(queue), "delegated queue"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThatThrownBy(() -> admin.grant(targetActor, peer.id(), new QueueScope(otherQueue), "unowned queue"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> admin.grant(targetActor, peer.id(), new MetricScope(MetricGroup.SUPPORT), "no report view"))
                .isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> admin.grant(targetActor, target.id(), new QueueScope(queue), "self"))
                .isInstanceOf(ForbiddenException.class);

        assertThat(admin.revoke(platform, target.id(), new QueueScope(queue), "coverage ended"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(access.scopeVersion(target.session())).isGreaterThan(v);
        assertThat(access.queues(target.session(), QueueAction.VIEW)).isEmpty();

        assertThat(jdbc.queryForList("""
                SELECT payload->>'action' FROM shared.outbox_event
                WHERE topic = 'audit'
                  AND payload->>'targetType' = 'USER'
                  AND payload->>'targetId' = ?
                  AND payload->>'actorId' = ?
                  AND payload->>'action' LIKE 'OPS_SCOPE_%'
                """, String.class, target.id().toString(), platformId.toString()))
                .containsExactlyInAnyOrder("OPS_SCOPE_GRANT", "OPS_SCOPE_REVOKE");
    }

    private UUID createSupportGroup(String nameVi, String nameEn) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        return supportGroups.create(nameVi + " " + suffix, nameEn + " " + suffix).id();
    }
}
