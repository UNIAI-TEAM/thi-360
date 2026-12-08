package vn.unicom.thi360.reporting.query;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.reporting.metric.MetricSnapshotReader;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HistoricalTicketsTest {
    @Test void incompleteOrReplacedLastPageCannotReturnAFirstPage(){
        var reader=mock(MetricSnapshotReader.class);var tickets=new HistoricalTickets(reader);var from=Instant.EPOCH;
        var queue=UUID.randomUUID();var partition=UUID.randomUUID();
        var cut=new TicketReportSource.Selection(UUID.randomUUID(),new Session(UUID.randomUUID(),Realm.APP,"test"),3,
                SavedTicketReports.Cell.RESOLVED,from,from.plusSeconds(60),Map.of(queue,2L),101);
        var first=new ArrayList<MetricSnapshotReader.SupportMember>();
        for(int i=0;i<100;i++)first.add(new MetricSnapshotReader.SupportMember(new UUID(0,i),partition,UUID.randomUUID(),1,from));
        var cursor=Optional.of(first.getLast().ticketId());
        when(reader.readSupportMembers(anySet(),anyMap(),eq(Optional.empty()),eq(100)))
                .thenReturn(Optional.of(new MetricSnapshotReader.SupportPage(101,first)));
        var last=new MetricSnapshotReader.SupportMember(UUID.randomUUID(),partition,UUID.randomUUID(),2,from);
        when(reader.readSupportMembers(anySet(),anyMap(),eq(cursor),eq(100)))
                .thenReturn(Optional.of(new MetricSnapshotReader.SupportPage(101,List.of(last))))
                .thenReturn(Optional.empty()).thenReturn(Optional.of(new MetricSnapshotReader.SupportPage(101,List.of(first.getFirst()))));
        assertEquals(101,tickets.readOriginal(cut).orElseThrow().size());
        assertTrue(tickets.readOriginal(cut).isEmpty());assertTrue(tickets.readOriginal(cut).isEmpty());
        verify(reader,never()).pin(anySet(),any(),any());
    }
}
