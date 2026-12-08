package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.time.*;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

class ReportExportExpiryRecoveryIT extends ExportHttpFixture {
    @Autowired ConfigurableEnvironment environment;
    @Test void physicalReadThatEndsAtExpiryReturnsNoFileOrLength() throws Exception {
        var a=owner(); var ready=Instant.parse("2026-10-01T10:00:00Z"); doReturn(ready).when(jobs).now();
        var id=queue(a,snapshot(a),UUID.randomUUID()); assertTrue(jobs.runOne()); assertEquals("READY",stage(id));
        var deadline=ready.plus(Duration.ofHours(24)); doReturn(deadline.minusNanos(1)).when(jobs).now();
        var paused=new CountDownLatch(1); var resume=new CountDownLatch(1);
        doAnswer(i->{
            var bytes=i.callRealMethod(); paused.countDown(); assertTrue(resume.await(25,TimeUnit.SECONDS));
            return bytes;
        }).when(storage).get(objectKey(id));
        try(var executor=Executors.newSingleThreadExecutor()) {
            var read=executor.submit(()->req("GET",path(id)+"/download",a,null,null));
            try {assertTrue(paused.await(25,TimeUnit.SECONDS)); doReturn(deadline).when(jobs).now();}
            finally {resume.countDown();}
            var response=read.get(25,TimeUnit.SECONDS);
            assertEquals(410,response.statusCode()); assertEquals(0,response.body().length);
            assertTrue(response.headers().firstValue("Content-Disposition").isEmpty());
            assertEquals(0L,response.headers().firstValueAsLong("Content-Length").orElse(0L));
        }
        assertEquals("EXPIRED",stage(id)); denied(a,id,410);
    }
    @Test void stoppedIntakeCannotRestorePriorUrlAfterScopeChanges() throws Exception {
        var a=owner(); var snap=snapshot(a); var id=queue(a,snap,UUID.randomUUID()); assertTrue(jobs.runOne());
        environment.getPropertySources().addFirst(new MapPropertySource("pause-exports",
                Map.of("thi360.reporting.export.creation-enabled",false)));
        try {
            var create=req("POST",EXPORT,a,Map.of("snapshotId",snap,"detail","TOTALS"),UUID.randomUUID());
            assertEquals(422,create.statusCode());
            assertEquals(200,req("HEAD",path(id)+"/download",a,null,null).statusCode());
            remove(a,"REPORT.VIEW"); grant(a.role(),"REPORT.VIEW"); clearInvocations(storage);
            denied(a,id,403); verify(storage,never()).get(anyString());
        } finally {environment.getPropertySources().remove("pause-exports");}
    }
    @Test void crashWithStagedObjectRecoversOnceAndExactDeadlineClosesEveryPath() throws Exception {
        var creator=owner(); var snap=snapshot(creator); var key=UUID.randomUUID();
        var t=Instant.parse("2026-10-01T00:00:00Z"); doReturn(t).when(jobs).now();
        var id=queue(creator,snap,key); assertEquals(id,queue(creator,snap,key));
        doAnswer(i->{i.callRealMethod(); throw new AssertionError("simulated process death before publication");})
                .doCallRealMethod().when(storage).put(anyString(),any(),anyString());
        assertThrows(AssertionError.class,jobs::runOne); assertEquals("RUNNING",stage(id));
        assertEquals(409,req("GET",path(id)+"/download",creator,null,null).statusCode());
        assertTrue(storage.exists(objectKey(id)));
        var ready=t.plusSeconds(3600); doReturn(ready).when(jobs).now();
        var a=CompletableFuture.supplyAsync(jobs::runOne); var b=CompletableFuture.supplyAsync(jobs::runOne);
        assertNotEquals(a.get(25,TimeUnit.SECONDS),b.get(25,TimeUnit.SECONDS));
        assertEquals("READY",stage(id)); var deadline=ready.plus(Duration.ofHours(24));
        assertEquals(1,s3.listObjectsV2(x->x.bucket(BUCKET).prefix(objectKey(id))).keyCount());
        doReturn(deadline.minusNanos(1)).when(jobs).now();
        assertEquals(200,req("GET",path(id)+"/download",creator,null,null).statusCode());
        doReturn(deadline).when(jobs).now(); clearInvocations(storage); denied(creator,id,410);
        doReturn(deadline.plusSeconds(1)).when(jobs).now(); denied(creator,id,410);
        verify(storage,never()).get(anyString()); assertTrue(storage.exists(objectKey(id)));
        while (jobs.cleanOne()) {} assertFalse(storage.exists(objectKey(id)));
    }
}
