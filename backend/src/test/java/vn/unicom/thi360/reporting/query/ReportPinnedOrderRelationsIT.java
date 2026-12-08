package vn.unicom.thi360.reporting.query;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.Channel;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Actual cut-scoped CashOrderRelations on PostgreSQL, controlled current order authorization. */
class ReportPinnedOrderRelationsIT extends ReportComponentFixture {
    @Test void backdatedOrderHistoryDoesNotRepairAnOldMissingRelationOrConferAccess() throws Exception {
        var day=LocalDate.parse("2018-12-01");
        var f=new ReportFilter(MetricGroup.COMMERCE,day,day,ReportFilter.ZONE,Channel.UNKNOWN,null,null,null,null,null);
        var order=UUID.randomUUID();
        var at=f.start().plusSeconds(60);
        var transaction=new TransactionTemplate(tx);
        transaction.executeWithoutResult(s -> movement(order,UUID.randomUUID(),null,UUID.randomUUID(),null,"PRIMARY",42000,at));
        visible.put(order,1L);
        var m1=reports.apply(f);
        assertEquals(42000L,m1.totals().get("net").value());
        assertEquals("MISSING_ORDER_HISTORY",m1.totals().get("people").reason());
        assertThrows(ReportSnapshotExpiredException.class,() -> cash.apply(f,1));
        var old=m1.snapshotId().toString();
        read(old,"/cash-source-fields").andExpect(status().isForbidden());

        var firstHistory=publishHistory(order,at);
        var m2=cash.apply(f,1);
        assertEquals(1L,reports.summary(m2.snapshotId()).totals().get("people").value());
        var page=cashPage(m2.snapshotId(),null);
        assertEquals(42000L,page.at("/sourceFields/0/paymentAmountVnd").longValue());
        assertFalse(page.toString().contains(order.toString()));
        assertFalse(page.toString().contains(firstHistory.toString()));
        assertEquals(firstHistory,storedHistory(m2.snapshotId(),order));
        assertNull(storedHistory(m1.snapshotId(),order));
        var nextHistory=publishHistory(order,at.plusSeconds(1));
        assertEquals(nextHistory,storedHistory(cash.apply(f,1).snapshotId(),order));
        assertEquals(firstHistory,storedHistory(m2.snapshotId(),order));
        assertEquals(page,cashPage(m2.snapshotId(),null));
        assertEquals("MISSING_ORDER_HISTORY",reports.summary(m1.snapshotId()).totals().get("people").reason());
        read(old,"/cash-source-fields").andExpect(status().isForbidden());

        visible.clear();
        var denied=body(read(m2.snapshotId().toString(),"/cash-source-fields").andExpect(status().isForbidden()));
        assertFalse(denied.has("total"));assertFalse(denied.has("sourceFields"));
        var aggregate=reports.apply(f);
        assertNull(storedHistory(aggregate.snapshotId(),order));
    }

    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean
    SnapshotOrderEvidence retainedEvidence;

    @Test void lostOriginalHistoryExpiresAuthorizedPageWithoutRecoveringFromLaterVersion() throws Exception {
        var source=collect(25000,DAY);
        var id=cash.apply(cashFilter(),1).snapshotId();
        var original=storedHistory(id,source.order());
        assertNotNull(original);
        var page=cashPage(id,null);
        publishHistory(source.order(),DAY.plusSeconds(1));
        assertEquals(page,cashPage(id,null));
        var cut=reports.summary(id).watermarks().get("commerce");
        var keys=java.util.Set.of(source.order());
        assertEquals(original,retainedEvidence.pin(cut,keys).get(source.order()).historyId());
        // Only this original lookup loses proof. Both append-only source rows remain intact.
        org.mockito.Mockito.doReturn(java.util.Map.of(source.order(),new SnapshotOrderEvidence.Pin(null,null)))
                .when(retainedEvidence).pin(cut,keys);
        var expired=body(read(id.toString(),"/cash-source-fields").andExpect(status().isGone()));
        assertEquals("REPORT_SNAPSHOT_EXPIRED",expired.required("code").asText());
        assertFalse(expired.has("sourceFields")); assertFalse(expired.has("total"));
        assertEquals(original,storedHistory(id,source.order()));
    }

    private UUID publishHistory(UUID order,Instant time) {
        UUID historyId=UUID.randomUUID();
        new TransactionTemplate(tx).executeWithoutResult(s -> db.update("""
                insert into reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                channel,bucket,created_at,effective_at,paid_at) values (?,?,?,?,'EXAM',?,'UNKNOWN','OTHER',?,?,?)
                """,historyId,advance(),order,buyer,product,Timestamp.from(time),Timestamp.from(time),Timestamp.from(time)));
        return historyId;
    }

    private UUID storedHistory(UUID snapshot,UUID order) {
        return db.queryForObject("""
                select (summary->'cashSourceV1'->'proof'->'orderHistory'->cast(? as text)->>'historyId')::uuid
                from reporting.applied_snapshot where id=?
                """,UUID.class,order.toString(),snapshot);
    }
}
