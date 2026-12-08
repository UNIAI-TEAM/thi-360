package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashLedgerRefundReversalIT extends CashLedgerReadFixture {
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
        var neverPaid = refund(order, pay, "PROCESSING", null);
        reject09(neverPaid);
        importer.reconcile();
        assertEquals(original, ledger.read(cut(), PERIOD));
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
        reject09(refund);
        reject09(neverPaid);
        importer.reconcile();
        assertEquals(m2, cut());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM reporting.cash_movement WHERE refund_id=?",Integer.class,neverPaid));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM reporting.cash_movement WHERE refund_id=?",Integer.class,refund));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE reporting.cash_movement SET confirmed_at=now() WHERE refund_id=?", refund));
        assertThrows(IllegalArgumentException.class, () -> ledger.read(new Cut(m2.asOf(), m2.commerceWatermark()+1), PERIOD));
    }
}
