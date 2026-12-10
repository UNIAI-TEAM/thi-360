package vn.unicom.thi360.reporting.export;

import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader;
import vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.shared.storage.ObjectStorage;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SavedExportLifecycleTest {
    final OperationsAccess access=mock(OperationsAccess.class);
    final ExportJobStore jobs=mock(ExportJobStore.class);
    final ReportSnapshotReader report=mock(ReportSnapshotReader.class);
    final vn.unicom.thi360.reporting.query.HeldReportAuthorization held=mock(vn.unicom.thi360.reporting.query.HeldReportAuthorization.class);
    final ObjectStorage store=mock(ObjectStorage.class);
    final Session owner=new Session(UUID.randomUUID(),Realm.APP,"initial");
    final UUID id=UUID.randomUUID(),snapshot=UUID.randomUUID(),key=UUID.randomUUID();
    final Instant now=Instant.parse("2026-12-04T12:00:00Z");
    final ReportExports service;
    SavedExportLifecycleTest() {
        @SuppressWarnings("unchecked") ObjectProvider<ObjectStorage> stores=mock(ObjectProvider.class);
        when(stores.getIfAvailable()).thenReturn(store);
        service=new ReportExports(new TransactionTemplate(mock(PlatformTransactionManager.class)),jobs,report,
                access,Clock.fixed(now,ZoneOffset.UTC),stores,null,Optional.of(held));
        when(access.currentSession()).thenReturn(owner);
    }
    ExportJobStore.Job ready(MetricGroup group) {
        var b=new Binding(snapshot,Dataset.OFFICIAL,new ExportGrant(owner,Set.of(group),ReportDetail.TOTALS,4),null);
        var j=new ExportJobStore.Job(id,b,List.of(),"READY",3,now,now,now.plusSeconds(60),"private",2,null);
        when(jobs.forOwner(id,owner)).thenReturn(Optional.of(j));
        when(jobs.locked(id)).thenReturn(j);
        return j;
    }
    @Test void replayUsesStoredBindingWithoutPreparingAnotherSelection() {
        var j=ready(MetricGroup.COMMERCE);
        when(jobs.request(owner,key)).thenReturn(Optional.of(j));
        assertEquals(id,service.create(key,snapshot,ReportDetail.TOTALS,null).jobId());
        verify(access,times(2)).requireDownload(j.binding().grant());
        verify(report).requireDownload(same(j.binding()));
        verifyNoMoreInteractions(report);
    }
    @Test void samePrincipalInAnotherSessionCannotReadOrRetireOriginalJob() {
        var j=ready(MetricGroup.COMMERCE);
        var second=new Session(owner.principalId(),owner.realm(),"second");
        when(access.currentSession()).thenReturn(second);
        when(jobs.forOwner(id,second)).thenReturn(Optional.of(j));
        for (var part:ReportExports.Part.values()) assertEquals(404,service.read(id,part,false).http());
        verifyNoInteractions(report,store);
        verify(jobs,never()).end(any(),any(),any(),anyBoolean());
    }
    @Test void failedProofAfterPhysicalWriteRetiresAttemptAndSchedulesPrivateObjectCleanup() {
        var b=ready(MetricGroup.AI).binding();
        var cols=List.of("tasks","processing","succeeded","failed","aiUsers","chargedUnits");
        var j=new ExportJobStore.Job(id,b,cols,"RUNNING",1,now,null,null,"private",0,null);
        var filter=mock(vn.unicom.thi360.reporting.query.ReportFilter.class);
        when(filter.group()).thenReturn(MetricGroup.AI);
        var totals=new HashMap<String,Measure>();
        cols.forEach(col->totals.put(col,new Measure(Availability.CONFIRMED_ZERO,0L,null)));
        when(report.exportSummary(same(b))).thenReturn(new Summary(snapshot,filter,1,"v1",4,now,Map.of(),List.of(),totals));
        when(jobs.claim(now)).thenReturn(Optional.of(j));
        when(jobs.locked(id)).thenReturn(j);
        doThrow(new ForbiddenException()).when(held).require(same(b),eq(vn.unicom.thi360.reporting.query.HeldReportAuthorization.Gate.READY));
        assertTrue(service.runOne());
        var order=inOrder(access,report,store,jobs,held);
        order.verify(access).recheckExport(b.grant()); order.verify(report).requireReady(b);
        order.verify(store).put(eq("private"),any(),anyString());
        order.verify(access).recheckExport(b.grant()); order.verify(held).require(b,vn.unicom.thi360.reporting.query.HeldReportAuthorization.Gate.READY);
        order.verify(jobs).end(j,"REVOKED",null,true);
        verify(jobs,never()).ready(any(),any(),any(),anyInt(),any());
        when(jobs.nextCleanup(now)).thenReturn(Optional.of(id));
        when(jobs.locked(id)).thenReturn(new ExportJobStore.Job(id,b,cols,"REVOKED",2,now,null,null,"private",0,null));
        assertTrue(service.cleanOne());
        order.verify(store).delete("private"); order.verify(jobs).cleaned(id);
    }
    @Test void failedFinalCheckDiscardsBufferedObject() {
        var j=ready(MetricGroup.COMMERCE);
        doThrow(new ForbiddenException()).when(held).require(same(j.binding()),eq(vn.unicom.thi360.reporting.query.HeldReportAuthorization.Gate.DOWNLOAD));
        when(store.get("private")).thenReturn(Optional.of(new byte[]{3,4}));
        var r=service.read(id,ReportExports.Part.CSV,false);
        assertEquals(403,r.http()); assertNull(r.bytes()); assertNull(r.status());
        verify(store).get("private"); verify(access,times(2)).requireDownload(j.binding().grant());
        verify(jobs).end(j,"REVOKED",null,false);
        verify(jobs,never()).event(any(),eq("DOWNLOAD"),anyBoolean());
    }
    @Test void legacySupportArtifactWithoutReceiptCannotBeReopened() {
        var j=ready(MetricGroup.SUPPORT);
        doThrow(new ForbiddenException()).when(report).requireDownload(same(j.binding()));
        var r=service.read(id,ReportExports.Part.DESCRIPTION,true);
        assertEquals(403,r.http()); assertNull(r.bytes());
        verify(jobs).end(j,"REVOKED",null,false); verify(report).requireDownload(same(j.binding())); verifyNoInteractions(store);
    }
}
