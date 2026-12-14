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

class OpsScopeRevocationIT extends OperationsAccessFixture {

    @Autowired OperationsScopeAdministration scopeAdmin;
    @Test
    void groupRemovalInvalidatesQueuedAndReadyExportsEvenAfterRestoration() throws Exception {
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT");
        Actor other = actor("REPORT.VIEW", "REPORT.EXPORT");
        group(owner, "METRIC", "COMMERCE");
        group(other, "METRIC", "COMMERCE");
        UUID id = export(owner);
        probe.runJob(id);
        request(owner, "/download/" + id).andExpect(status().isOk());
        request(other, "/download/" + id).andExpect(status().isForbidden());
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ?", owner.id());
        assertThatThrownBy(() -> probe.runJob(id)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + id).andExpect(status().isForbidden());
        group(owner, "METRIC", "COMMERCE");
        request(owner, "/download/" + id).andExpect(status().isForbidden());
        probe.runJob(export(owner));
    }

    @Test
    void jobsAndOldCookiesObservePermissionRoleAndSessionRemoval() throws Exception {
        Actor owner = actor("REPORT.VIEW", "REPORT.EXPORT");
        group(owner, "METRIC", "COMMERCE");
        UUID first = export(owner);
        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id = ?
                AND permission_id = (SELECT id FROM identity.permission WHERE code = 'REPORT.VIEW')
                """, owner.role());
        assertThatThrownBy(() -> probe.runJob(first)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + first).andExpect(status().isForbidden());
        grant(owner.role(), "REPORT.VIEW");
        assertThatThrownBy(() -> probe.runJob(first)).isInstanceOf(ForbiddenException.class);
        UUID second = export(owner);
        jdbc.update("UPDATE identity.role SET status = 2 WHERE id = ?", owner.role());
        assertThatThrownBy(() -> probe.runJob(second)).isInstanceOf(ForbiddenException.class);
        jdbc.update("UPDATE identity.role SET status = 1 WHERE id = ?", owner.role());
        request(owner, "/download/" + second).andExpect(status().isForbidden());
        UUID third = export(owner);
        sessions.deleteSession(owner.session().sessionId());
        assertThatThrownBy(() -> probe.runJob(third)).isInstanceOf(ForbiddenException.class);
        request(owner, "/download/" + third).andExpect(status().isUnauthorized());
    }

    @Test
    void aReplacementPrincipalWithReusedEmailDoesNotInheritAccess() throws Exception {
        Actor old = actor("SUPPORT.VIEW");
        UUID queue = UUID.randomUUID();
        group(old, "QUEUE", queue.toString());
        String email = old.id() + "@example.test";
        jdbc.update("UPDATE identity.user_account SET email=?, email_normalized=?, deleted_at=now() WHERE id=?",
                email, email, old.id());
        Actor replacement = actor("SUPPORT.VIEW");
        jdbc.update("UPDATE identity.user_account SET email=?, email_normalized=? WHERE id=?",
                email, email, replacement.id());
        assertThat(access.queues(replacement.session(), QueueAction.VIEW)).isEmpty();
        UUID ticket = UUID.randomUUID();
        probe.route(ticket, queue);
        request(replacement, "/tickets/" + ticket).andExpect(status().isForbidden());
        request(old, "/tickets/" + ticket).andExpect(status().isForbidden());
    }

    @Test
    void learnerOwnershipChecksCanUsePrincipalHistoryWithoutStaffPermissions() throws Exception {
        Actor learner = actor();
        long before = access.scopeVersion(learner.session());
        jdbc.update("DELETE FROM identity.user_role WHERE user_id = ? AND role_id = ?", learner.id(), learner.role());
        assertThat(access.scopeVersion(learner.session())).isGreaterThan(before);
        assertThatThrownBy(() -> access.queues(learner.session(), QueueAction.VIEW))
                .isInstanceOf(ForbiddenException.class);
    }

    @Test
    void serviceRevocationImmediatelyBlocksNextTicketRequestAndLocksExistingExports() throws Exception {
        ActorRef platform = loginPlatform();
        UUID queue = createActiveSupportGroup();
        Actor staff = actor("SUPPORT.VIEW", "REPORT.VIEW", "REPORT.EXPORT");

        assertThat(scopeAdmin.grant(platform, staff.id(), new QueueScope(queue), "Nhận ca hỗ trợ"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThat(scopeAdmin.grant(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Xuất báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);

        UUID ticket = UUID.randomUUID();
        probe.route(ticket, queue);
        request(staff, "/tickets/" + ticket).andExpect(status().isOk());

        UUID exportId = export(staff);
        probe.runJob(exportId);
        request(staff, "/download/" + exportId).andExpect(status().isOk());

        assertThat(scopeAdmin.revoke(platform, staff.id(), new QueueScope(queue), "Thu hồi nhóm"))
                .isEqualTo(ScopeChange.CHANGED);
        request(staff, "/tickets/" + ticket).andExpect(status().isForbidden());
        assertThat(access.queues(staff.session(), QueueAction.VIEW)).isEmpty();

        assertThat(scopeAdmin.revoke(platform, staff.id(), new MetricScope(MetricGroup.COMMERCE), "Thu hồi báo cáo"))
                .isEqualTo(ScopeChange.CHANGED);
        assertThatThrownBy(() -> probe.runJob(exportId)).isInstanceOf(ForbiddenException.class);
        request(staff, "/download/" + exportId).andExpect(status().isForbidden());
    }

    private ActorRef loginPlatform() throws Exception {
        var response = mockMvc.perform(post("/api/v1/auth/login")
                        .header(ClientIpResolver.X_FORWARDED_FOR, SelfRegistrationSupport.freshIp())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"platform\",\"password\":\"" + TEST_PLATFORM_PASSWORD + "\"}"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse();
        var claims = JWTParser.parse(response.getCookie(AuthCookieService.ACCESS_TOKEN_COOKIE).getValue()).getJWTClaimsSet();
        return new ActorRef(
                Realm.MASTER,
                UUID.fromString(claims.getSubject()),
                "platform",
                claims.getStringClaim("sid"));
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
        String vi = "Nhóm thu hồi " + suffix;
        String en = "Revoke team " + suffix;
        jdbc.update("""
                INSERT INTO identity.support_group (id, name_vi, name_en, name_vi_norm, name_en_norm, status, intake)
                VALUES (?, ?, ?, ?, ?, 'ACTIVE', false)
                """, id, vi, en, vi.toLowerCase(Locale.ROOT), en.toLowerCase(Locale.ROOT));
        return id;
    }
}
