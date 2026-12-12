package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CartLedgerIT extends CashLedgerReadFixture {
    private record Ac11Fixture(UUID buyer, UUID examA, UUID bundleB, CartOrderCreated order, UUID primaryPayment) {}

    private Ac11Fixture setupPaidAc11Order() {
        UUID buyer = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID bundleB = UUID.randomUUID();
        var created = cartOrder(buyer, false, "WEB", null, List.of(
                new CartLineSpec("EXAM", examA, "EXAM-A", "Exam A", 2, List.of(
                        new CartUnitSpec(100_000L, null, 20_000L, 0L),
                        new CartUnitSpec(100_000L, null, 20_000L, 0L))),
                new CartLineSpec("BUNDLE", bundleB, "BUNDLE-B", "Bundle B", 1, List.of(
                        new CartUnitSpec(300_000L, null, 0L, 0L)))));
        pay(created.orderId(), T);
        UUID primaryPay = attempt(db, created.orderId(), 1, 460_000L, "SUCCEEDED", false);
        return new Ac11Fixture(buyer, examA, bundleB, created, primaryPay);
    }

    @Test
    void collectionByLine() {
        var fx = setupPaidAc11Order();
        importer.reconcile();
        var cut = cut();

        var total = ledger.read(cut, PERIOD);
        assertEquals(460_000L, total.totals().primary());
        assertEquals(460_000L, total.totals().net());
        assertEquals(Set.of(fx.order().orderId()), total.paidOrderIds());
        assertEquals(Set.of(fx.buyer()), total.buyerIds());
        assertEquals(3L, total.quantity());

        var winA = new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, fx.examA()), null);
        var filteredA = ledger.read(cut, winA);
        assertEquals(160_000L, filteredA.totals().primary());
        assertEquals(160_000L, filteredA.totals().net());
        assertEquals(2L, filteredA.quantity());
        assertEquals(Set.of(fx.order().orderId()), filteredA.paidOrderIds());
        assertTrue(CashDrill.capture(ledger, cut, winA, CashDrill.Metric.NET, 160_000L).isPresent());

        var winB = new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, fx.bundleB()), null);
        var filteredB = ledger.read(cut, winB);
        assertEquals(300_000L, filteredB.totals().primary());
        assertEquals(300_000L, filteredB.totals().net());
        assertEquals(1L, filteredB.quantity());
        assertEquals(Set.of(fx.order().orderId()), filteredB.paidOrderIds());
        assertTrue(CashDrill.capture(ledger, cut, winB, CashDrill.Metric.NET, 300_000L).isPresent());
    }

    @Test
    void lineReturnRefund() {
        var fx = setupPaidAc11Order();
        UUID lineA = fx.order().lineIds().get(0);
        UUID unitA2 = fx.order().unitIdsByLine().get(lineA).get(1);
        insertLineReturn(fx.order().orderId(), lineA, List.of(2), 80_000L, "COMPLETED", D2);
        UUID refId = refund(fx.order().orderId(), fx.primaryPayment(), "SUCCEEDED", D2, 80_000L, null);
        allocateUnitRefund(unitA2, refId, 80_000L, null, D2);
        importer.reconcile();
        var cut = cut();

        var filteredA = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, fx.examA()), null));
        assertEquals(160_000L, filteredA.totals().primary());
        assertEquals(80_000L, filteredA.totals().refund());
        assertEquals(80_000L, filteredA.totals().net());

        var filteredB = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, fx.bundleB()), null));
        assertEquals(300_000L, filteredB.totals().primary());
        assertEquals(0L, filteredB.totals().refund());
        assertEquals(300_000L, filteredB.totals().net());
        assertEquals(1, filteredB.rows().size());

        var total = ledger.read(cut, PERIOD);
        assertEquals(80_000L, total.totals().refund());
        assertEquals(380_000L, total.totals().net());
    }

    @Test
    void amountRefundAllocation() {
        var fx = setupPaidAc11Order();
        UUID lineA = fx.order().lineIds().get(0);
        UUID lineB = fx.order().lineIds().get(1);
        List<UUID> unitsA = fx.order().unitIdsByLine().get(lineA);
        UUID unitB1 = fx.order().unitIdsByLine().get(lineB).get(0);

        UUID refId = refund(fx.order().orderId(), fx.primaryPayment(), "SUCCEEDED", D2, 46_000L, null);
        UUID allocA1 = allocateUnitRefund(unitsA.get(0), refId, 8_000L, null, D2);
        UUID allocA2 = allocateUnitRefund(unitsA.get(1), refId, 8_000L, null, D2);
        UUID allocB1 = allocateUnitRefund(unitB1, refId, 30_000L, null, D2);
        importer.reconcile();
        var cutBeforeRev = cut();

        var filteredA = ledger.read(cutBeforeRev, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, fx.examA()), null));
        assertEquals(16_000L, filteredA.totals().refund());
        assertEquals(144_000L, filteredA.totals().net());

        var filteredB = ledger.read(cutBeforeRev, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, fx.bundleB()), null));
        assertEquals(30_000L, filteredB.totals().refund());
        assertEquals(270_000L, filteredB.totals().net());

        var total = ledger.read(cutBeforeRev, PERIOD);
        assertEquals(46_000L, total.totals().refund());
        assertEquals(414_000L, total.totals().net());

        allocateUnitRefund(unitsA.get(0), refId, -8_000L, allocA1, D3);
        allocateUnitRefund(unitsA.get(1), refId, -8_000L, allocA2, D3);
        allocateUnitRefund(unitB1, refId, -30_000L, allocB1, D3);
        reject09(refId);
        importer.reconcile();
        var cutAfterRev = cut();

        var afterA = ledger.read(cutAfterRev, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, fx.examA()), null));
        assertEquals(16_000L, afterA.totals().reversed());
        assertEquals(160_000L, afterA.totals().net());

        var afterB = ledger.read(cutAfterRev, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, fx.bundleB()), null));
        assertEquals(30_000L, afterB.totals().reversed());
        assertEquals(300_000L, afterB.totals().net());
    }

    @Test
    void excessByLine() {
        var fx = setupPaidAc11Order();
        UUID excessPay = attempt(db, fx.order().orderId(), 2, 460_000L, "SUCCEEDED", true);
        refund(fx.order().orderId(), excessPay, "SUCCEEDED", D2, 460_000L, null);
        importer.reconcile();
        var cut = cut();

        var filteredA = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, fx.examA()), null));
        assertEquals(160_000L, filteredA.totals().primary());
        assertEquals(160_000L, filteredA.totals().excess());
        assertEquals(160_000L, filteredA.totals().refund());
        assertEquals(160_000L, filteredA.totals().net());

        var filteredB = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, fx.bundleB()), null));
        assertEquals(300_000L, filteredB.totals().primary());
        assertEquals(300_000L, filteredB.totals().excess());
        assertEquals(300_000L, filteredB.totals().refund());
        assertEquals(300_000L, filteredB.totals().net());

        var total = ledger.read(cut, PERIOD);
        assertEquals(460_000L, total.totals().excess());
        assertEquals(460_000L, total.totals().refund());
        assertEquals(460_000L, total.totals().net());
    }

    @Test
    void importTwice() {
        var fx = setupPaidAc11Order();
        UUID excessPay = attempt(db, fx.order().orderId(), 2, 460_000L, "SUCCEEDED", true);
        refund(fx.order().orderId(), excessPay, "SUCCEEDED", D2, 460_000L, null);

        importer.reconcile();
        int historyCount = count("cash_order_history");
        int orderLineCount = count("cash_order_line");
        int movementCount = count("cash_movement");
        int allocationCount = count("cash_line_allocation");
        assertTrue(orderLineCount >= 2);
        assertEquals(6, allocationCount);
        var first = ledger.read(cut(), PERIOD);

        importer.reconcile();
        assertEquals(historyCount, count("cash_order_history"));
        assertEquals(orderLineCount, count("cash_order_line"));
        assertEquals(movementCount, count("cash_movement"));
        assertEquals(allocationCount, count("cash_line_allocation"));

        db.update("UPDATE reporting.cash_checkpoint SET money_xid='0',money_seq=0 WHERE singleton");
        importer.reconcile();
        assertEquals(historyCount, count("cash_order_history"));
        assertEquals(orderLineCount, count("cash_order_line"));
        assertEquals(movementCount, count("cash_movement"));
        assertEquals(allocationCount, count("cash_line_allocation"));
        assertEquals(first, ledger.read(cut(), PERIOD));
    }

    @Test
    void quantityMetric() {
        var fx = setupPaidAc11Order();
        UUID examC = UUID.randomUUID();
        var freeOrder = cartOrder(UUID.randomUUID(), true, "WEB", null, List.of(
                new CartLineSpec("EXAM", examC, "EXAM-C", "Exam C", 1, List.of(
                        new CartUnitSpec(50_000L, null, 50_000L, 0L)))));
        history(freeOrder.orderId(), null, "PAID", "FREE_ORDER_PAID", T);

        UUID lineA = fx.order().lineIds().get(0);
        UUID lineB = fx.order().lineIds().get(1);
        UUID unitA1 = fx.order().unitIdsByLine().get(lineA).get(0);
        UUID unitA2 = fx.order().unitIdsByLine().get(lineA).get(1);
        UUID unitB1 = fx.order().unitIdsByLine().get(lineB).get(0);
        insertLineReturn(fx.order().orderId(), lineA, List.of(2), 80_000L, "COMPLETED", T.plusSeconds(30));
        UUID refA2 = refund(fx.order().orderId(), fx.primaryPayment(), "SUCCEEDED", T.plusSeconds(30), 80_000L, null);
        allocateUnitRefund(unitA2, refA2, 80_000L, null, T.plusSeconds(30));
        importer.reconcile();

        var purchaseDay = new Window(DAY, DAY, null, null, null);
        var cut1 = cut();
        assertEquals(4L, ledger.read(cut1, purchaseDay).quantity());
        assertEquals(2L, ledger.read(cut1, new Window(DAY, DAY, null, new Product(ProductType.EXAM, fx.examA()), null)).quantity());
        assertEquals(1L, ledger.read(cut1, new Window(DAY, DAY, null, new Product(ProductType.BUNDLE, fx.bundleB()), null)).quantity());
        assertEquals(1L, ledger.read(cut1, new Window(DAY, DAY, null, new Product(ProductType.EXAM, examC), null)).quantity());

        UUID refRest = refund(fx.order().orderId(), fx.primaryPayment(), "SUCCEEDED", D3, 380_000L, null);
        allocateUnitRefund(unitA1, refRest, 80_000L, null, D3);
        allocateUnitRefund(unitB1, refRest, 300_000L, null, D3);
        db.update("UPDATE commerce.purchase_order SET state='REFUNDED',updated_at=? WHERE id=?",
                Timestamp.from(D3), fx.order().orderId());
        history(fx.order().orderId(), "PAID", "REFUNDED", "FULL_REFUND", D3);
        reject09(refA2);
        importer.reconcile();

        var cut2 = cut();
        assertEquals(4L, ledger.read(cut2, purchaseDay).quantity());
        assertEquals(2L, ledger.read(cut2, new Window(DAY, DAY, null, new Product(ProductType.EXAM, fx.examA()), null)).quantity());
        assertEquals(1L, ledger.read(cut2, new Window(DAY, DAY, null, new Product(ProductType.EXAM, examC), null)).quantity());
        assertEquals(0L, ledger.read(cut2, new Window(DAY.plusDays(2), DAY.plusDays(2), null, null, null)).quantity());
    }

    private int count(String table) {
        Integer n = db.queryForObject("SELECT count(*) FROM reporting." + table, Integer.class);
        return n == null ? 0 : n;
    }
}
