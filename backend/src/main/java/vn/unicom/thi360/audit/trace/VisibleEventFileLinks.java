package vn.unicom.thi360.audit.trace;

import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations;
import vn.unicom.thi360.support.evidence.spi.CurrentFileDestinations.Surface;
import vn.unicom.thi360.support.spi.TicketDestinationReader;

@Service
class VisibleEventFileLinks {
    record Link(UUID messageId, UUID fileId) {}
    private final OperationsAccess access;
    private final EventWorkflowBindingReader bindings;
    private final ObjectProvider<CurrentFileDestinations> files;
    private final ObjectProvider<TicketDestinationReader> messages;

    VisibleEventFileLinks(OperationsAccess access, EventWorkflowBindingReader bindings,
            ObjectProvider<CurrentFileDestinations> files, ObjectProvider<TicketDestinationReader> messages) {
        this.access = access;
        this.bindings = bindings;
        this.files = files;
        this.messages = messages;
    }

    List<Link> desk(AuditEventSummary row, UUID ticket) {
        if (!"support".equals(row.module()) || !"TICKET".equals(row.targetType())
                || !ticket.toString().equals(row.targetId()) || !("TICKET_RECEIVED".equals(row.action())
                || "TICKET_SUPPLEMENTED".equals(row.action()))) return List.of();
        try {
            var session = access.currentSession();
            // byEvent repeats the origin permission check and matches the exact canonical transition.
            var witness = bindings.byEvent(row.id()).orElse(null);
            if (!(witness instanceof EventWorkflowBindingReader.Binding.TicketChange message)
                    || !ticket.equals(message.ticketId())) return List.of();
            var sup = messages.getIfUnique();
            var file = files.getIfUnique();
            if (sup == null || file == null) return List.of();
            UUID mid = message.changeId();
            var destination = sup.visible(TicketDestinationReader.Surface.DESK, ticket, mid).orElse(null);
            if (destination == null || !ticket.equals(destination.ticketId()) || !mid.equals(destination.messageId()))
                return List.of();
            var candidates = new LinkedHashSet<>(destination.candidateFileIds());
            if (candidates.isEmpty() || candidates.size() > CurrentFileDestinations.MAX_FILES) return List.of();
            var ids = Set.copyOf(candidates);
            var resolved = file.resolve(session, Surface.DESK, ids);
            var links = resolved.stream().filter(b -> ticket.equals(b.ticketId()) && mid.equals(b.messageId())
                    && ids.contains(b.fileId())).map(b -> new Link(mid, b.fileId())).distinct()
                    .sorted(Comparator.comparing(Link::fileId)).toList();
            return session.equals(access.currentSession()) ? links : List.of();
        } catch (RuntimeException unavailable) {
            return List.of();
        }
    }
}
