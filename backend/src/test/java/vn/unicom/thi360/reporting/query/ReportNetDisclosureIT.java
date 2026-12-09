package vn.unicom.thi360.reporting.query;

import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportNetDisclosureIT extends ReportComponentFixture {
    @Test void retainedAggregateReconcilesAndAnAppliedSummaryNeverExportsOrderRows() throws Exception {
        var sale=collect(120000,DAY);
        var refund=refund(sale,50000,DAY.plusSeconds(1));
        var m1=apply(MetricGroup.COMMERCE);
        var id=UUID.fromString(m1.required("snapshotId").asText());
        assertEquals("v7",m1.required("definitionVersion").asText());
        assertEquals(70000,measure(m1,"net"));
        assertFalse(m1.required("totals").has("reversed"));
        assertFalse(m1.required("totals").has("netRefund"));
        for(var hidden:java.util.List.of(sale.order(),sale.payment(),refund.refund())) assertFalse(m1.toString().contains(hidden.toString()));
        reverse(refund,50000,DAY.plusSeconds(2));
        var m2=apply(MetricGroup.COMMERCE);
        assertEquals(120000,measure(m2,"net"));
        assertFalse(m2.required("totals").has("reversed"));
        assertFalse(m2.required("totals").has("netRefund"));
        assertEquals(m1,body(read(id.toString(),"").andExpect(status().isOk())));
        var groups=Set.of(MetricGroup.COMMERCE);
        var totals=new ExportGrant(owner,groups,ReportDetail.TOTALS,1);
        when(access.authorizeExport(owner,groups,ReportDetail.TOTALS)).thenReturn(totals);
        assertEquals(70000L,reports.exportSummary(reports.prepareExport(id,ReportDetail.TOTALS,null)).totals().get("net").value());
        assertThrows(ForbiddenException.class,()->reports.prepareExport(id,ReportDetail.ORDER_DETAILS,"net"));
        assertEquals(m1,body(read(id.toString(),"").andExpect(status().isOk())));
    }

    @Test void staleDefinitionVersionSnapshotIsExpiredInsteadOfRenderingRemovedMetrics() throws Exception {
        var sale=collect(120000,DAY);
        refund(sale,50000,DAY.plusSeconds(1));
        var applied=apply(MetricGroup.COMMERCE);
        var id=UUID.fromString(applied.required("snapshotId").asText());
        // Simulate a persisted pre-v7 snapshot that still carries reversed/netRefund in stored JSON.
        assertEquals(1,db.update("""
                UPDATE reporting.applied_snapshot
                SET summary = jsonb_set(
                        jsonb_set(
                            jsonb_set(
                                summary,
                                '{result,definitionVersion}',
                                to_jsonb('v6'::text)
                            ),
                            '{result,totals,reversed}',
                            '{"availability":"DATA","value":0,"reason":"AT_LEDGER_CUT"}'::jsonb
                        ),
                        '{result,totals,netRefund}',
                        '{"availability":"DATA","value":50000,"reason":"AT_LEDGER_CUT"}'::jsonb
                    )
                WHERE id=?
                """,id));
        var expired=body(read(id.toString(),"").andExpect(status().isGone()));
        assertEquals("REPORT_SNAPSHOT_EXPIRED",expired.required("code").asText());
        assertEquals("REAPPLY",expired.required("nextAction").asText());
        assertFalse(expired.toString().contains("reversed"));
        assertFalse(expired.toString().contains("netRefund"));
        assertThrows(ReportSnapshotExpiredException.class,()->reports.prepareExport(id,ReportDetail.TOTALS,null));
    }
}
