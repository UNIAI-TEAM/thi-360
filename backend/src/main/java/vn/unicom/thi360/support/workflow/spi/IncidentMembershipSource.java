package vn.unicom.thi360.support.workflow.spi;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Trusted reporting input; the report owner authorizes the team selection and any disclosure. */
public interface IncidentMembershipSource {
    enum Kind {
        BASELINE,
        LINK,
        UNLINK,
        MOVE
    }

    record Cut(
            UUID epoch,
            Instant coveredFrom,
            long bootstrapThrough,
            long through,
            Instant capturedAt,
            Set<UUID> teams) {
        public Cut {
            teams = Set.copyOf(teams);
        }
    }

    record Fact(
            long position,
            UUID incidentId,
            Instant incidentCreatedAt,
            UUID ticketId,
            long ticketVersion,
            Kind kind,
            UUID beforeQueue,
            UUID afterQueue,
            Instant effectiveAt,
            Instant recordedAt) {}

    record Page(List<Fact> facts, long scannedThrough) {}

    /**
     * Certifies state only from the bootstrap onward. Empty incident origin queues confer no
     * membership.
     */
    Cut capture(Set<UUID> authorizedTeams);

    /**
     * Replay from zero to initialize. A completed empty page certifies no matching changes through
     * the cut.
     */
    Page read(Cut cut, long afterExclusive, int limit);
}
