package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.ForbiddenException;

class OpsQueueScopeIT extends OperationsAccessFixture {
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
