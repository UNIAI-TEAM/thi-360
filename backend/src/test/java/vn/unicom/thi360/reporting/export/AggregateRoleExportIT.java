package vn.unicom.thi360.reporting.export;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AggregateRoleExportIT extends ExportHttpFixture {
    private record Sample(Actor owner,String name,String password,UUID team,UUID incident,UUID ticket) {}
    private Sample sample() throws Exception {

            String name="totals."+UUID.randomUUID(),password="Q7!"+UUID.randomUUID();
            var a=actorWithLogin(name,password,"REPORT.VIEW","REPORT.EXPORT");var team=UUID.randomUUID();
            db.update("UPDATE identity.ops_group_grant SET group_key='SUPPORT' WHERE principal_id=? AND realm='APP' AND kind='METRIC' AND group_key='COMMERCE'",a.id());
            db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'QUEUE',?)",a.id(),team.toString());
            assertEquals(Set.of("REPORT.VIEW","REPORT.EXPORT"),Set.copyOf(db.queryForList("SELECT p.code FROM identity.role_permission rp JOIN identity.permission p ON p.id=rp.permission_id WHERE rp.role_id=?",String.class,a.role())));
            var incident=UUID.randomUUID();var ticket=UUID.randomUUID();
            db.update("INSERT INTO support.incident(id,queue_id,created_by,creator_realm,created_at,title) VALUES (?,?,?,'APP',timestamptz '2019-05-11 06:00:00+00','fixture')",incident,team,a.id());
            db.update("INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at,incident_id) VALUES (?,?,?,decode('00','hex'),?,'OTHER','WEB',now(),?)",ticket,UUID.randomUUID(),ticket.toString(),team,incident);
            return new Sample(a,name,password,team,incident,ticket);

    }
    private Map<String,Object> filter(String day){return Map.of("group","SUPPORT","fromDate",day,"toDate",day);}
    @Test void aggregateOwnerCompletesAndDownloadsOriginalPositiveCsvWithoutSupportView() throws Exception {
        var f=sample();var a=f.owner();var applied=snapshot(a,filter("2019-05-11"));
        assertEquals(1L,applied.at("/totals/incidents").required("value").longValue());
        var cut=UUID.fromString(applied.required("snapshotId").asText());var key=UUID.randomUUID();
        var id=queue(a,cut,key);assertEquals(id,queue(a,cut,key));assertTrue(jobs.runOne());assertEquals("READY",stage(id));
        var status=req("GET",path(id),a,null,null);assertEquals(200,status.statusCode());
        var state=json.readTree(status.body());
        assertEquals(Duration.ofHours(24),Duration.between(Instant.parse(state.required("readyAt").asText()),Instant.parse(state.required("expiresAt").asText())));
        var url=path(id)+"/download";var csv=req("GET",url,a,null,null);assertEquals(200,csv.statusCode());
        var text=new String(csv.body(),StandardCharsets.UTF_8);var lines=text.lines().toList();assertEquals(2,lines.size());
        var columns=Arrays.asList(lines.getFirst().split(","));assertTrue(columns.contains("incidents"));
        assertEquals("1",lines.getLast().split(",",-1)[columns.indexOf("incidents")]);
        var meta=req("GET",url+"?format=description",a,null,null);assertEquals(200,meta.statusCode());
        assertEquals(cut.toString(),json.readTree(meta.body()).required("snapshotId").asText());
        for(var privateId:List.of(f.team(),f.ticket(),f.incident())) {
            assertFalse(text.contains(privateId.toString()));assertFalse(new String(meta.body(),StandardCharsets.UTF_8).contains(privateId.toString()));
        }
        var next=login(a.id(),a.role(),f.name(),f.password());denied(next,id,404);
        var repeat=req("GET",url,a,null,null);assertEquals(200,repeat.statusCode());assertArrayEquals(csv.body(),repeat.body());
        assertEquals(1,db.update("DELETE FROM identity.ops_group_grant WHERE principal_id=? AND kind='QUEUE' AND group_key=?",a.id(),f.team().toString()));
        denied(a,id,403);assertEquals("REVOKED",stage(id));while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(id)));
    }
    @Test void aggregateGrantDoesNotAuthorizeIncidentOrOrderDetail() throws Exception {
        var f=sample();var cut=snapshot(f.owner(),filter("2019-05-11"));
        assertEquals(1L,cut.at("/totals/incidents").required("value").longValue());
        assertEquals(403,req("GET","/api/v1/admin/support/incidents/"+f.incident(),f.owner(),null,null).statusCode());
        var r=req("POST",EXPORT,f.owner(),Map.of("snapshotId",cut.required("snapshotId").asText(),"detail","ORDER_DETAILS","metric","incidents"),UUID.randomUUID());
        assertEquals(403,r.statusCode());assertFalse(json.readTree(r.body()).has("jobId"));assertNoJob(f.owner());
    }
    @Test void ongoingPeriodReturnsConfirmedZeroWhenNoMatchingIncidentsExist() throws Exception {
        var f=sample();var cut=snapshot(f.owner(),filter(LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).toString()));
        assertEquals("CONFIRMED_ZERO",cut.at("/totals/incidents/availability").asText());
        assertEquals(0L,cut.at("/totals/incidents/value").longValue());
        assertTrue(cut.at("/asOf").isTextual());
        var id=UUID.fromString(cut.required("snapshotId").asText());
        var job=queue(f.owner(),id,UUID.randomUUID());
        assertTrue(jobs.runOne());
        assertEquals("READY",stage(job));
        var csv=req("GET",path(job)+"/download",f.owner(),null,null);
        assertEquals(200,csv.statusCode());
        var lines=new String(csv.body(),StandardCharsets.UTF_8).lines().toList();
        assertEquals(2,lines.size());
        var columns=Arrays.asList(lines.getFirst().split(","));
        assertEquals("0",lines.getLast().split(",",-1)[columns.indexOf("incidents")]);
    }
    private void assertNoJob(Actor a){
        assertEquals(0L,db.queryForObject("select count(*) from reporting.export_job where creator_id=?",Long.class,a.id()));
        verify(storage,never()).put(anyString(),any(),anyString());verify(storage,never()).get(anyString());
    }
}

