package vn.unicom.thi360.reporting.export;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real HTTP, PostgreSQL and private object tests; run only with the registered REPORT receipt adapter. */
class SavedSupportJobIT extends ExportHttpFixture {
    private record Fixture(Actor owner,UUID cut,UUID job) {}
    private Fixture queueVerifiedEmpty() throws Exception {
        var a=actor("REPORT.VIEW","REPORT.EXPORT","SUPPORT.VIEW");
        db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'METRIC','SUPPORT'),('APP',?,'QUEUE',?)",
                a.id(),a.id(),UUID.randomUUID().toString());
        var report=snapshot(a,Map.of("group","SUPPORT","fromDate","2019-05-08","toDate","2019-05-08"));
        assertEquals("CONFIRMED_ZERO",report.at("/totals/incidents/availability").asText());
        assertEquals(0L,report.at("/totals/incidents").required("value").longValue());
        var cut=UUID.fromString(report.required("snapshotId").asText());
        assertTrue(db.queryForObject("SELECT jsonb_typeof(summary->'incidentReceipt')='object' FROM reporting.applied_snapshot WHERE id=?",Boolean.class,cut));
        return new Fixture(a,cut,queue(a,cut,UUID.randomUUID()));
    }
    @Test void originalSessionCanRepeatPositiveDownloadUntilAuthorityChanges() throws Exception {
        String name="export."+UUID.randomUUID(),password="Q7!"+UUID.randomUUID();
        var owner=actorWithLogin(name,password,"REPORT.VIEW","REPORT.EXPORT","SUPPORT.VIEW");
        UUID team=UUID.randomUUID(),incident=UUID.randomUUID(),ticket=UUID.randomUUID();
        db.update("INSERT INTO identity.ops_group_grant(realm,principal_id,kind,group_key) VALUES ('APP',?,'METRIC','SUPPORT'),('APP',?,'QUEUE',?)",
                owner.id(),owner.id(),team.toString());
        db.update("INSERT INTO support.incident(id,queue_id,created_by,creator_realm,created_at,title) VALUES (?,?,?,'APP',timestamptz '2019-05-08 06:00:00+00','fixture')",
                incident,team,owner.id());
        db.update("INSERT INTO support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at,incident_id) VALUES (?,?,?,decode('00','hex'),?,'OTHER','WEB',now(),?)",
                ticket,UUID.randomUUID(),ticket.toString(),team,incident);
        var report=snapshot(owner,Map.of("group","SUPPORT","fromDate","2019-05-08","toDate","2019-05-08"));
        assertEquals(1L,report.at("/totals/incidents").required("value").longValue());
        var cut=UUID.fromString(report.required("snapshotId").asText()); var key=UUID.randomUUID(); var job=queue(owner,cut,key);
        assertEquals(job,queue(owner,cut,key));
        assertEquals(cut.toString(),db.queryForObject("SELECT binding->>'snapshotId' FROM reporting.export_job WHERE id=?",String.class,job));
        assertTrue(jobs.runOne()); assertEquals("READY",stage(job));
        var url=path(job)+"/download";
        var first=req("GET",url,owner,null,null); assertEquals(200,first.statusCode());
        assertEquals("1",new String(first.body(),StandardCharsets.UTF_8).lines().skip(1).findFirst().orElseThrow().split(",",-1)[2]);
        var description=req("GET",url+"?format=description",owner,null,null); assertEquals(200,description.statusCode());
        assertEquals(cut.toString(),json.readTree(description.body()).required("snapshotId").asText());
        var secondSession=login(owner.id(),owner.role(),name,password);
        denied(secondSession,job,404); assertEquals("READY",stage(job));
        var second=req("GET",url,owner,null,null); assertEquals(200,second.statusCode()); assertArrayEquals(first.body(),second.body());
        remove(owner,"REPORT.VIEW"); denied(owner,job,403); assertEquals("REVOKED",stage(job));
        while(jobs.cleanOne()) {} assertFalse(storage.exists(objectKey(job)));
    }
    @Test void simultaneousSupportRequestsReturnTheSameOriginalJob() throws Exception {
        var f=queueVerifiedEmpty(); var key=UUID.randomUUID();
        var start=new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.Callable<UUID> submit=()->{start.await(10,TimeUnit.SECONDS); return queue(f.owner(),f.cut(),key);};
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first=pool.submit(submit); var second=pool.submit(submit);
            assertEquals(first.get(40,TimeUnit.SECONDS),second.get(40,TimeUnit.SECONDS));
        }
        assertEquals(1L,db.queryForObject("SELECT count(*) FROM reporting.export_job WHERE creator_id=? AND request_key=?",
                Long.class,f.owner().id(),key));
        // Drain this fixture's two queued requests so later worker tests cannot claim them.
        assertTrue(jobs.runOne()); assertTrue(jobs.runOne());
    }
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean ExportJobStore rows;
    @org.springframework.beans.factory.annotation.Autowired vn.unicom.thi360.shared.security.SessionStore sessions;

    /** A second real PostgreSQL connection holds only the job row; no mutation of job/version.
     * Release it only after PostgreSQL confirms the decision connection really is blocked. */
    private void atLockedDecision(UUID id,java.util.function.BooleanSupplier target,Runnable change) {
        var once=new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(inv->{
            if (!target.getAsBoolean() || !once.compareAndSet(false,true)) return inv.callRealMethod();
            int waiter=db.queryForObject("select pg_backend_pid()",Integer.class);
            var acquired=new java.util.concurrent.CountDownLatch(1);
            var holder=CompletableFuture.runAsync(()->{
                try(var conn=db.getDataSource().getConnection()) {
                    conn.setAutoCommit(false);
                    try(var lock=conn.prepareStatement("select id from reporting.export_job where id=? for update")) {
                        lock.setObject(1,id); try(var row=lock.executeQuery()){assertTrue(row.next());}
                    }
                    acquired.countDown();
                    try(var waiting=conn.prepareStatement("select pg_backend_pid()=any(pg_blocking_pids(?))")) {
                        waiting.setInt(1,waiter); var deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
                        while(true) {
                            try(var result=waiting.executeQuery()){result.next(); if(result.getBoolean(1)) break;}
                            if(System.nanoTime()>deadline) throw new AssertionError("decision did not wait for row");
                            Thread.sleep(10);
                        }
                    }
                    change.run(); conn.commit();
                } catch(Exception e){throw new java.util.concurrent.CompletionException(e);}
            });
            assertTrue(acquired.await(10,TimeUnit.SECONDS));
            try{return inv.callRealMethod();} finally{holder.get(12,TimeUnit.SECONDS);}
        }).when(rows).locked(id);
    }
    private void verifyRetired(Fixture f) {
        assertEquals("REVOKED",stage(f.job()));
        assertNull(db.queryForObject("select description from reporting.export_job where id=?",byte[].class,f.job()));
        while(jobs.cleanOne()) {}
        assertFalse(storage.exists(objectKey(f.job())));
    }
    @Test void lostEpochDuringFinalReadyLockRetiresWrittenObject() throws Exception {
        var f=queueVerifiedEmpty(); var wrote=new java.util.concurrent.atomic.AtomicBoolean();
        doAnswer(inv->{inv.callRealMethod(); wrote.set(true); return null;}).when(storage).put(eq(objectKey(f.job())),any(),anyString());
        atLockedDecision(f.job(),wrote::get,()->{remove(f.owner(),"REPORT.VIEW");grant(f.owner().role(),"REPORT.VIEW");});
        assertTrue(jobs.runOne()); assertTrue(wrote.get()); verifyRetired(f);
    }
    @Test void expiredSessionDuringStatusLockWithholdsMetadata() throws Exception {
        var f=queueVerifiedEmpty(); assertTrue(jobs.runOne());
        atLockedDecision(f.job(),()->true,()->sessions.deleteAllSessions(f.owner().id()));
        var r=req("GET",path(f.job()),f.owner(),null,null);
        assertEquals(403,r.statusCode());assertEquals(0,r.body().length); verifyRetired(f);
    }
    private void lostProofDuringDelivery(String method,String suffix) throws Exception {
        var f=queueVerifiedEmpty(); assertTrue(jobs.runOne());
        var count=new java.util.concurrent.atomic.AtomicInteger();
        atLockedDecision(f.job(),()->count.incrementAndGet()==2,()->removeProof(f.cut()));
        var r=req(method,path(f.job())+"/download"+suffix,f.owner(),null,null);
        assertEquals(403,r.statusCode()); assertEquals(0,r.body().length);
        assertTrue(r.headers().firstValue("Content-Disposition").isEmpty());
        assertEquals(0L,r.headers().firstValueAsLong("Content-Length").orElse(0L)); verifyRetired(f);
    }
    @Test void receiptLossDuringFinalCsvLockWithholdsBufferedBytes() throws Exception {lostProofDuringDelivery("GET","");}
    @Test void receiptLossDuringFinalCompanionLockWithholdsDescription() throws Exception {lostProofDuringDelivery("GET","?format=description");}
    @Test void receiptLossDuringFinalHeadLockWithholdsLength() throws Exception {lostProofDuringDelivery("HEAD","");}
    @Test void lostEpochDuringReplayElectionCannotReturnPriorStatus() throws Exception {
        var f=queueVerifiedEmpty(); assertTrue(jobs.runOne());
        var key=db.queryForObject("select request_key from reporting.export_job where id=?",UUID.class,f.job());
        atLockedDecision(f.job(),()->true,()->{remove(f.owner(),"REPORT.VIEW");grant(f.owner().role(),"REPORT.VIEW");});
        var r=req("POST",EXPORT,f.owner(),Map.of("snapshotId",f.cut(),"detail","TOTALS"),key);
        assertEquals(403,r.statusCode());
        assertFalse(json.readTree(r.body()).has("jobId")); verifyRetired(f);
    }
    @Test void lossAfterNewJobElectionRollsBackUnpublishedJob() throws Exception {
        var f=queueVerifiedEmpty(); var key=UUID.randomUUID();
        doAnswer(inv->{var elected=inv.callRealMethod();
            CompletableFuture.runAsync(()->remove(f.owner(),"REPORT.VIEW")).get(10,TimeUnit.SECONDS);
            return elected;
        }).when(rows).create(any(),any(),eq(key),any());
        var r=req("POST",EXPORT,f.owner(),Map.of("snapshotId",f.cut(),"detail","TOTALS"),key);
        assertEquals(403,r.statusCode()); assertFalse(json.readTree(r.body()).has("jobId"));
        assertEquals(0L,db.queryForObject("select count(*) from reporting.export_job where creator_id=? and request_key=?",
                Long.class,f.owner().id(),key));
        assertTrue(jobs.runOne()); verifyRetired(f);
    }
    private void removeProof(UUID cut) {
        assertEquals(1,db.update("""
                UPDATE reporting.applied_snapshot SET summary=summary - 'incidentReceipt'
                WHERE id=? AND jsonb_typeof(summary->'incidentReceipt')='object'
                """,cut));
    }
    @Test void originalReceiptMissingAfterPutPreventsReadyAndCleansObject() throws Exception {
        var f=queueVerifiedEmpty();
        doAnswer(i->{i.callRealMethod(); CompletableFuture.runAsync(()->removeProof(f.cut())).get(20,TimeUnit.SECONDS); return null;})
                .when(storage).put(eq(objectKey(f.job())),any(),anyString());
        assertTrue(jobs.runOne()); assertEquals("REVOKED",stage(f.job()));
        denied(f.owner(),f.job(),403);
        verify(storage,never()).get(anyString());
        while(jobs.cleanOne()) {}
        assertFalse(storage.exists(objectKey(f.job())));
    }
    @Test void nullIncidentValueDuringSecondDownloadDiscardsBytesAndMetadata() throws Exception {
        var f=queueVerifiedEmpty(); assertTrue(jobs.runOne()); assertEquals("READY",stage(f.job()));
        var url=path(f.job())+"/download";
        var first=req("GET",url,f.owner(),null,null);
        assertEquals(200,first.statusCode());
        var csv=new String(first.body(),StandardCharsets.UTF_8).lines().toList();
        assertEquals(2,csv.size()); assertEquals("incidents",csv.getFirst().split(",")[2]);
        assertEquals("0",csv.getLast().split(",",-1)[2]);
        doAnswer(i->{var bytes=i.callRealMethod();
            CompletableFuture.runAsync(()->assertEquals(1,db.update("""
                    UPDATE reporting.applied_snapshot SET summary=jsonb_set(summary,'{result,totals,incidents,value}','null'::jsonb,false)
                    WHERE id=? AND jsonb_typeof(summary->'incidentReceipt')='object'
                    """,f.cut()))).get(20,TimeUnit.SECONDS);
            return bytes;})
                .when(storage).get(objectKey(f.job()));
        var second=req("GET",url,f.owner(),null,null);
        assertEquals(403,second.statusCode()); assertEquals(0,second.body().length);
        assertTrue(second.headers().firstValue("Content-Disposition").isEmpty());
        assertEquals("REVOKED",stage(f.job())); denied(f.owner(),f.job(),403);
        while(jobs.cleanOne()) {}
        assertFalse(storage.exists(objectKey(f.job())));
    }
}
