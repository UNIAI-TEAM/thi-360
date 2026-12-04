package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.identity.spi.QueueRecipientEligibility;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

class OpsQueueScopeIT extends OperationsAccessFixture {
    @Autowired QueueRecipientEligibility recipients;

    @Test
    void recipientMustCurrentlyHoldBothBitsAndTheExactDestinationGrant() throws Exception {
        Actor recipient = actor("SUPPORT.VIEW");
        Actor foreign = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        UUID destination = UUID.randomUUID(), other = UUID.randomUUID();
        group(recipient, "QUEUE", destination.toString());
        group(foreign, "QUEUE", other.toString());
        assertThat(recipients.isEligible(destination, Realm.APP, recipient.id())).isFalse();
        grant(recipient.role(), "SUPPORT.MODIFY");
        assertThat(recipients.isEligible(destination, Realm.APP, recipient.id())).isTrue();
        assertThat(recipients.isEligible(other, Realm.APP, recipient.id())).isFalse();
        assertThat(recipients.isEligible(destination, Realm.APP, foreign.id())).isFalse();
        assertThat(recipients.isEligible(destination, Realm.MASTER, recipient.id())).isFalse();

        jdbc.update("""
                DELETE FROM identity.role_permission WHERE role_id = ?
                AND permission_id = (SELECT id FROM identity.permission WHERE code = 'SUPPORT.VIEW')
                """, recipient.role());
        assertThat(recipients.isEligible(destination, Realm.APP, recipient.id())).isFalse();
        grant(recipient.role(), "SUPPORT.VIEW");
        assertThat(recipients.isEligible(destination, Realm.APP, recipient.id())).isTrue();
        jdbc.update("""
                DELETE FROM identity.ops_group_grant WHERE realm = 'APP' AND principal_id = ?
                AND kind = 'QUEUE' AND group_key = ?
                """, recipient.id(), destination.toString());
        assertThat(recipients.isEligible(destination, Realm.APP, recipient.id())).isFalse();
    }

    @Test
    void inactiveAndDeletedRecipientsCannotReceiveEvenWithRetainedScope() throws Exception {
        Actor recipient = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        UUID queue = UUID.randomUUID();
        group(recipient, "QUEUE", queue.toString());
        assertThat(recipients.isEligible(queue, Realm.APP, recipient.id())).isTrue();
        jdbc.update("UPDATE identity.user_account SET status = 3 WHERE id = ?", recipient.id());
        assertThat(recipients.isEligible(queue, Realm.APP, recipient.id())).isFalse();
        jdbc.update("UPDATE identity.user_account SET status = 2, deleted_at = now() WHERE id = ?", recipient.id());
        assertThat(recipients.isEligible(queue, Realm.APP, recipient.id())).isFalse();
    }

    @Test
    void masterRecipientRequiresItsOwnGrantAndAnExistingPlatformIdentity() {
        UUID queue = UUID.randomUUID(), id = UUID.randomUUID();
        jdbc.update("INSERT INTO identity.platform_admin(id,username) VALUES (?,?)", id, "platform-" + id);
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",
                id, queue.toString());
        assertThat(recipients.isEligible(queue, Realm.MASTER, id)).isFalse();
        assertThat(recipients.isEligible(queue, Realm.APP, id)).isFalse();
        jdbc.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('MASTER',?,'QUEUE',?)",
                id, queue.toString());
        assertThat(recipients.isEligible(queue, Realm.MASTER, id)).isTrue();
        assertThat(recipients.isEligible(null, Realm.MASTER, id)).isFalse();
        assertThat(recipients.isEligible(queue, null, id)).isFalse();
        assertThat(recipients.isEligible(queue, Realm.MASTER, null)).isFalse();
        jdbc.update("DELETE FROM identity.platform_admin WHERE id = ?", id);
        assertThat(recipients.isEligible(queue, Realm.MASTER, id)).isFalse();
    }

    @Test
    void accessFollowsTheCurrentQueueAndRemainsIndependentOfTicketAssignment() throws Exception {
        Actor a = actor("SUPPORT.VIEW");
        Actor b = actor("SUPPORT.VIEW", "SUPPORT.MODIFY");
        UUID qa = UUID.randomUUID(), qb = UUID.randomUUID(), ticket = UUID.randomUUID();
        group(a, "QUEUE", qa.toString());
        group(b, "QUEUE", qb.toString());
        assertThat(access.queues(a.session(), QueueAction.VIEW)).containsExactly(qa);
        assertThatThrownBy(() -> access.queues(a.session(), QueueAction.MODIFY)).isInstanceOf(ForbiddenException.class);
        assertThat(access.queues(b.session(), QueueAction.MODIFY)).containsExactly(qb);
        probe.route(ticket, qa);
        request(a, "/tickets/" + ticket).andExpect(status().isOk());
        request(b, "/tickets/" + ticket).andExpect(status().isForbidden());
        probe.route(ticket, qb);
        request(a, "/tickets/" + ticket).andExpect(status().isForbidden());
        request(b, "/tickets/" + ticket).andExpect(status().isOk());
    }
}
