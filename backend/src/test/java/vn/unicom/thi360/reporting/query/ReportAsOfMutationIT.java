package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.ai.spi.AiReportSource;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportAsOfMutationIT extends ReportComponentFixture {

    @Test void aiTotalsKeepOriginalSavedCutWhenSourceChangesLater() throws Exception {
        var date = LocalDate.parse("2021-03-02");
        var filter = new ReportFilter(MetricGroup.AI, date, date, ReportFilter.ZONE, null, null, null, null, null, null);
        when(aiSource.summarize(eq(filter.start()), eq(filter.until()), any(Instant.class), eq(Optional.empty())))
                .thenReturn(new AiReportSource.Summary(2, 0, 1, 1, 1, 350));
        var first = reports.apply(filter);
        assertEquals("v6", first.definitionVersion());
        assertEquals(2L, first.totals().get("tasks").value());
        assertEquals(1L, first.totals().get("succeeded").value());
        assertEquals(1L, first.totals().get("failed").value());
        assertEquals(1L, first.totals().get("aiUsers").value());
        assertEquals(350L, first.totals().get("chargedUnits").value());
        assertEquals(first.asOf(), first.watermarks().get("AI_TASK").asOf());

        when(aiSource.summarize(eq(filter.start()), eq(filter.until()), any(Instant.class), eq(Optional.empty())))
                .thenReturn(new AiReportSource.Summary(5, 1, 3, 1, 3, 900));
        var second = reports.apply(filter);
        assertEquals(5L, second.totals().get("tasks").value());
        assertEquals(900L, second.totals().get("chargedUnits").value());

        var reopened = body(read(first.snapshotId().toString(), "").andExpect(status().isOk()));
        assertEquals(2L, reopened.at("/totals/tasks/value").longValue());
        assertEquals(350L, reopened.at("/totals/chargedUnits/value").longValue());
    }

    @Test void zeroAiCountReturnsConfirmedZeroAndStaysImmutableOnReopen() throws Exception {
        var first = apply(MetricGroup.AI);
        assertTrue(first.path("watermarks").has("AI_TASK"));
        assertFalse(first.at("/watermarks/AI_TASK/asOf").isMissingNode() || first.at("/watermarks/AI_TASK/asOf").isNull());
        assertEquals("CONFIRMED_ZERO", first.at("/totals/tasks/availability").asText());
        assertEquals(0, measure(first, "tasks"));
        assertEquals("CONFIRMED_ZERO", first.at("/totals/aiUsers/availability").asText());
        assertEquals(0, measure(first, "aiUsers"));
        assertEquals("CONFIRMED_ZERO", first.at("/totals/chargedUnits/availability").asText());
        assertEquals(0, measure(first, "chargedUnits"));

        when(aiSource.summarize(any(), any(), any(), any())).thenReturn(new AiReportSource.Summary(3, 1, 2, 0, 2, 420));
        var next = apply(MetricGroup.AI);
        assertEquals("DATA", next.at("/totals/tasks/availability").asText());
        assertEquals(3, measure(next, "tasks"));
        assertEquals(first, body(read(first.get("snapshotId").asText(), "").andExpect(status().isOk())));
        assertEquals("SOURCE_UNAVAILABLE", apply(MetricGroup.EXAM_LEARNING).at("/totals/scoreDistribution/availability").asText());
    }

    @Test void lateCashAndReversalDoNotChangeEitherPageOrExportOfM1() throws Exception {
        var sale = collect(120000, DAY);
        var original = refund(sale, 50000, DAY.plusSeconds(1));
        var saved = cash.apply(cashFilter(), 1);
        var id = saved.snapshotId();
        var m1 = id.toString();
        var first = body(read(m1, "").andExpect(status().isOk()));
        var page1 = cashPage(id, null);
        var cursor = UUID.fromString(page1.required("nextCursor").asText());
        var page2 = cashPage(id, cursor);
        assertEquals(2, page1.required("total").intValue());
        var rows = Set.of(page1.at("/sourceFields/0").toString(), page2.at("/sourceFields/0").toString());
        assertEquals(Set.of("{\"paymentAmountVnd\":120000}", "{\"refundAmountVnd\":50000}"), rows);
        assertFalse(page1.toString().contains(sale.order().toString()));
        collect(30000, DAY.minusSeconds(10));
        reverse(original, 50000, DAY.plusSeconds(2));
        assertEquals(first, body(read(m1, "").andExpect(status().isOk())));
        assertEquals(page1, cashPage(id, null));
        assertEquals(page2, cashPage(id, cursor));
        var second = apply(MetricGroup.COMMERCE);
        assertEquals(70000, measure(first, "net"));
        assertEquals(150000, measure(second, "net"));
        assertEquals(1, measure(second, "people"));
        assertEquals(2, measure(second, "paidOrders"));
        var grant = new ExportGrant(owner, Set.of(MetricGroup.COMMERCE), ReportDetail.TOTALS, 1);
        when(access.authorizeExport(owner, Set.of(MetricGroup.COMMERCE), ReportDetail.TOTALS)).thenReturn(grant);
        var binding = reports.prepareExport(UUID.fromString(m1), ReportDetail.TOTALS, null);
        assertEquals(70000, reports.exportSummary(binding).totals().get("net").value());
        verify(access, atLeastOnce()).recheckExport(grant);
        db.update("UPDATE reporting.applied_snapshot SET invalidated_at=now() WHERE id=?", UUID.fromString(m1));
        assertEquals("REPORT_SNAPSHOT_EXPIRED", body(read(m1, "").andExpect(status().isGone())).get("code").asText());
    }

    @Test void emptyPeriodInCashSourceModeReturnsEmptyListWithoutConvertingNullToZeroOrLooseningRights() throws Exception {
        var request = json.createObjectNode().put("filterVersion", 1);
        request.putObject("filter")
                .put("group", "COMMERCE")
                .put("fromDate", "2020-12-01")
                .put("toDate", "2020-12-03")
                .putObject("product").put("type", "BUNDLE").put("id", product.toString());

        var created = body(http.perform(
                        org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(ROOT + "/snapshots/cash-source-fields?size=10")
                                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                                .content(json.writeValueAsBytes(request)))
                .andExpect(status().isOk()));
        var id = UUID.fromString(created.required("snapshotId").asText());
        assertEquals(0, created.required("total").intValue());
        assertEquals(0, created.required("sourceFields").size());
        assertTrue(created.path("nextCursor").isNull() || created.path("nextCursor").isMissingNode());

        // Saved summary preserves NO_MATCH and null value (never replaced with 0).
        var summary = body(read(id.toString(), "").andExpect(status().isOk()));
        assertEquals("NO_MATCH", summary.at("/totals/net/availability").asText());
        assertTrue(summary.at("/totals/net/value").isNull());

        // Reopening the empty cash-source snapshot succeeds with an empty page.
        var reopened = body(read(id.toString(), "/cash-source-fields?size=10").andExpect(status().isOk()));
        assertEquals(0, reopened.required("total").intValue());
        assertEquals(0, reopened.required("sourceFields").size());

        // Permissions are still enforced on reopen.
        when(access.reportGroups(owner)).thenReturn(Set.of(MetricGroup.AI));
        read(id.toString(), "/cash-source-fields?size=10").andExpect(status().isForbidden());
        when(access.reportGroups(owner)).thenReturn(EnumSet.allOf(MetricGroup.class));

        // Genuine snapshot invalidation still returns 410 REPORT_SNAPSHOT_EXPIRED.
        db.update("UPDATE reporting.applied_snapshot SET invalidated_at=now() WHERE id=?", id);
        var expired = body(read(id.toString(), "/cash-source-fields?size=10").andExpect(status().isGone()));
        assertEquals("REPORT_SNAPSHOT_EXPIRED", expired.required("code").asText());
    }

    @Test void commerceReportReturnsEmptyInsteadOf500WhenCashCheckpointMissing() throws Exception {
        db.update("DELETE FROM reporting.cash_checkpoint");
        try {
            var response = apply(MetricGroup.COMMERCE);
            assertEquals("NO_MATCH", response.at("/totals/net/availability").asText());
            assertTrue(response.at("/totals/net/value").isNull());
            assertEquals("NO_MATCH", response.at("/totals/paidOrders/availability").asText());
        } finally {
            db.update("INSERT INTO reporting.cash_checkpoint (singleton, money_xid, money_seq, watermark) VALUES (true, '0'::xid8, 0, 0) ON CONFLICT (singleton) DO NOTHING");
        }
    }
}
