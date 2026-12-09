package vn.unicom.thi360.reporting.query;

import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.MetricFactHistory.ConfirmedPeriod;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportAsOfMutationIT extends ReportComponentFixture {
    @org.springframework.beans.factory.annotation.Autowired vn.unicom.thi360.reporting.metric.AiTaskUsageSource measuredAi;

    @Test void measuredAiTotalsUseTheSavedCutAndOmitUnobservedUsage() throws Exception {
        var time = java.time.Instant.parse("2021-03-02T04:00:00Z");
        var date = java.time.LocalDate.parse("2021-03-02");
        var filter = new ReportFilter(MetricGroup.AI,date,date,ReportFilter.ZONE,null,null,null,null,null,null);
        UUID user = UUID.randomUUID(), task = UUID.randomUUID();
        var observed = aiEvent(task, time);
        var unmeasured = aiEvent(UUID.randomUUID(), time);
        var scope = new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null);
        var coverage = Optional.of(new ConfirmedPeriod(time.minusSeconds(86400),time.plusSeconds(86400)));
        when(measuredAi.measured(new vn.unicom.thi360.reporting.metric.AiTaskUsageSource.Transition(
                Dataset.OFFICIAL, task, 1, observed.id()))).thenReturn(Optional.of(
                new vn.unicom.thi360.reporting.metric.AiTaskUsageSource.Measurement(user, 3)));
        history.importBatch(scope,List.of(observed,observed),coverage);
        var first = reports.apply(filter);
        assertEquals("v6",first.definitionVersion());
        assertEquals(1L,first.totals().get("aiUsers").value());
        assertEquals(3L,first.totals().get("chargedUnits").value());
        history.importBatch(scope,List.of(unmeasured),coverage);
        var second = reports.apply(filter);
        assertEquals(2L,second.totals().get("tasks").value());
        assertEquals(ReportSnapshotReader.Availability.SOURCE_UNAVAILABLE,second.totals().get("aiUsers").availability());
        assertNull(second.totals().get("chargedUnits").value());
        var reopened = body(read(first.snapshotId().toString(),"").andExpect(status().isOk()));
        assertEquals(3L,reopened.at("/totals/chargedUnits/value").longValue());
        assertFalse(reopened.toString().contains(user.toString()));
        assertFalse(reopened.toString().contains(task.toString()));
    }

    private static vn.unicom.thi360.audit.spi.AuditEventView aiEvent(UUID task,java.time.Instant at) {
        return new vn.unicom.thi360.audit.spi.AuditEventView(UUID.randomUUID(),at,null,null,List.of(),
                vn.unicom.thi360.audit.spi.AuditActorType.SYSTEM,"ai","AI_TASK_COMPLETED","AI_TASK",task.toString(),
                null,null,Map.of("version",1,"feature","STRENGTH_WEAKNESS"),null,
                vn.unicom.thi360.audit.spi.AuditOutcome.SUCCESS,null,null,null);
    }

    @Test void alreadyEstablishedReportTransactionSeesExactlyTheLaterPinnedImport() {
        var p=new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null);
        var filter=new ReportFilter(MetricGroup.AI,java.time.LocalDate.parse("2020-12-01"),
                java.time.LocalDate.parse("2020-12-03"),ReportFilter.ZONE,null,null,null,null,null,null);
        var outer=new org.springframework.transaction.support.TransactionTemplate(tx);
        outer.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var delivery=new org.springframework.transaction.support.TransactionTemplate(tx);
        delivery.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        outer.executeWithoutResult(status -> {
            db.queryForObject("select pg_current_snapshot()::text",String.class);
            var mark=delivery.execute(s -> history.importBatch(p,List.of(),
                    Optional.of(new ConfirmedPeriod(filter.start(),filter.until()))));
            var summary=reports.apply(filter);
            assertEquals(mark,summary.watermarks().get("AI_TASK").watermark());
            assertEquals(ReportSnapshotReader.Availability.CONFIRMED_ZERO,summary.totals().get("tasks").availability());
        });
    }

    @Test void lateCashAndReversalDoNotChangeEitherPageOrExportOfM1() throws Exception {
        var sale=collect(120000,DAY); var original=refund(sale,50000,DAY.plusSeconds(1));
        var saved=cash.apply(cashFilter(),1);
        var id=saved.snapshotId(); var m1=id.toString();
        var first=body(read(m1,"").andExpect(status().isOk()));
        var page1=cashPage(id,null);
        var cursor=UUID.fromString(page1.required("nextCursor").asText());
        var page2=cashPage(id,cursor);
        assertEquals(2,page1.required("total").intValue());
        var rows=Set.of(page1.at("/sourceFields/0").toString(),page2.at("/sourceFields/0").toString());
        assertEquals(Set.of("{\"paymentAmountVnd\":120000}","{\"refundAmountVnd\":50000}"),rows);
        assertFalse(page1.toString().contains(sale.order().toString()));
        collect(30000,DAY.minusSeconds(10)); reverse(original,50000,DAY.plusSeconds(2));
        assertEquals(first,body(read(m1,"").andExpect(status().isOk())));
        assertEquals(page1,cashPage(id,null));
        assertEquals(page2,cashPage(id,cursor));
        var second=apply(MetricGroup.COMMERCE);
        assertEquals(70000,measure(first,"net"));
        assertEquals(150000,measure(second,"net"));
        assertEquals(1,measure(second,"people")); assertEquals(2,measure(second,"paidOrders"));
        var grant=new ExportGrant(owner,Set.of(MetricGroup.COMMERCE),ReportDetail.TOTALS,1);
        when(access.authorizeExport(owner,Set.of(MetricGroup.COMMERCE),ReportDetail.TOTALS)).thenReturn(grant);
        var binding=reports.prepareExport(UUID.fromString(m1),ReportDetail.TOTALS,null);
        assertEquals(70000,reports.exportSummary(binding).totals().get("net").value());
        verify(access,atLeastOnce()).recheckExport(grant);
        db.update("UPDATE reporting.applied_snapshot SET invalidated_at=now() WHERE id=?",UUID.fromString(m1));
        assertEquals("REPORT_SNAPSHOT_EXPIRED",body(read(m1,"").andExpect(status().isGone())).get("code").asText());
    }
    @Test void coverageIsPartitionSpecificAndAStoredZeroStaysZeroAfterLossOfProof() throws Exception {
        var p=new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null);
        var period=new ConfirmedPeriod(DAY.minusSeconds(4*86400),DAY.plusSeconds(4*86400));
        long cut=history.importBatch(p,List.of(),Optional.of(period));
        var first=apply(MetricGroup.AI);
        assertEquals(cut,first.at("/watermarks/AI_TASK/watermark").longValue());
        assertEquals("CONFIRMED_ZERO",first.at("/totals/tasks/availability").asText());
        assertEquals(0,measure(first,"tasks"));
        history.importBatch(p,List.of(),Optional.empty());
        var next=apply(MetricGroup.AI);
        assertTrue(next.path("watermarks").has("AI_TASK"));
        assertFalse(next.at("/watermarks/AI_TASK/watermark").isNumber());
        assertEquals("SOURCE_UNAVAILABLE",next.at("/totals/tasks/availability").asText());
        assertFalse(next.at("/totals/tasks/value").isNumber());
        assertEquals(first,body(read(first.get("snapshotId").asText(),"").andExpect(status().isOk())));
        assertEquals("SOURCE_UNAVAILABLE",apply(MetricGroup.EXAM_LEARNING).at("/totals/scoreDistribution/availability").asText());
    }
}
