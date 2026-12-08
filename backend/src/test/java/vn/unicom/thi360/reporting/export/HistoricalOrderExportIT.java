package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;

class HistoricalOrderExportIT extends ExportHttpFixture {
    Actor orderViewer() throws Exception {return actor("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW");}
    void restoreDetailBinding(UUID id) {
        // Simulate only the persisted shape of a pre-upgrade job in this disposable DB.
        assertEquals(1,db.update("""
            update reporting.export_job set binding=jsonb_set(jsonb_set(binding,'{grant,detail}',to_jsonb('ORDER_DETAILS'::text)),'{metric}',to_jsonb('net'::text)),
                columns='["orderId","confirmedAt","vnd"]'::jsonb where id=?
            """,id));
    }
    void preV4(UUID snap){
        assertEquals(1,db.update("update reporting.applied_snapshot set summary=jsonb_set(summary,'{result,definitionVersion}',to_jsonb('v3'::text)) where id=?",snap));
    }
    void refuse(Actor a,UUID snap,UUID key,String metric) throws Exception {
        var r=req("POST",EXPORT,a,Map.of("snapshotId",snap,"detail","ORDER_DETAILS","metric",metric),key);
        assertEquals(403,r.statusCode());var error=json.readTree(r.body());
        for(String field:List.of("jobId","rows","items","total","rowCount","columns","state")) assertFalse(error.has(field));
    }
    @Test void orderDestinationPermissionCannotElectDetailOrReadAnyCashPage() throws Exception {
        var a=orderViewer();var applied=req("POST",ROOT+"/snapshots",a,Map.of("filterVersion",1,"filter",Map.of("group","COMMERCE","fromDate","2003-01-01","toDate","2003-01-02")),null);
        assertEquals(200,applied.statusCode());var snap=UUID.fromString(json.readTree(applied.body()).required("snapshotId").asText());
        for(String metric:List.of("net","refund")) refuse(a,snap,UUID.randomUUID(),metric);
        var detail=req("POST",ROOT+"/snapshots",a,Map.of("filterVersion",1,"orderDetails",true,"filter",Map.of("group","COMMERCE","fromDate","2003-01-01","toDate","2003-01-02")),null);
        assertEquals(400,detail.statusCode());
        assertEquals(0,db.queryForObject("select count(*) from reporting.export_job where creator_id=?",Integer.class,a.id()));
    }
    @Test void retainedReadyObjectsDenyFirstStatusHeadCsvDescriptionAndReplay() throws Exception {
        var a=orderViewer();
        for(String first:List.of("status","head","csv","description","replay")){
            var cut=snapshot(a);var key=UUID.randomUUID();var id=queue(a,cut,key);
            assertTrue(jobs.runOne());assertEquals("READY",stage(id));restoreDetailBinding(id);
            if(!first.equals("csv"))preV4(cut);
            storage.put(objectKey(id),"private-legacy-sentinel".getBytes(StandardCharsets.UTF_8),"text/csv");
            assertTrue(storage.exists(objectKey(id)));clearInvocations(storage);
            if(first.equals("replay"))refuse(a,cut,key,"net");
            else{
                String url=path(id)+switch(first){case "status"->"";case "description"->"/download?format=description";default->"/download";};
                var r=req(first.equals("head")?"HEAD":"GET",url,a,null,null);
                assertEquals(403,r.statusCode());assertEquals(0,r.body().length);
                assertTrue(r.headers().firstValue("Content-Disposition").isEmpty());assertEquals(0L,r.headers().firstValueAsLong("Content-Length").orElse(0L));
            }
            denied(a,id,403);refuse(a,cut,key,"net");verify(storage,never()).get(anyString());
            assertEquals("REVOKED",stage(id));while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(id)));
        }
    }
    @Test void queuedAndRetryableHistoricalDetailCannotWriteOrPublish() throws Exception {
        var a=orderViewer();
        for(boolean retry:List.of(false,true)){
            var cut=snapshot(a);var id=queue(a,cut,UUID.randomUUID());restoreDetailBinding(id);preV4(cut);
            if(retry){
                assertEquals(1,db.update("update reporting.export_job set stage='RUNNING',retry_at=now()-interval '1 minute' where id=?",id));
                storage.put(objectKey(id),new byte[]{42},"text/csv");
            }
            clearInvocations(storage);assertTrue(jobs.runOne());assertEquals("REVOKED",stage(id));
            denied(a,id,403);verify(storage,never()).put(anyString(),any(),anyString());verify(storage,never()).get(anyString());
            while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(id)));
        }
    }
    @Test void finalPublicationChecksThePersistedBindingAfterPrivateWrite() throws Exception {
        var a=orderViewer();var cut=snapshot(a);var key=UUID.randomUUID();var id=queue(a,cut,key);
        doAnswer(i->{var result=i.callRealMethod();restoreDetailBinding(id);return result;}).when(storage).put(anyString(),any(),anyString());
        assertTrue(jobs.runOne());assertEquals("REVOKED",stage(id));assertTrue(storage.exists(objectKey(id)));
        clearInvocations(storage);denied(a,id,403);refuse(a,cut,key,"net");verify(storage,never()).get(anyString());
        while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(id)));
    }
}
