package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import java.sql.Timestamp;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashLedgerCalendarIT extends CashLedgerReadFixture {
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
                    INSERT INTO commerce.purchase_order_item(id,order_id,exam_id,exam_version_no,exam_code,exam_name,attempts_granted)
                    VALUES (?,?,?,1,?,'Same name',1)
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
        assertEquals(new Totals(200000, 50000, 50000, 0, 40000), result.totals());
        assertEquals(200000, result.totals().net());
        assertEquals(120000, product(cut, ProductType.BUNDLE, bundle).totals().net());
        assertEquals(0, product(cut, ProductType.EXAM, child1).totals().net());
        assertEquals(0, product(cut, ProductType.EXAM, child2).totals().net());
        var voucherResult = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, null, voucher));
        assertEquals(80000, voucherResult.totals().net());
        assertEquals(40000, voucherResult.totals().voucherDiscount());
        // The fixture's display name is identical for every ID.
        UUID c = order(false);
        pay(c, T);
        attempt(db, c, 1, "SUCCEEDED", false);
        importer.reconcile();
        assertEquals(2, ledger.read(cut(), PERIOD).buyerIds().size());
        assertEquals(result, ledger.read(cut, PERIOD));
    }

    private Result product(Cut cut, ProductType type, UUID id) {
        return ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(type,id), null));
    }
}
