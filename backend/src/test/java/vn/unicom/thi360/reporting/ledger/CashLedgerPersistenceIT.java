package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import vn.unicom.thi360.commerce.ledgerfeed.JdbcCommerceLedgerFeed;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.HistoryCursor;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashLedgerPersistenceIT extends CashLedgerReadFixture {
    @Test
    void failedPublicationRollsBackBothStreamsAndCursorAndRestartPublishesExactlyOnce() {
        UUID order = order(false);
        pay(order, T);
        attempt(db, order, 1, "SUCCEEDED", false);
        db.execute("ALTER TABLE reporting.cash_checkpoint ADD CONSTRAINT test_fail_publish CHECK(watermark=0)");
        assertThrows(DataIntegrityViolationException.class, importer::reconcile);
        assertEquals(0, count("cash_movement"));
        assertEquals(0, count("cash_order_history"));
        assertEquals("0:0:0", checkpoint());
        db.execute("ALTER TABLE reporting.cash_checkpoint DROP CONSTRAINT test_fail_publish");
        importer.reconcile();
        var committed = checkpoint();
        assertEquals(1, count("cash_movement"));
        assertEquals(1, count("cash_order_history"));
        wireProjection();
        importer.reconcile();
        assertEquals(committed, checkpoint());
        assertEquals(120000, ledger.read(cut(), PERIOD).totals().net());
        // Even if an operator replays the source cursor, stable transition IDs stay unique.
        db.update("UPDATE reporting.cash_checkpoint SET money_xid='0',money_seq=0 WHERE singleton");
        importer.reconcile();
        assertEquals(committed, checkpoint());
        assertEquals(1, count("cash_movement"));
    }

    @Test
    void twoImportersDoNotPublishPartialCutsOrDuplicatePurchases() throws Exception {
        UUID order = order(false);
        pay(order, T);
        attempt(db, order, 1, "SUCCEEDED", false);
        var locked = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var slow = new LedgerSourceReader(new JdbcCommerceLedgerFeed(db)) {
            @Override public List<OrderInput> historyAfter(HistoryCursor cursor, int limit) {
                locked.countDown();
                try { assertTrue(resume.await(10, TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return super.historyAfter(cursor, limit);
            }
        };
        try (var executor = Executors.newSingleThreadExecutor()) {
            var running = executor.submit(new CashLedgerImporter(db, new DataSourceTransactionManager(source), slow, this::unidentifiedCodes)::reconcile);
            try {
                assertTrue(locked.await(10, TimeUnit.SECONDS));
                importer.reconcile();
                assertEquals(0, cut().commerceWatermark());
            } finally { resume.countDown(); }
            running.get(10, TimeUnit.SECONDS);
        }
        assertEquals(2, cut().commerceWatermark());
        assertEquals(1, count("cash_movement"));
        assertEquals(Set.of(order), ledger.read(cut(), PERIOD).paidOrderIds());
    }

    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM reporting." + table, Integer.class);
    }

    private String checkpoint() {
        return db.queryForObject("SELECT concat(money_xid,':',money_seq,':',watermark) FROM reporting.cash_checkpoint", String.class);
    }
}
