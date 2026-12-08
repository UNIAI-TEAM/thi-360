package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;

@Import(SupportReportScopeIT.Aggregates.class)
class SupportReportScopeIT extends OperationsAccessFixture {
    @Autowired SupportReportScope scope;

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

    @TestComponent
    @RestController
    record Aggregates(SupportReportScope scope) {
        @GetMapping(ROOT + "/aggregate/{queue}")
        boolean matches(@PathVariable UUID queue) {
            return scope.currentAggregateQueueIds().contains(queue);
        }
    }
}
