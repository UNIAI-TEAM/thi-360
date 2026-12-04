package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import vn.unicom.thi360.commerce.ledgerfeed.JdbcCommerceLedgerFeed;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.HistoryCursor;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** Commits source changes on PostgreSQL, imports them, then reads through the same interface as REPORT. */
class CashLedgerPersistenceIT extends LedgerPostgresFixture {
    private CashLedgerImporter importer;
    private CashLedger ledger;
    private static final Instant D2 = T.plusSeconds(60), D3 = T.plusSeconds(86460);
    private static final Window PERIOD = new Window(DAY, DAY.plusDays(2), null, null, null);

    @BeforeEach
    void wireProjection() {
        importer = new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader);
        ledger = new JdbcCashLedger(db);
    }

    @Test
    void calendarUsesPaidAtForPurchaseAndEachConfirmedTransitionForCash() {
        UUID order = order(false, "WEB");
        pay(order, T);
        attempt(db, order, 1, "SUCCEEDED", false);
        UUID excess = attempt(db, order, 2, "FAILED", false);
        classify(excess, true, "REJECTED");
        var decision = UUID.randomUUID();
        assertEquals(1, db.update("""
                INSERT INTO commerce.refund_decision(id,payment_id,verified_claim_id,amount_vnd,approved_by,approved_at)
                SELECT ?,payment_id,id,120000,?,? FROM commerce.verified_refund_claim WHERE payment_id=?
                """, decision, UUID.randomUUID(), Timestamp.from(D2), excess));
        refund(order, excess, "SUCCEEDED", D3, 120000, decision);
        importer.reconcile();
        var cut = cut();
        assertEquals(List.of(120000L, 120000L, -120000L),
                List.of(daily(cut, 0).totals().net(), daily(cut, 1).totals().net(), daily(cut, 2).totals().net()));
        for (int offset = 0; offset < 3; offset++) {
            var day = DAY.plusDays(offset);
            var web = ledger.read(cut, new Window(day, day, Channel.WEB, null, null));
            assertEquals(daily(cut, offset), web);
            assertEquals(offset == 0 ? Set.of(order) : Set.of(), web.paidOrderIds());
            assertEquals(offset == 0 ? 1 : 0, web.buyerIds().size());
        }
        var total = ledger.read(cut, PERIOD);
        assertEquals(1, total.buyerIds().size());
        assertEquals(240000, total.totals().gross());
        assertEquals(120000, total.totals().refund());
        assertEquals(120000, total.totals().net());
        assertEquals(decision, daily(cut, 2).rows().getFirst().movement().decisionId());
        assertEquals(total, ledger.read(cut, new Window(DAY, DAY.plusDays(2), Channel.WEB, null, null)));
        var app = ledger.read(cut, new Window(DAY, DAY.plusDays(2), Channel.APP, null, null));
        assertTrue(app.paidOrderIds().isEmpty());
        assertEquals(0, app.totals().gross());
    }

    @Test
    void mobileAndHistoricalNullStaySeparateInCashAndPinnedOrderRelations() {
        var mobile = order(false, "MOBILE");
        var legacy = order(false);
        for (var id : List.of(mobile, legacy)) {
            pay(id, T);
            attempt(db, id, 1, "SUCCEEDED", false);
        }
        importer.reconcile();
        var first = cut();
        var app = ledger.read(first, new Window(DAY, DAY, Channel.APP, null, null));
        var unknown = ledger.read(first, new Window(DAY, DAY, Channel.UNKNOWN, null, null));
        assertEquals(Set.of(mobile), app.paidOrderIds());
        assertEquals(Set.of(legacy), unknown.paidOrderIds());
        assertEquals(120000, app.totals().net());
        assertEquals(120000, unknown.totals().net());
        var relations = new JdbcCashLedger(db).at(first, Set.of(mobile, legacy));
        assertEquals(Channel.APP, relations.present().get(mobile).order().channel());
        assertEquals(Channel.UNKNOWN, relations.present().get(legacy).order().channel());
        assertThrows(DataIntegrityViolationException.class, () -> db.update(
                "UPDATE commerce.purchase_order SET creation_channel='WEB' WHERE id=?", legacy));
        importer.reconcile();
        assertEquals(first, cut());
        assertEquals(relations, new JdbcCashLedger(db).at(first, Set.of(mobile, legacy)));
    }

    @Test
    void distinctBuyersOrdersFreeVouchersAndBundlesKeepTheirOriginalIds() {
        UUID a = order(false), b = order(false), pending = order(false), free = order(true);
        UUID buyer = UUID.randomUUID(), bundle = UUID.randomUUID(), child1 = UUID.randomUUID(), child2 = UUID.randomUUID();
        db.update("""
                INSERT INTO commerce.bundle(id,code,code_normalized,name,exam_kind_item_id,created_at,updated_at)
                VALUES (?,'B1','b1','Same name',?,now(),now())
                """, bundle, UUID.randomUUID());
        db.update("UPDATE commerce.purchase_order SET user_id=?,product_type='BUNDLE',exam_id=NULL,exam_version_no=NULL,bundle_id=? WHERE id=?",
                buyer, bundle, a);
        for (var child : List.of(child1, child2)) {
            db.update("""
                    INSERT INTO commerce.purchase_order_item(id,order_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted,result_view)
                    VALUES (?,?,?,1,?,'Same name',1,'SCORE')
                    """, UUID.randomUUID(), a, child, child.toString());
        }
        UUID voucher = UUID.randomUUID();
        db.update("""
                INSERT INTO commerce.promotion(id,kind,name,code,code_normalized,discount_type,discount_value,
                    starts_at,ends_at,combinable,scope,audience,status,created_at,updated_at)
                VALUES (?,'VOUCHER','Ledger','LESS','less','AMOUNT',40000,now(),now()+interval '1 day',false,
                    'ALL','ALL','ACTIVE',now(),now())
                """, voucher);
        db.update("UPDATE commerce.purchase_order SET user_id=?,voucher_id=?,voucher_discount_vnd=40000,amount_due_vnd=80000 WHERE id=?",
                buyer, voucher, b);
        history(pending, null, "PENDING_PAYMENT", "ORDER_CREATED", T);
        history(free, null, "PAID", "FREE_ORDER_PAID", T);
        pay(a, T);
        pay(b, D2);
        attempt(db, a, 1, "SUCCEEDED", false);
        finalized(b, 1, 80000, false, "ACCEPTED");
        UUID x = finalized(b, 2, 50000, true, "AUTO_EXCESS");
        refund(b, x, "SUCCEEDED", D2);
        importer.reconcile();
        var cut = cut();
        var result = ledger.read(cut, PERIOD);
        assertEquals(Set.of(buyer), result.buyerIds());
        assertEquals(Set.of(a, b), result.paidOrderIds());
        assertEquals(Set.of(free), result.freeOrderIds());
        assertEquals(Set.of(pending), result.pendingOrderIds());
        assertEquals(new Totals(200000, 50000, 50000, 0), result.totals());
        assertEquals(200000, result.totals().net());
        assertEquals(120000, product(cut, ProductType.BUNDLE, bundle).totals().net());
        assertEquals(0, product(cut, ProductType.EXAM, child1).totals().net());
        assertEquals(0, product(cut, ProductType.EXAM, child2).totals().net());
        assertEquals(80000, ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, null, voucher)).totals().net());
        // The fixture's display name is identical for every ID.
        UUID c = order(false);
        pay(c, T);
        attempt(db, c, 1, "SUCCEEDED", false);
        importer.reconcile();
        assertEquals(2, ledger.read(cut(), PERIOD).buyerIds().size());
        assertEquals(result, ledger.read(cut, PERIOD));
    }

    @Test
    void classificationAppearsAtDecisionAndLaterImportCannotChangePendingCut() {
        UUID a = order(false), r = order(false), x = order(false), i = order(false);
        for (UUID order : List.of(a, r, x, i)) history(order, null, "PENDING_PAYMENT", "ORDER_CREATED", T.minusSeconds(1));
        var aa = awaiting(a, 1, 40000);
        var rr = awaiting(r, 1, 20000);
        var xx = awaiting(x, 2, 60000);
        var ii = awaiting(i, 2, 70000);
        importer.reconcile();
        var before = cut();
        var old = ledger.read(before, PERIOD);
        assertEquals(Set.of(a,r,x,i), old.pendingOrderIds());
        assertEquals(0, old.totals().gross());
        assertTrue(old.paidOrderIds().isEmpty());
        classify(aa, false, "ACCEPTED");
        classify(rr, true, "REJECTED");
        finalized(x, 1, 60000, false, null);
        classify(xx, true, "AUTO_EXCESS");
        finalized(i, 1, 70000, false, null);
        classify(ii, true, null);
        for (UUID order : List.of(a,x,i)) pay(order, D2);
        importer.reconcile();
        var after = cut();
        assertEquals(new Totals(170000, 150000, 0, 0), daily(after, 1).totals());
        assertEquals(Set.of(a,x,i), daily(after, 1).paidOrderIds());
        assertEquals(0, daily(after, 0).totals().net());
        assertEquals(old, ledger.read(before, PERIOD));
        importer.reconcile();
        assertEquals(after, cut());
    }

    @Test
    void reversalUsesItsOwnDateAndRetainsSourceLinksAtM2ButNotM1() {
        UUID order = order(false);
        pay(order, T);
        var pay = attempt(db, order, 1, "SUCCEEDED", false);
        var refund = refund(order, pay, "SUCCEEDED", D2);
        importer.reconcile();
        var m1 = cut();
        var original = ledger.read(m1, PERIOD);
        assertEquals(70000, original.totals().net());
        assertNull(daily(m1, 1).rows().getFirst().linkedRefundOrReversal());
        reject09(refund);
        importer.reconcile();
        var m2 = cut();
        var onOriginalDay = daily(m2, 1).rows().getFirst();
        var reversal = daily(m2, 2).rows().getFirst();
        assertEquals(reversal.movement(), onOriginalDay.linkedRefundOrReversal());
        assertEquals(onOriginalDay.movement().source().transitionId(), reversal.movement().source().correctsId());
        assertEquals(0, ledger.read(m2, PERIOD).totals().netRefund());
        assertEquals(120000, ledger.read(m2, PERIOD).totals().net());
        assertEquals(new Totals(0, 0, 0, 50000), daily(m2, 2).totals());
        assertEquals(original, ledger.read(m1, PERIOD));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE reporting.cash_movement SET confirmed_at=now() WHERE refund_id=?", refund));
        assertThrows(IllegalArgumentException.class, () -> ledger.read(new Cut(m2.asOf(), m2.commerceWatermark()+1), PERIOD));
    }

    @Test
    void incompletePreFeedOrdersAndMissingPaidAtAreNotBackfilledFromTheOrderPrice() {
        UUID legacy = order(false), missingDate = order(false);
        pay(legacy, T); // paid order history, but no authoritative collection transition
        history(missingDate, "PENDING_PAYMENT", "PAID", "PAYMENT_SUCCEEDED", T);
        attempt(db, missingDate, 1, "SUCCEEDED", false); // confirmed cash but purchase_order.paid_at is absent
        importer.reconcile();
        var result = ledger.read(cut(), PERIOD);
        assertTrue(result.paidOrderIds().isEmpty());
        assertTrue(result.buyerIds().isEmpty());
        assertEquals(1, result.rows().size());
        assertEquals(missingDate, result.rows().getFirst().movement().orderId());
        assertEquals(120000, result.totals().net());
    }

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
            var running = executor.submit(new CashLedgerImporter(db, new DataSourceTransactionManager(source), slow)::reconcile);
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

    private Cut cut() { return new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark()); }
    private Result daily(Cut cut, int offset) {
        var day = DAY.plusDays(offset);
        return ledger.read(cut, new Window(day, day, null, null, null));
    }
    private Result product(Cut cut, ProductType type, UUID id) {
        return ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(type,id), null));
    }
    private void pay(UUID order, Instant at) {
        db.update("UPDATE commerce.purchase_order SET state='PAID',paid_at=? WHERE id=?", Timestamp.from(at), order);
        history(order, "PENDING_PAYMENT", "PAID", "PAYMENT_SUCCEEDED", at);
    }
    private UUID awaiting(UUID order, int seq, long vnd) {
        var id = attempt(db, order, seq, "FAILED", false);
        db.update("UPDATE commerce.payment SET amount_vnd=?,late_success_review='PENDING',late_success_at=? WHERE id=?",
                vnd, Timestamp.from(T), id);
        return id;
    }
    private UUID finalized(UUID order, int seq, long vnd, boolean excess, String decision) {
        var id = awaiting(order, seq, vnd);
        classify(id, excess, decision);
        return id;
    }
    private int count(String table) {
        return db.queryForObject("SELECT count(*) FROM reporting." + table, Integer.class);
    }
    private String checkpoint() {
        return db.queryForObject("SELECT concat(money_xid,':',money_seq,':',watermark) FROM reporting.cash_checkpoint", String.class);
    }
}
