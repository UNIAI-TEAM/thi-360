package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.nimbusds.jwt.JWTParser;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ActorRef;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.MetricScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.QueueScope;
import vn.unicom.thi360.identity.application.scope.OperationsScopeAdministration.ScopeChange;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.AuthCookieService;
import vn.unicom.thi360.shared.security.ClientIpResolver;
import vn.unicom.thi360.shared.security.Realm;

class OpsScopeAdministrationIT extends OperationsAccessFixture {

    @Autowired OperationsScopeAdministration admin;

    @Test
    void scopeAssignmentFollowsPermissionRulesAndAuditsOnlyOnChange() throws Exception {
        UUID queue = createActiveSupportGroup();
        UUID otherQueue = createActiveSupportGroup();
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

    private UUID createActiveSupportGroup() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS identity.support_group (
                    id uuid PRIMARY KEY,
                    name_vi text NOT NULL CHECK (char_length(btrim(name_vi)) BETWEEN 1 AND 80),
                    name_en text NOT NULL CHECK (char_length(btrim(name_en)) BETWEEN 1 AND 80),
                    name_vi_norm text NOT NULL CHECK (btrim(name_vi_norm) <> ''),
                    name_en_norm text NOT NULL CHECK (btrim(name_en_norm) <> ''),
                    status text NOT NULL CHECK (status IN ('ACTIVE', 'INACTIVE')),
                    intake boolean NOT NULL DEFAULT false,
                    version int NOT NULL DEFAULT 0 CHECK (version >= 0),
                    created_at timestamptz NOT NULL DEFAULT now(),
                    created_by uuid,
                    updated_at timestamptz NOT NULL DEFAULT now(),
                    updated_by uuid,
                    CONSTRAINT uq_support_group_name_vi_norm UNIQUE (name_vi_norm),
                    CONSTRAINT uq_support_group_name_en_norm UNIQUE (name_en_norm),
                    CHECK (NOT intake OR status = 'ACTIVE')
                )
                """);
        UUID id = UUID.randomUUID();
        String suffix = id.toString().substring(0, 8);
        String vi = "Nhóm kiểm thử " + suffix;
        String en = "Test team " + suffix;
        jdbc.update("""
                INSERT INTO identity.support_group (id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', false)
                """, id, vi, en, vi.toLowerCase(Locale.ROOT), en.toLowerCase(Locale.ROOT));
        return id;
    }
}
