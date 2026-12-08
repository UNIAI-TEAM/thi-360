package vn.unicom.thi360.identity;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Import;
import org.springframework.web.bind.annotation.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.IncidentMembershipSnapshotReader;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.api.ForbiddenException;

@Import(ReportOnlyIncidentEvidenceIT.Endpoint.class)
class ReportOnlyIncidentEvidenceIT extends OperationsAccessFixture {
    @Autowired IncidentMembershipSnapshotReader snapshots;
    @Autowired Endpoint endpoint;

    @TestComponent @RestController
    static class Endpoint {
        final IncidentReportEvidence evidence;
        final Map<UUID,Selection> selections = new ConcurrentHashMap<>();
        final Map<UUID,ReadReceipt> receipts = new ConcurrentHashMap<>();
        Endpoint(IncidentReportEvidence evidence) { this.evidence=evidence; }
        @GetMapping(ROOT+"/receipt/{key}/{operation}")
        String execute(@PathVariable UUID key,@PathVariable String operation) {
            var selection=selections.get(key);
            if (operation.equals("pin")) return evidence.pin(selection).map(r -> {
                receipts.put(key,r); return "PINNED";
            }).orElse("UNAVAILABLE");
            var reading=evidence.read(selection,receipts.get(key));
            return reading.counts().map(c -> Long.toString(c.distinctIds())).orElse("UNAVAILABLE");
        }
    }

    @Test
    void reportOnlyOwnerPinsPositiveWithoutExportOrTicketRightsAndOtherReaderCannotReopen() throws Exception {
        UUID team=UUID.randomUUID();
        var owner=reader(team);
        var other=reader(team);
        UUID inc=UUID.randomUUID(), ticket=UUID.randomUUID();
        jdbc.update("INSERT INTO support.incident(id,queue_id,created_by,creator_realm,created_at,title) VALUES(?,?,?,'APP',now(),'Fixture')",inc,team,owner.id());
        jdbc.update("INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,version,received_at,incident_id) VALUES(?,?,?,decode('00','hex'),?,'OTHER','WEB',0,now(),?)",
                ticket,owner.id(),ticket.toString(),team,inc);
        var s=selection(team);
        var key=store(s);
        assertThatThrownBy(() -> access.authorizeExport(owner.session(),s.groups(),s.detail())).isInstanceOf(ForbiddenException.class);
        assertThatThrownBy(() -> access.queues(owner.session(),QueueAction.VIEW)).isInstanceOf(ForbiddenException.class);
        expect(owner,key,"pin","PINNED");
        expect(owner,key,"read","1");
        expect(other,key,"read","UNAVAILABLE");
        jdbc.update("DELETE FROM identity.ops_group_grant WHERE principal_id=? AND kind='QUEUE'",owner.id());
        expect(owner,key,"read","UNAVAILABLE");
    }

    @Test
    void rejectsUnownedQueueMissingGroupAndDetailOrPeriodMismatchBeforePin() throws Exception {
        UUID team=UUID.randomUUID();
        var s=selection(team);
        var owner=reader(team);
        expect(reader(UUID.randomUUID()),store(s),"pin","UNAVAILABLE");
        var noView=actor("SUPPORT.VIEW");
        group(noView,"METRIC","SUPPORT"); group(noView,"QUEUE",team.toString());
        expect(noView,store(s),"pin","UNAVAILABLE");
        expect(owner,store(new Selection(Set.of(MetricGroup.SUPPORT,MetricGroup.COMMERCE),s.detail(),s.teams(),s.dataset(),s.from(),s.until(),s.snapshotId())),"pin","UNAVAILABLE");
        expect(owner,store(new Selection(s.groups(),ReportDetail.ORDER_DETAILS,s.teams(),s.dataset(),s.from(),s.until(),s.snapshotId())),"pin","UNAVAILABLE");
        expect(owner,store(new Selection(s.groups(),s.detail(),s.teams(),s.dataset(),s.from().plusSeconds(1),s.until(),s.snapshotId())),"pin","UNAVAILABLE");
    }

    @Test
    void genuineZeroRequiresOriginalCutAndGrantRevisionOnEveryRead() throws Exception {
        UUID team=UUID.randomUUID();
        var owner=reader(team);
        var s=selection(team);
        UUID key=store(s);
        expect(owner,key,"pin","PINNED");
        expect(owner,key,"read","0");
        var different=selection(team);
        endpoint.selections.put(key,different);
        expect(owner,key,"read","UNAVAILABLE");
        endpoint.selections.put(key,s);
        jdbc.update("UPDATE reporting.incident_membership_snapshot SET source_through=source_through+1 WHERE id=?",s.snapshotId());
        expect(owner,key,"read","UNAVAILABLE");
        var otherKey=store(different);
        expect(owner,otherKey,"pin","PINNED");
        group(owner,"QUEUE",UUID.randomUUID().toString());
        expect(owner,otherKey,"read","UNAVAILABLE");
    }

    private Actor reader(UUID team) throws Exception {
        var a=actor("REPORT.VIEW"); group(a,"METRIC","SUPPORT"); group(a,"QUEUE",team.toString()); return a;
    }
    private Selection selection(UUID team) {
        var until=jdbc.queryForObject("SELECT statement_timestamp()",Timestamp.class).toInstant();
        var teams=Set.of(team);
        var id=snapshots.capture(Dataset.OFFICIAL,teams,Instant.EPOCH,until).orElseThrow();
        return new Selection(Set.of(MetricGroup.SUPPORT),ReportDetail.TOTALS,teams,Dataset.OFFICIAL,Instant.EPOCH,until,id);
    }
    private UUID store(Selection s) { var key=UUID.randomUUID(); endpoint.selections.put(key,s); return key; }
    private void expect(Actor a,UUID key,String op,String expected) throws Exception {
        request(a,"/receipt/"+key+"/"+op).andExpect(status().isOk()).andExpect(content().string(expected));
    }
}
