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

    @Test
    void pinReturnsLastSuccessfulImportTimeInsteadOfCurrentReportClock() throws Exception {
        // Before any successful worker import, there is no recorded sync timestamp.
        var initial = ledger.pin();
        assertEquals(0L, initial.commerceWatermark());
        assertNull(initial.asOf());

        // A failed import must not advance synced_at.
        UUID order = order(false);
        pay(order, T);
        attempt(db, order, 1, "SUCCEEDED", false);
        db.execute("ALTER TABLE reporting.cash_checkpoint ADD CONSTRAINT test_fail_sync CHECK(watermark=0)");
        assertThrows(DataIntegrityViolationException.class, importer::reconcile);
        assertNull(ledger.pin().asOf());
        db.execute("ALTER TABLE reporting.cash_checkpoint DROP CONSTRAINT test_fail_sync");

        // After a successful import, pin().asOf() freezes at that import timestamp even as DB clock advances.
        importer.reconcile();
        var afterFirst = ledger.pin();
        assertNotNull(afterFirst.asOf());
        assertTrue(afterFirst.commerceWatermark() > 0L);

        Thread.sleep(50);
        var reopenedWithoutWorker = ledger.pin();
        assertEquals(afterFirst.asOf(), reopenedWithoutWorker.asOf());
        assertEquals(afterFirst.commerceWatermark(), reopenedWithoutWorker.commerceWatermark());

        // A subsequent successful worker run (even with 0 new rows) advances the sync timestamp.
        importer.reconcile();
        var afterSecond = ledger.pin();
        assertTrue(afterSecond.asOf().isAfter(afterFirst.asOf()));
        assertEquals(afterFirst.commerceWatermark(), afterSecond.commerceWatermark());
    }

    @Test
    void missingCheckpointReturnsEmptyCutAndImporterReseedsWithoutCollidingOnObserved() {
        UUID firstOrder = order(false);
        pay(firstOrder, T);
        attempt(db, firstOrder, 1, "SUCCEEDED", false);
        importer.reconcile();
        long initialWatermark = cut().commerceWatermark();
        assertTrue(initialWatermark >= 2L);

        db.update("DELETE FROM reporting.cash_checkpoint");

        var missingCut = ledger.pin();
        assertNull(missingCut.asOf());
        assertEquals(0L, missingCut.commerceWatermark());
        var emptyResult = ledger.read(missingCut, PERIOD);
        assertTrue(emptyResult.rows().isEmpty());
        assertEquals(0L, emptyResult.totals().net());

        UUID secondOrder = order(false);
        pay(secondOrder, T.plusSeconds(60));
        attempt(db, secondOrder, 1, "SUCCEEDED", false);
        importer.reconcile();

        var recovered = ledger.pin();
        assertNotNull(recovered.asOf());
        assertTrue(recovered.commerceWatermark() > initialWatermark);
        var recoveredResult = ledger.read(recovered, PERIOD);
        assertEquals(Set.of(firstOrder, secondOrder), recoveredResult.paidOrderIds());
        assertEquals(240000L, recoveredResult.totals().net());
    }

    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM reporting." + table, Integer.class);
    }

    private String checkpoint() {
        return db.queryForObject("SELECT concat(money_xid,':',money_seq,':',watermark) FROM reporting.cash_checkpoint", String.class);
    }
}
