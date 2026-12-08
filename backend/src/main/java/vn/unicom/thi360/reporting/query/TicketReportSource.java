package vn.unicom.thi360.reporting.query;
import java.time.Instant;
import java.util.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;

/** Adapter seam. IDs are selected by authoritative saved OFFICIAL feed/queue/period cuts only. */
interface TicketReportSource {
    record Selection(UUID snapshotId,Session owner,long scopeVersion,SavedTicketReports.Cell cell,
                     Instant from,Instant until,Map<UUID,Long> queueWatermarks,long distinctTickets) {
        public Selection {queueWatermarks=Map.copyOf(queueWatermarks);}
    }
    record Member(UUID ticketId,UUID partitionId,UUID eventId,long importOrder,Instant occurredAt) {}
    Optional<List<Member>> readOriginal(Selection cut);
}
