package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import vn.unicom.thi360.commerce.tracefeed.MoneyTraceReader;
import vn.unicom.thi360.commerce.spi.AdminOrderVisibility;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed.TicketLink;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.TicketScopeLookup;

class MoneyTraceScopeTests {
    final JdbcClient db = mock(JdbcClient.class);
    final OperationsAccess access = mock(OperationsAccess.class);
    final TicketScopeLookup tickets = mock(TicketScopeLookup.class);
    final OperationsAccess.Session viewer = new OperationsAccess.Session(UUID.randomUUID(), Realm.APP, "fixture");
    final AdminOrderVisibility orders = mock(AdminOrderVisibility.class);
    final MoneyTraceReader reader = new MoneyTraceReader(db, access, tickets, orders);

    @Test
    void missingOrUnrelatedVisibleOrderDoesNotAllowAnOrderDetailRead() {
        UUID requested = UUID.randomUUID(), different = UUID.randomUUID();
        when(access.currentSession()).thenReturn(viewer);
        when(orders.visibleOrderIds(viewer, Set.of(requested))).thenReturn(Set.of()).thenReturn(Set.of(different));
        assertThat(reader.orderById(requested)).isEmpty();
        assertThat(reader.orderById(requested)).isEmpty();
        verifyNoInteractions(db, tickets);
    }

    @Test
    void exactOrderCodeIsNotResolvedWithoutCurrentOrderPermission() {
        when(access.currentSession()).thenReturn(viewer);
        doThrow(new ForbiddenException()).when(access).requirePermission(viewer, Permission.ORDER_VIEW);
        assertThatThrownBy(() -> reader.orderByExactCode("fixture")).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.paymentByExactCode("TT-0000000000000001")).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> reader.paymentById(UUID.randomUUID())).isInstanceOf(ForbiddenException.class);
        verifyNoInteractions(db, tickets);
    }

    @Test
    void orderPermissionDoesNotEstablishDecisionTicketLinkVisibility() {
        when(access.currentSession()).thenReturn(viewer);
        UUID decision = UUID.randomUUID(), ticket = UUID.randomUUID(), visibleQueue = UUID.randomUUID();
        when(access.queues(viewer, OperationsAccess.QueueAction.VIEW)).thenReturn(Set.of(visibleQueue));
        when(tickets.lookup(Set.of(ticket))).thenReturn(Map.of(ticket,
                new TicketScopeLookup.TicketBinding(UUID.randomUUID(), UUID.randomUUID())));
        assertThat(reader.decisionTicket(decision, ticket)).isEqualTo(TicketLink.RESTRICTED);
        verifyNoInteractions(db);
    }
}
