package vn.unicom.thi360.reporting.export;

import vn.unicom.thi360.support.workflow.TicketFacts;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.reporting.metric.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.query.ReportFilter;

@TestPropertySource(properties="thi360.outbox.scheduling.enabled=false")
class TicketEpochExportIT extends ExportHttpFixture {
    @Autowired MetricFactHistory history;
    record Sample(Actor actor,UUID a,UUID b,UUID ticket,long authority,Map<String,Object> request) {}
    long authority(Actor a){return db.queryForObject("select version from identity.ops_scope_version where realm='APP' and principal_id=?",Long.class,a.id());}
    Sample sample() throws Exception {
        var actor=actor("REPORT.VIEW","REPORT.EXPORT","SUPPORT.VIEW","SUPPORT.MODIFY");var a=UUID.randomUUID();var b=UUID.randomUUID();
        db.update("update identity.ops_group_grant set group_key='SUPPORT' where principal_id=? and kind='METRIC'",actor.id());
        db.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'QUEUE',?),('APP',?,'QUEUE',?)",actor.id(),a.toString(),actor.id(),b.toString());
        var t=UUID.randomUUID();var at=Instant.parse("2018-07-01T17:01:00Z");var day=LocalDate.parse("2018-07-02");
        db.update("insert into support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at) values (?,?,?,decode('00','hex'),?,'OTHER','WEB',?)",t,UUID.randomUUID(),UUID.randomUUID().toString(),a,java.sql.Timestamp.from(at));
        var event=new AuditEventView(UUID.randomUUID(),at,null,null,List.of(),AuditActorType.SYSTEM,"support","TICKET_RECEIVED","TICKET",t.toString(),null,null,Map.of("ticketId",t,"teamId",a),null,AuditOutcome.SUCCESS,null,null,null);
        var from=day.atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant();
        var period=Optional.of(new MetricFactHistory.ConfirmedPeriod(from,from.plusSeconds(86400)));
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,a),List.of(event),period);
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,b),List.of(),period);
        return new Sample(actor,a,b,t,authority(actor),Map.of("filterVersion",1,"cell","RECEIVED","filter",Map.of("group","SUPPORT","fromDate",day.toString(),"toDate",day.toString())));
    }
    UUID snapshot(Sample s) throws Exception {
        var r=req("POST",ROOT+"/snapshots/tickets",s.actor,s.request,null);assertEquals(200,r.statusCode());return UUID.fromString(json.readTree(r.body()).required("snapshotId").asText());
    }
    UUID queueTicket(Sample s,UUID snap,UUID key) throws Exception{
        var r=req("POST",EXPORT,s.actor,Map.of("snapshotId",snap,"detail","TICKET_DETAILS"),key);assertEquals(202,r.statusCode());return UUID.fromString(json.readTree(r.body()).required("jobId").asText());
    }
    void roundTrip(Sample s) throws Exception{
        long epoch=0;
        for(var q:List.of(s.b,s.a)){
            var prev=TicketFacts.of(db,s.ticket);assertEquals(epoch,prev.scopeVersion());
            var moved=req("POST","/api/v1/admin/support/tickets/"+s.ticket+"/transfers",s.actor,Map.of("expectedVersion",prev.ticketVersion(),"destinationQueueId",q,"reason","fixture transfer"),null);
            assertEquals(200,moved.statusCode());var now=TicketFacts.of(db,s.ticket);
            assertEquals(q,now.queueId());assertEquals(++epoch,now.scopeVersion());assertEquals(s.authority,authority(s.actor));
        }
        assertEquals(2,db.queryForObject("select count(*) from shared.outbox_event where topic='audit' and payload->>'targetId'=? and payload->>'action'='TICKET_TRANSFERRED' and processed_at is null",Integer.class,s.ticket.toString()));
    }
    void positive(Sample s,UUID id) throws Exception{
        assertEquals("READY",stage(id));var r=req("GET",path(id)+"/download",s.actor,null,null);assertEquals(200,r.statusCode());
        assertEquals("metric,businessDate\r\nRECEIVED,2018-07-02\r\n",new String(r.body(),StandardCharsets.UTF_8));
        assertArrayEquals(r.body(),req("GET",path(id)+"/download",s.actor,null,null).body());
        var m=req("GET",path(id)+"/download?format=description",s.actor,null,null);assertEquals(200,m.statusCode());
        var meta=json.readTree(m.body());
        for(var privateId:List.of(s.ticket,s.a,s.b,s.actor.id()))assertFalse(meta.toString().contains(privateId.toString()));
        var read=req("GET",ROOT+"/snapshots/"+meta.required("snapshotId").asText(),s.actor,null,null);
        assertEquals(200,read.statusCode());var summary=json.readTree(read.body());
        assertEquals(summary.required("filter"),meta.required("filter"));
        assertEquals(summary.required("asOf"),meta.required("asOf"));
        var marks=meta.required("watermarks");assertEquals(2,marks.size());
        for(var key:List.of("TICKET_RECEIVED:1","TICKET_RECEIVED:2")) {
            assertTrue(summary.required("watermarks").required(key).required("watermark").asLong()>0);
            assertEquals(summary.required("watermarks").required(key),marks.required(key));
        }
        assertEquals(ReportFilter.ZONE,meta.required("zone").asText());
        assertEquals("TICKET_DETAILS",meta.required("level").asText());
        assertEquals("RECEIVED",meta.required("metric").asText());
        assertEquals("ticket",meta.required("unit").asText());assertFalse(meta.has("currency"));
        assertEquals(1,meta.required("rowCount").intValue());assertFalse(meta.has("totals"));
    }
    void fresh(Sample s,UUID old) throws Exception{
        var id=queueTicket(s,snapshot(s),UUID.randomUUID());assertNotEquals(old,id);assertTrue(jobs.runOne());positive(s,id);denied(s.actor,old,403);
    }
    @Test void roundTripAfterPrivateWriteDeniesLockedReady() throws Exception{
        var s=sample();var id=queueTicket(s,snapshot(s),UUID.randomUUID());
        doAnswer(i->{var r=i.callRealMethod();roundTrip(s);return r;}).doCallRealMethod().when(storage).put(anyString(),any(),anyString());
        assertTrue(jobs.runOne());assertEquals("REVOKED",stage(id));assertTrue(storage.exists(objectKey(id)));
        clearInvocations(storage);denied(s.actor,id,403);verify(storage,never()).get(anyString());
        while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(id)));fresh(s,id);
    }
    @Test void roundTripAfterReadyRefusesOldDownloadAndReplay() throws Exception{
        var s=sample();var cut=snapshot(s);var key=UUID.randomUUID();var id=queueTicket(s,cut,key);
        assertTrue(jobs.runOne());positive(s,id);denied(owner(),id,404);roundTrip(s);clearInvocations(storage);
        var r=req("GET",path(id)+"/download",s.actor,null,null);assertEquals(403,r.statusCode());assertEquals(0,r.body().length);
        denied(s.actor,id,403);assertEquals(403,req("POST",EXPORT,s.actor,Map.of("snapshotId",cut,"detail","TICKET_DETAILS"),key).statusCode());
        verify(storage,never()).get(anyString());assertTrue(storage.exists(objectKey(id)));while(jobs.cleanOne()){}fresh(s,id);
    }
}
