package vn.unicom.thi360.reporting.query;

import java.util.*;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.reporting.metric.MetricSnapshotReader;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;

@Component
class HistoricalTickets implements TicketReportSource {
    private final MetricSnapshotReader metrics;
    HistoricalTickets(MetricSnapshotReader metrics){this.metrics=metrics;}
    @Override public Optional<List<Member>> readOriginal(Selection s){
        if(s.distinctTickets()<0 || s.distinctTickets()>TicketDetailDisclosure.MAX_TICKETS || s.queueWatermarks().isEmpty()
                || s.queueWatermarks().size()>TicketDetailDisclosure.MAX_TEAMS)return Optional.empty();
        var feed=s.cell()==SavedTicketReports.Cell.RECEIVED?Feed.TICKET_RECEIVED:Feed.TICKET_RESOLVED;
        var cuts=new HashMap<Partition,MetricSnapshotReader.Cut>();
        s.queueWatermarks().forEach((id,mark)->{var p=new Partition(Dataset.OFFICIAL,feed,id);
            cuts.put(p,new MetricSnapshotReader.Cut(p,s.from(),s.until(),OptionalLong.of(mark)));});
        var original=Map.copyOf(cuts);var ids=new HashSet<UUID>();var rows=new ArrayList<Member>();UUID after=null;
        do {
            var page=metrics.readSupportMembers(original.keySet(),original,Optional.ofNullable(after),100);
            if(page.isEmpty() || page.get().distinctTickets()!=s.distinctTickets() || page.get().members().size()>100)return Optional.empty();
            for(var m:page.get().members()){
                if(!ids.add(m.ticketId()) || ids.size()>s.distinctTickets())return Optional.empty();
                rows.add(new Member(m.ticketId(),m.partitionId(),m.eventId(),m.importOrder(),m.occurredAt()));
                after=m.ticketId(); // METRIC cursor, never a client cursor
            }
            if(page.get().members().size()<100)break;
        }while(true);
        return ids.size()==s.distinctTickets()?Optional.of(List.copyOf(rows)):Optional.empty();
    }
}
