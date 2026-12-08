package vn.unicom.thi360.support.intake;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static vn.unicom.thi360.support.spi.TicketDestinationReader.Surface.*;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.QueueAction;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.shared.security.*;

class TicketDestinationReadAdapterTest {
    private final OperationsAccess access = mock(OperationsAccess.class);
    private final CurrentUserProvider current = mock(CurrentUserProvider.class);
    private final SupportRecords records = mock(SupportRecords.class);
    private final Clock clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC);
    private final TicketDestinationReadAdapter reader = new TicketDestinationReadAdapter(
            access, current, mock(PermissionCatalog.class), records, clock);
    private final UUID actor = UUID.randomUUID(), queue = UUID.randomUUID(), ticket = UUID.randomUUID(),
            msg = UUID.randomUUID(), file = UUID.randomUUID();
    private final OperationsAccess.Session session = new OperationsAccess.Session(actor, Realm.APP, "fixture");

    @Test void revokedQueueSuppressesAlreadyLocatedMessageAndCandidate() {
        when(access.currentSession()).thenReturn(session);
        when(current.requireCurrentUser()).thenReturn(new CurrentUser(actor, "staff", Realm.APP,
                Access.MANAGE, PermissionSet.all()));
        when(access.queues(session, QueueAction.VIEW)).thenReturn(Set.of(queue), Set.of());
        when(records.destination(ticket, msg, null, Set.of(queue), clock.instant()))
                .thenReturn(List.of(new SupportRecords.DestinationRow(queue, file)));
        assertThat(reader.visible(DESK, ticket, msg)).isEmpty();
    }

    @Test void ownerGetsExactCandidateButExpiredSessionGetsNothing() {
        when(access.currentSession()).thenReturn(session).thenThrow(new UnauthenticatedException());
        when(records.destination(ticket, msg, actor, Set.of(), clock.instant()))
                .thenReturn(List.of(new SupportRecords.DestinationRow(queue, file)));
        assertThat(reader.visible(LEARNER, ticket, msg).orElseThrow().candidateFileIds()).containsExactly(file);
        assertThat(reader.visible(LEARNER, ticket, msg)).isEmpty();
        verify(records).destination(ticket, msg, actor, Set.of(), clock.instant());
        verifyNoMoreInteractions(records);
    }
}
