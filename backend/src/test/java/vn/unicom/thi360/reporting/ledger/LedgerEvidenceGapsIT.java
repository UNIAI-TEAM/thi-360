package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Connection;
import java.sql.Timestamp;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class LedgerEvidenceGapsIT extends LedgerPostgresFixture {
    private static final Window PERIOD = new Window(DAY, DAY.plusDays(2), null, null, null);
    private CashLedgerImporter importer;
    private CashLedger ledger;

    @BeforeEach
    void connect() {
        importer = new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader, this::unidentifiedCodes);
        ledger = new JdbcCashLedger(db);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void earlierXidCorrectionCrossesPageBeforeRefundAndCanCrossPublishedCut(boolean keepGapOpen) throws Exception {
        var order = order(false);
        paidHistory(order);
        var payment = attempt(db, order, 1, "SUCCEEDED", false);
        importer.reconcile();
        Cut gapCut = null;
        UUID refund;
        try (var early = source.getConnection(); var gap = source.getConnection()) {
            var reverseTx = allocateXid(early);
            allocateXid(gap);
            refund = refund(order, payment, "SUCCEEDED", T.plusSeconds(60)); // newer xid commits first
            // This xid's 500th transition is the reversal. The original is on the following source page.
            assertEquals(499, reverseTx.update("""
                    INSERT INTO commerce.payment(id, order_id, attempt_seq, txn_ref, vnp_create_date,
                        vnp_expire_date, amount_vnd, state, is_duplicate, created_at, updated_at)
                    SELECT gen_random_uuid(), ?, n, gen_random_uuid()::text, '20261201165900','20261201171500',
                           1,'SUCCEEDED',true,?,? FROM generate_series(2,500) n
                    """, order, Timestamp.from(T), Timestamp.from(T)));
            var at = Timestamp.from(T.plusSeconds(86460));
            assertEquals(1, reverseTx.update("""
                    UPDATE commerce.refund SET state='FAILED',vnp_transaction_status='09',updated_at=?,finished_at=?
                    WHERE id=? AND state='SUCCEEDED'
                    """, at, at, refund));
            early.commit();
            if (keepGapOpen) {
                importer.reconcile();
                gapCut = cut();
                assertEquals(1, db.queryForObject("SELECT count(*) FROM reporting.cash_movement WHERE refund_id=?",
                        Integer.class, refund));
                assertEquals(new Totals(120000,499,0,0), ledger.read(gapCut, PERIOD).totals());
            }
            gap.commit();
        }
        importer.reconcile();
        var after = cut();
        var whole = ledger.read(after, PERIOD);
        assertEquals(new Totals(120000,499,50000,50000), whole.totals());
        var reversalDay = new Window(DAY.plusDays(2), DAY.plusDays(2), null, null, null);
        var day = ledger.read(after, reversalDay);
        assertEquals(50000, day.totals().net());
        var correction = day.rows().getFirst();
        assertEquals(refund, correction.movement().refundId());
        assertEquals(correction.linkedRefundOrReversal().source().transitionId(), correction.movement().source().correctsId());
        if (gapCut != null) {
            assertEquals(new Totals(120000,499,0,0), ledger.read(gapCut, PERIOD).totals());
            assertTrue(ledger.read(gapCut, reversalDay).rows().isEmpty());
        }
        importer.reconcile();
        assertEquals(after, cut());
        assertEquals(2, db.queryForObject("SELECT count(*) FROM reporting.cash_movement WHERE refund_id=?", Integer.class, refund));
    }

    @Test
    void confirmedCashWithoutAnyVisibleOrderHistorySurvivesUnfilteredCutButDoesNotInventDimensions() {
        var order = order(false);
        var payment = attempt(db, order, 1, "SUCCEEDED", false);
        importer.reconcile();
        var before = cut();
        var result = ledger.read(before, PERIOD);
        assertEquals(120000, result.totals().net());
        assertEquals(payment, result.rows().getFirst().movement().paymentId());
        assertTrue(result.buyerIds().isEmpty());
        assertTrue(result.paidOrderIds().isEmpty());
        assertTrue(result.freeOrderIds().isEmpty());
        assertTrue(result.pendingOrderIds().isEmpty());
        assertEquals(result, ledger.read(before, new Window(DAY, DAY.plusDays(2), Channel.UNKNOWN, null, null)));
        var product = new Product(ProductType.EXAM,
                db.queryForObject(
                        "SELECT exam_id FROM commerce.purchase_order_line WHERE order_id=? ORDER BY position ASC LIMIT 1",
                        UUID.class, order));
        assertTrue(ledger.read(before, new Window(DAY, DAY.plusDays(2), null, product, null)).rows().isEmpty());
        assertTrue(ledger.read(before, new Window(DAY, DAY.plusDays(2), Channel.WEB, null, null)).rows().isEmpty());
        assertTrue(ledger.read(before, new Window(DAY, DAY.plusDays(2), null, null, UUID.randomUUID())).rows().isEmpty());
        paidHistory(order); // backdated order evidence arrives only in the next local publication
        importer.reconcile();
        var after = ledger.read(cut(), new Window(DAY, DAY.plusDays(2), null, product, null));
        assertEquals(120000, after.totals().net());
        assertEquals(Set.of(order), after.paidOrderIds());
        assertEquals(result, ledger.read(before, PERIOD));
    }

    private Cut cut() { return new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark()); }
    private void paidHistory(UUID order) {
        db.update("UPDATE commerce.purchase_order SET state='PAID',paid_at=? WHERE id=?", Timestamp.from(T), order);
        history(order,"PENDING_PAYMENT","PAID","PAYMENT_SUCCEEDED",T);
    }
    private static JdbcTemplate allocateXid(Connection connection) throws Exception {
        connection.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
        connection.setAutoCommit(false);
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.queryForObject("SELECT pg_current_xact_id()::text", String.class);
        return jdbc;
    }
}
