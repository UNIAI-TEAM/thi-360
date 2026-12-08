package vn.unicom.thi360.audit.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.TicketScopeLookup;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Edge;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Origin;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Page;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowSource.Action;

class WorkflowEvidenceReaderTests {
    final OperationsAccess access = mock(OperationsAccess.class);
    final TicketScopeLookup scopes = mock(TicketScopeLookup.class);
    final SupportWorkflowSource source = mock(SupportWorkflowSource.class);
    final SupportWorkflowGraph graph = mock(SupportWorkflowGraph.class);
    final WorkflowEvidenceReader reader = new WorkflowEvidenceReader(access, scopes, source, graph);
    final UUID ticket = id(), queue = id(), owner = id(), change = id(), incident = id();
    final OperationsAccess.Session viewer = new OperationsAccess.Session(id(), Realm.APP, "fixture");
    final Instant receipt = Instant.EPOCH, response = receipt.plusSeconds(10), due = receipt.plusSeconds(30),
            close = receipt.plusSeconds(90);

    WorkflowEvidenceReaderTests() {
        when(access.currentSession()).thenReturn(viewer);
        when(access.queues(viewer, OperationsAccess.QueueAction.VIEW)).thenReturn(Set.of(queue));
        when(scopes.lookup(Set.of(ticket))).thenReturn(Map.of(ticket, new TicketScopeLookup.TicketBinding(queue, owner)));
    }

    @Test
    void unlinkUsesTheAffectedIncidentOnTheExactChangeAfterDestinationAuthorization() {
        when(source.changes(Set.of(change))).thenReturn(Map.of(change, change(ticket, Action.UNLINK, incident)));
        when(graph.visibleChanges(Set.of(change))).thenReturn(Map.of(change, new Edge(change, Action.UNLINK, ticket, incident,response)));
        when(graph.visibleIncidents(Set.of(incident))).thenReturn(Set.of(incident));
        assertThat(reader.incidentAtChange(ticket, change)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                new WorkflowEvidenceReader.IncidentLink(change, 4, Action.UNLINK, incident,response)));
    }

    @Test
    void ticketMembershipAloneDoesNotReadOrDiscloseAnIncident() {
        when(graph.visibleChanges(Set.of(change))).thenReturn(Map.of(change, new Edge(change, Action.LINK, ticket, null,response)));
        assertThat(reader.incidentAtChange(ticket, change)).isEqualTo(new WorkflowEvidenceReader.Read.Restricted<>());
        verifyNoInteractions(source);
    }

    @Test
    void changedQueueStopsBeforeTheWorkflowSourceAndOtherTicketsCannotSupplyTheEdge() {
        when(graph.visibleChanges(Set.of(change))).thenReturn(Map.of(change, new Edge(change, Action.UNLINK, ticket, incident,response)));
        when(graph.visibleIncidents(Set.of(incident))).thenReturn(Set.of(incident));
        when(source.changes(Set.of(change))).thenReturn(Map.of(change, change(id(), Action.UNLINK, incident)));
        assertThat(reader.incidentAtChange(ticket, change)).isEqualTo(new WorkflowEvidenceReader.Read.MissingSource<>());
    }

    @Test
    void receiptIsNotAnIncidentEdgeAndMissingUnlinkIdCannotBeReconstructed() {
        when(graph.visibleChanges(Set.of(change)))
                .thenReturn(Map.of(change, new Edge(change, Action.CHANNEL_RECEIPT, ticket, null,receipt)))
                .thenReturn(Map.of(change, new Edge(change, Action.UNLINK, ticket, incident,response)));
        when(graph.visibleIncidents(Set.of(incident))).thenReturn(Set.of(incident));
        when(source.changes(Set.of(change))).thenReturn(Map.of(change, change(ticket, Action.UNLINK, null)));
        assertThat(reader.incidentAtChange(ticket, change)).isEqualTo(new WorkflowEvidenceReader.Read.NotApplicable<>());
        assertThat(reader.incidentAtChange(ticket, change)).isEqualTo(new WorkflowEvidenceReader.Read.MissingSource<>());
    }

    @Test
    void paginationUsesOnlyVisibleContinuationAndChecksIncidentVisibilityInReverse() {
        var first = new Edge(id(), Action.LINK, ticket, incident,close);
        var hidden = new Edge(id(), Action.UNLINK, ticket, null,due);
        var last = new Edge(id(), Action.UNLINK, ticket, incident,response);
        when(graph.visibleChanges(Set.of(first.changeId()))).thenReturn(Map.of(first.changeId(),first));
        when(graph.visibleChanges(Set.of(hidden.changeId()))).thenReturn(Map.of(hidden.changeId(),hidden));
        when(graph.page(Origin.TICKET, ticket, null, 1)).thenReturn(new Page(List.of(hidden), hidden.changeId()));
        when(graph.page(Origin.TICKET, ticket, hidden.changeId(), 1)).thenReturn(new Page(List.of(first), first.changeId()));
        when(graph.page(Origin.TICKET, ticket, first.changeId(), 1)).thenReturn(new Page(List.of(last), null));
        assertThat(reader.edges(Origin.TICKET, ticket, null, 1)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                new WorkflowEvidenceReader.Edges(List.of(first), true, first.changeId())));
        assertThat(reader.edges(Origin.TICKET, ticket, first.changeId(), 1)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                new WorkflowEvidenceReader.Edges(List.of(last), false, null)));
        assertThat(reader.edges(Origin.TICKET, ticket, hidden.changeId(), 1)).isEqualTo(new WorkflowEvidenceReader.Read.Restricted<>());
        assertThat(reader.edges(Origin.INCIDENT, incident, null, 1)).isEqualTo(new WorkflowEvidenceReader.Read.Restricted<>());
        when(graph.visibleIncidents(Set.of(incident))).thenReturn(Set.of(incident));
        when(graph.page(Origin.INCIDENT, incident, null, 1)).thenReturn(new Page(List.of(last), null));
        assertThat(reader.edges(Origin.INCIDENT, incident, null, 1)).isEqualTo(new WorkflowEvidenceReader.Read.Present<>(
                new WorkflowEvidenceReader.Edges(List.of(last), false, null)));
    }

    @Test
    void eventBindingUsesTheExactActionAndHandlesIncidentCreationSeparately() {
        assertThat(EventWorkflowBindingReader.binding("TICKET", ticket, "TICKET_LINKED", "TICKET_LINKED:" + change))
                .contains(new EventWorkflowBindingReader.Binding.TicketChange(ticket, change));
        assertThat(EventWorkflowBindingReader.binding("TICKET", ticket, "TICKET_LINKED", "TICKET_ASSIGNED:" + change)).isEmpty();
        assertThat(EventWorkflowBindingReader.binding("INCIDENT", incident, "INCIDENT_CREATED", "INCIDENT_CREATED:" + incident))
                .contains(new EventWorkflowBindingReader.Binding.IncidentCreation(incident));
        assertThat(EventWorkflowBindingReader.binding("INCIDENT", incident, "INCIDENT_CREATED", "INCIDENT_CREATED:" + change))
                .isEmpty();
    }

    private SupportWorkflowSource.Change change(UUID ticketId, Action action, UUID incidentId) {
        return new SupportWorkflowSource.Change(change, ticketId, 4, 2, action, queue, incidentId, response);
    }

    private static UUID id() {
        return UUID.randomUUID();
    }
}
