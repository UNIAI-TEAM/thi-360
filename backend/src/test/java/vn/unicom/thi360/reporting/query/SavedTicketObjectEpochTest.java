package vn.unicom.thi360.reporting.query;

import java.util.*;
import java.time.Instant;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;
import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.query.TicketReportSource.*;

class SavedTicketObjectEpochTest {
    @Test void receiptRoundTripKeepsEpochButWireContainsOnlyMetricAndBusinessDate() throws Exception {
        var from=Instant.parse("2026-01-01T16:59:00Z");var owner=new Session(UUID.randomUUID(),Realm.APP,"saved-session");var queue=UUID.randomUUID();
        var s=new Selection(UUID.randomUUID(),owner,8,SavedTicketReports.Cell.RECEIVED,from,from.plusSeconds(3600),Map.of(queue,12L),2);
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        var rows=List.of(new Member(a,queue,UUID.randomUUID(),2L,from),new Member(b,queue,UUID.randomUUID(),2L,from.plusSeconds(120)));
        var flow=new TicketDetailDisclosure.Receipt(owner,8,Set.of(queue),Map.of(a,new TicketDetailDisclosure.Row(queue,0),b,new TicketDetailDisclosure.Row(queue,2)));
        var cursors=Map.of(a,UUID.randomUUID(),b,UUID.randomUUID());var json=new ObjectMapper().findAndRegisterModules();
        var r=new SavedTicketReportService.Receipt(1,s,rows,cursors,flow);
        var saved=json.readValue(json.writeValueAsBytes(r),SavedTicketReportService.Receipt.class);
        SavedTicketReportService.validate(saved);assertEquals(2,saved.flowProof().rows().get(b).scopeVersion());
        var page=SavedTicketReportService.slice(saved,null,1);
        assertEquals(2,page.total());assertEquals("2026-01-01",page.items().getFirst().businessDate().toString());
        var tail=SavedTicketReportService.slice(saved,page.nextCursor(),1);assertEquals("2026-01-02",tail.items().getFirst().businessDate().toString());
        var wire=json.valueToTree(page).required("items").get(0);assertEquals(2,wire.size());assertTrue(wire.has("metric") && wire.has("businessDate"));
        assertThrows(ForbiddenException.class,()->SavedTicketReportService.slice(saved,UUID.randomUUID(),1));
        assertThrows(ReportSnapshotExpiredException.class,()->SavedTicketReportService.validate(new SavedTicketReportService.Receipt(1,s,List.of(rows.getFirst()),cursors,flow)));
    }
}
