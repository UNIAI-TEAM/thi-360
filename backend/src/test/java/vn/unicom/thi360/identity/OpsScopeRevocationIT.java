package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;

class OpsScopeRevocationIT extends OperationsAccessFixture {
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
}
