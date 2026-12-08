package vn.unicom.thi360.reporting.query;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Controlled live order authorization; actual REPORT, PostgreSQL and cut-scoped cash history. */
class ReportExportPolicyIT extends ReportComponentFixture {
    @Test void lostOrReplacedOrderRevisionSealsTheWholeJobBeforePageReadyOrDownload() throws Exception {
        var a=collect(37,DAY);
        collect(42,DAY.plusSeconds(1));
        UUID id=cash.apply(cashFilter(),1).snapshotId();
        var g=new ExportGrant(owner,Set.of(MetricGroup.COMMERCE),ReportDetail.ORDER_DETAILS,1);
        when(access.authorizeExport(owner,g.groups(),g.detail())).thenReturn(g);
        var binding=cash.prepare(id);
        var page=cash.materialize(binding,null,1);
        assertEquals(2,page.total()); assertNotNull(page.nextCursor());
        assertEquals(Set.of(37L,42L),Set.of(page.sourceFields().getFirst().paymentAmountVnd(),
                cash.materialize(binding,page.nextCursor(),1).sourceFields().getFirst().paymentAmountVnd()));
        cash.requireReady(binding); cash.requireDownload(binding);
        verify(access,atLeastOnce()).requireDownload(g);
        visible.remove(a.order());
        assertThrows(ForbiddenException.class,() -> cash.materialize(binding,page.nextCursor(),1));
        assertThrows(ForbiddenException.class,() -> cash.requireReady(binding));
        assertThrows(ForbiddenException.class,() -> cash.requireDownload(binding));
        visible.put(a.order(),2L);
        assertThrows(ForbiddenException.class,() -> cash.requireDownload(binding));
        // A partial page count would disclose that an original destination disappeared.
        assertThrows(ForbiddenException.class,() -> cash.read(id,null,10));
    }

    @Test void invalidatedSnapshotIsTypedAtEveryReaderGateAndPrivateToItsOwner() throws Exception {
        collect(37,DAY);
        UUID id=cash.apply(cashFilter(),1).snapshotId();
        var grant=new ExportGrant(owner,Set.of(MetricGroup.COMMERCE),ReportDetail.ORDER_DETAILS,1);
        when(access.authorizeExport(owner,grant.groups(),grant.detail())).thenReturn(grant);
        var b=cash.prepare(id);
        assertEquals(1,db.update("update reporting.applied_snapshot set invalidated_at=now() where id=?",id));
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.prepare(id));
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.requireStatus(b));
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.materialize(b,null,1));
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.requireReady(b));
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.requireDownload(b));
        read(id.toString(),"").andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isGone());
        when(access.currentSession()).thenReturn(new Session(UUID.randomUUID(),owner.realm(),"other"));
        assertThrows(ForbiddenException.class,() -> cash.prepare(id));
    }

    @Test void unavailableMetricIsNotZeroAndATotalsBindingCannotReadDetail() throws Exception {
        UUID id=UUID.fromString(apply(MetricGroup.EXAM_LEARNING).required("snapshotId").asText());
        var g=new ExportGrant(owner,Set.of(MetricGroup.EXAM_LEARNING),ReportDetail.TOTALS,1);
        when(access.authorizeExport(owner,g.groups(),g.detail())).thenReturn(g);
        var binding=reports.prepareExport(id,ReportDetail.TOTALS,null);
        var summary=reports.exportSummary(binding);
        var score=summary.totals().get("scoreDistribution");
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,score.availability());
        assertNull(score.value());
        assertEquals(ReportSnapshotReader.Dataset.OFFICIAL,binding.dataset());
        assertEquals(id,summary.snapshotId());
        assertThrows(ForbiddenException.class,() -> reports.prepareExport(id,ReportDetail.ORDER_DETAILS,"net"));
        verifyNoInteractions(policy);
    }
}
