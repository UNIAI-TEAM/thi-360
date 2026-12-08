package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashLedgerClassificationIT extends CashLedgerReadFixture {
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
}
