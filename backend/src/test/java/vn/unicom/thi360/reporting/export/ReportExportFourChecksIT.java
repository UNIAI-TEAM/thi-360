package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.shared.security.SessionStore;

class ReportExportFourChecksIT extends ExportHttpFixture {
    @Autowired SessionStore sessions;
    @Test void viewOnlyCannotCreateExportFromOwnCurrentScopeSnapshot() throws Exception {
        var viewer=actor("REPORT.VIEW");
        var cut=snapshot(viewer,Map.of("group","COMMERCE","fromDate","2003-01-01","toDate","2003-01-02"));
        long current=db.queryForObject("""
                SELECT version FROM identity.ops_scope_version WHERE realm='APP' AND principal_id=?
                """,Long.class,viewer.id());
        assertEquals(current,cut.required("scopeVersion").longValue());

        clearInvocations(storage);
        var response=req("POST",EXPORT,viewer,Map.of("snapshotId",cut.required("snapshotId").asText(),"detail","TOTALS"),UUID.randomUUID());
        assertEquals(403,response.statusCode());
        assertEquals(0L,db.queryForObject("SELECT count(*) FROM reporting.export_job WHERE creator_id=?",Long.class,viewer.id()));
        verifyNoInteractions(storage);
    }
    @Test void simultaneousRetriesShareOnePersistedSelectionAndPrivateObject() throws Exception {
        var owner=owner(); var cut=snapshot(owner); var key=UUID.randomUUID();
        var start=new CyclicBarrier(2);
        Callable<UUID> retry=()->{start.await(10,TimeUnit.SECONDS); return queue(owner,cut,key);};
        UUID id;
        try (var pool=Executors.newFixedThreadPool(2)) {
            var first=pool.submit(retry); var second=pool.submit(retry);
            id=first.get(40,TimeUnit.SECONDS); assertEquals(id,second.get(40,TimeUnit.SECONDS));
        }
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM reporting.export_job WHERE creator_id=? AND request_key=?",
                Long.class,owner.id(),key));
        assertTrue(jobs.runOne()); assertEquals("READY",stage(id));
        assertEquals(id,queue(owner,cut,key));
        assertEquals(200,req("GET",path(id)+"/download",owner,null,null).statusCode());
        verify(storage,times(1)).put(eq(objectKey(id)),any(),anyString());
    }
    private void invalidate(UUID snapshot) {
        assertEquals(1,db.update("UPDATE reporting.applied_snapshot SET invalidated_at=now() WHERE id=? AND invalidated_at IS NULL",snapshot));
    }
    @Test void typedSnapshotExpiryBlocksCreationRetiresQueuedAndReadyJobsAndRequiresReapply() throws Exception {
        var a=owner(); var before=snapshot(a); invalidate(before);
        var create=req("POST",EXPORT,a,Map.of("snapshotId",before,"detail","TOTALS"),UUID.randomUUID());
        assertEquals(410,create.statusCode()); assertEquals("REAPPLY",json.readTree(create.body()).required("nextAction").asText());
        var queuedCut=snapshot(a); var queued=queue(a,queuedCut,UUID.randomUUID()); invalidate(queuedCut);
        assertTrue(jobs.runOne()); assertEquals("EXPIRED",stage(queued)); verify(storage,never()).put(anyString(),any(),anyString());
        var readyCut=snapshot(a); var ready=queue(a,readyCut,UUID.randomUUID()); assertTrue(jobs.runOne());
        assertTrue(storage.exists(objectKey(ready))); invalidate(readyCut); clearInvocations(storage);
        denied(owner(),ready,404);
        for (var id:List.of(queued,ready)) for (var method:List.of("HEAD","GET"))
            for (var suffix:List.of("","/download","/download?format=description")) {
                var r=req(method,path(id)+suffix,a,null,null);
                assertEquals(410,r.statusCode()); assertTrue(r.headers().firstValue("Content-Disposition").isEmpty());
                if (method.equals("HEAD")) assertEquals(0,r.body().length);
                else {
                    var error=json.readTree(r.body());
                    assertEquals("REPORT_SNAPSHOT_EXPIRED",error.required("code").asText());
                    assertEquals("REAPPLY",error.required("nextAction").asText());
                    for (var field:List.of("jobId","snapshotId","rows","rowCount","columns","watermarks","filter"))
                        assertFalse(error.has(field));
                }
            }
        verify(storage,never()).get(anyString()); assertEquals("EXPIRED",stage(ready));
        while(jobs.cleanOne()) {} assertFalse(storage.exists(objectKey(ready)));
    }
    @Test void invalidationAfterPhysicalWritePreventsReadyAndCleansTemporaryObject() throws Exception {
        var a=owner(); var cut=snapshot(a); var id=queue(a,cut,UUID.randomUUID());
        doAnswer(i->{
            i.callRealMethod();
            CompletableFuture.runAsync(()->invalidate(cut)).get(25,TimeUnit.SECONDS);
            return null;
        }).when(storage).put(anyString(),any(),anyString());
        assertTrue(jobs.runOne()); assertEquals("EXPIRED",stage(id));
        assertEquals(410,req("GET",path(id)+"/download",a,null,null).statusCode());
        verify(storage,never()).get(anyString()); while(jobs.cleanOne()) {} assertFalse(storage.exists(objectKey(id)));
    }
    @Test void createNeedsBothPermissionsAndNeverBindsClientAuthority() throws Exception {
        var full=owner(); var snap=snapshot(full);
        for (var p:List.of("REPORT.VIEW","REPORT.EXPORT")) {
            remove(full,p);
            assertEquals(403,req("POST",EXPORT,full,Map.of("snapshotId",snap,"detail","TOTALS"),UUID.randomUUID()).statusCode());
            grant(full.role(),p);
            snap=snapshot(full);
        }
        assertEquals(403,req("POST",EXPORT,full,Map.of("snapshotId",snap,"detail","ORDER_DETAILS","metric","net"),UUID.randomUUID()).statusCode());
        assertTrue(req("POST",EXPORT,full,Map.of("snapshotId",snap,"detail","TOTALS","grant",Map.of()),UUID.randomUUID()).statusCode()/100==4);
        var id=queue(full,snap,UUID.randomUUID());
        sessions.deleteAllSessions(full.id()); assertTrue(jobs.runOne()); assertEquals("REVOKED",stage(id));
        verify(storage,never()).put(anyString(),any(),anyString());
    }

    @Test void changeAndRestoreBeforeReadyDiscardsEntirePrivateObject() throws Exception {
        var a=owner(); var id=queue(a,snapshot(a),UUID.randomUUID());
        var staged=new CountDownLatch(1); var resume=new CountDownLatch(1);
        doAnswer(i->{i.callRealMethod(); staged.countDown(); assertTrue(resume.await(25,TimeUnit.SECONDS)); return null;})
                .when(storage).put(anyString(),any(),anyString());
        var run=CompletableFuture.supplyAsync(jobs::runOne);
        try {assertTrue(staged.await(25,TimeUnit.SECONDS)); remove(a,"REPORT.VIEW"); grant(a.role(),"REPORT.VIEW");}
        finally {resume.countDown();}
        assertTrue(run.get(25,TimeUnit.SECONDS)); assertEquals("REVOKED",stage(id));
        denied(a,id,403); verify(storage,never()).get(anyString());
        while (jobs.cleanOne()) {}
        assertFalse(storage.exists(objectKey(id)));
    }
    @Test void reusedUrlRejectsStrangerAndLostThenRestoredGrantWithoutReadingStorage() throws Exception {
        var a=owner(); var other=owner(); var id=queue(a,snapshot(a),UUID.randomUUID()); jobs.runOne();
        assertEquals(200,req("GET",path(id)+"/download",a,null,null).statusCode());
        clearInvocations(storage);
        denied(other,id,404); assertEquals("READY",stage(id));
        remove(a,"REPORT.VIEW"); grant(a.role(),"REPORT.VIEW");
        denied(a,id,403); verify(storage,never()).get(anyString()); assertEquals("REVOKED",stage(id));
        var fresh=queue(a,snapshot(a),UUID.randomUUID()); jobs.runOne();
        assertEquals(200,req("GET",path(fresh)+"/download",a,null,null).statusCode());
    }
    @Test void scopeChangeDuringPhysicalReadDiscardsBufferedBytes() throws Exception {
        var a=owner(); var id=queue(a,snapshot(a),UUID.randomUUID()); assertTrue(jobs.runOne());
        var buffered=new CountDownLatch(1); var resume=new CountDownLatch(1);
        doAnswer(i->{
            var bytes=i.callRealMethod(); buffered.countDown();
            assertTrue(resume.await(25,TimeUnit.SECONDS)); return bytes;
        }).when(storage).get(objectKey(id));
        try(var executor=Executors.newSingleThreadExecutor()) {
            var download=executor.submit(()->req("GET",path(id)+"/download",a,null,null));
            try {
                assertTrue(buffered.await(25,TimeUnit.SECONDS)); remove(a,"REPORT.VIEW"); grant(a.role(),"REPORT.VIEW");
            } finally {resume.countDown();}
            var response=download.get(25,TimeUnit.SECONDS);
            assertEquals(403,response.statusCode()); assertEquals(0,response.body().length);
            assertTrue(response.headers().firstValue("Content-Disposition").isEmpty());
        }
        assertEquals("REVOKED",stage(id)); denied(a,id,403);
    }
}
