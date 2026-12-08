package vn.unicom.thi360.support.spi;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** In-process navigation probe. Never grants access to a file or an audit event. */
public interface TicketDestinationReader {
    enum Surface { DESK, LEARNER }

    /** A null messageId selects the ticket itself. File IDs are SUP links, not file grants. */
    record Destination(UUID ticketId, UUID messageId, List<UUID> candidateFileIds) {
        public Destination {
            candidateFileIds = List.copyOf(candidateFileIds);
        }
    }

    Optional<Destination> visible(Surface surface, UUID ticketId, UUID messageId);
}
