package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashOrderRelationsIT extends LedgerPostgresFixture {
    @Test
    void relationUsesBothCutCoordinatesAndReturnsOnlyRequestedHistoryWithoutLiveEnrichment() {
        var importer = new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader, this::unidentifiedCodes);
        var cash = new JdbcCashLedger(db);
        var a = order(false);
        var b = order(true);
        var missing = order(false);
        var buyer = db.queryForObject("SELECT user_id FROM commerce.purchase_order WHERE id=?", UUID.class,a);
        history(a,null,"PENDING_PAYMENT","ORDER_CREATED",T);
        history(b,null,"PAID","FREE_ORDER_PAID",T);
        importer.reconcile();
        var old = new Cut(T.plusSeconds(10), cash.pin().commerceWatermark());
        var refs = Set.of(a, missing);
        var first = cash.at(old, refs);
        assertEquals(Set.of(a), first.present().keySet());
        assertEquals(Set.of(missing), first.missingOrderHistory());
        var pending = first.present().get(a);
        assertEquals(db.queryForObject("SELECT id FROM commerce.order_history WHERE order_id=?",UUID.class,a), pending.historyId());
        assertEquals(buyer,pending.order().buyerId());
        assertEquals(OrderBucket.PENDING,pending.order().bucket());
        assertEquals(Channel.UNKNOWN,pending.order().channel());
        assertNull(pending.order().paidAt());
        assertNull(pending.owningScopeId());
        assertNull(pending.soldProductVersion());
        var paidAt = T.plusSeconds(1);
        db.update("UPDATE commerce.purchase_order SET state='PAID', paid_at=? WHERE id=?",Timestamp.from(paidAt),a);
        history(a,"PENDING_PAYMENT","PAID","PAYMENT_SUCCEEDED",paidAt);
        history(missing,null,"PENDING_PAYMENT","ORDER_CREATED",T.minusSeconds(1));
        importer.reconcile();
        var at = new Cut(old.asOf(), cash.pin().commerceWatermark());
        var later = cash.at(at,refs);
        assertTrue(later.missingOrderHistory().isEmpty());
        var paid = later.present().get(a);
        assertNotEquals(pending.historyId(),paid.historyId());
        assertTrue(paid.observationRevision()>pending.observationRevision());
        assertEquals(paidAt,paid.order().paidAt());
        assertEquals(first,cash.at(old,refs));
        assertEquals(pending,cash.at(new Cut(T,at.commerceWatermark()),Set.of(a)).present().get(a));
        assertEquals(T,cash.at(at,Set.of(b)).present().get(b).order().freeConfirmedAt());
    }

    @Test
    void rejectsUnpublishedCutOrOversizedBatchWithoutReturningOrderFacts() {
        var cash = new JdbcCashLedger(db);
        var cut = cash.pin();
        assertTrue(cash.at(cut,Set.of()).present().isEmpty());
        assertThrows(IllegalArgumentException.class,
                () -> cash.at(new Cut(cut.asOf(),cut.commerceWatermark()+1),Set.of(UUID.randomUUID())));
        var tooMany = IntStream.range(0,501).mapToObj(i -> new UUID(0,i)).collect(Collectors.toSet());
        assertThrows(IllegalArgumentException.class, () -> cash.at(cut,tooMany));
    }
}
