package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.ledger.LedgerContractTest.id;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class LedgerReplayTest {
    private final Instant t = Instant.parse("2026-12-01T16:59:00Z");
    private final UUID order = id("order"), buyer = id("buyer"), payment = id("payment"), refund = id("refund");
    private final Product product = new Product(ProductType.EXAM, id("exam"));
    private final LocalDate day = LocalDate.parse("2026-12-01");
    private final Window both = new Window(day, day.plusDays(1), null, null, null);
    private final Cut end = new Cut(t.plusSeconds(3600), 12);
    private final OrderVersion paid = version(OrderBucket.OTHER, t, t);
    private final LedgerMovement primary = movement(Kind.PRIMARY, 120000, t);

    @Test
    void replayUsesObservationWatermarkEvenWhenLaterFactsHaveAnEarlierBusinessDate() {
        var m1 = new Cut(end.asOf(), 8);
        var original = movement(Kind.REFUND_PRIMARY, 50000, t.plusSeconds(1));
        var reverse = movement(Kind.REVERSAL, 50000, t.plusSeconds(180));
        var cash = List.of(obs(11, reverse), obs(4, original), obs(2, primary), obs(12, reverse));
        var history = List.of(obs(1, paid));
        var first = LedgerProjection.read(m1, both, history, cash);
        assertEquals(70000, first.totals().net());
        assertEquals(120000, LedgerProjection.read(end, both, history, cash).totals().net());
        assertEquals(first, LedgerProjection.read(m1, both, history, cash));
        var earlyTime = LedgerProjection.read(new Cut(t.plusSeconds(1), 12), both, history, cash);
        assertEquals(first, earlyTime);
    }

    @Test
    void pendingAtEarlierWatermarkEvenWhenPaidHistoryAndConfirmationAreNowAvailable() {
        var pending = version(OrderBucket.PENDING, t.minusSeconds(5), null);
        var history = List.of(obs(12, paid), obs(1, pending));
        var cash = List.of(obs(12, primary));
        var before = LedgerProjection.read(new Cut(end.asOf(), 8), both, history, cash);
        assertEquals(Set.of(order), before.pendingOrderIds());
        assertTrue(before.paidOrderIds().isEmpty());
        assertEquals(0, before.totals().net());
        var after = LedgerProjection.read(end, both, history, cash);
        assertEquals(Set.of(order), after.paidOrderIds());
        assertTrue(after.pendingOrderIds().isEmpty());
        assertEquals(before, LedgerProjection.read(new Cut(end.asOf(), 8), both, history, cash));
    }

    @Test
    void paidHistoryAndPrincipalHaveIndependentDaysAndFreeUsesConfirmationDay() {
        var midnight = t.plusSeconds(60);
        var afterMidnight = version(OrderBucket.OTHER, midnight, midnight);
        var free = new OrderVersion(id("FREE"), buyer, product, null, Channel.WEB, OrderBucket.FREE,
                t, midnight, t, midnight);
        var history = List.of(obs(1, afterMidnight), obs(1, free));
        var cash = List.of(obs(1, primary));
        var before = LedgerProjection.read(end, new Window(day, day, null, null, null), history, cash);
        assertEquals(120000, before.totals().primary());
        assertTrue(before.paidOrderIds().isEmpty());
        assertTrue(before.freeOrderIds().isEmpty());
        var tomorrow = day.plusDays(1);
        var after = LedgerProjection.read(end, new Window(tomorrow, tomorrow, null, null, null), history, cash);
        assertEquals(Set.of(order), after.paidOrderIds());
        assertEquals(Set.of(free.orderId()), after.freeOrderIds());
        assertEquals(0, after.totals().gross());
    }

    @Test
    void distinctRefundsOnTheSameAttemptKeepTheirOwnSuccessAndReversalLinks() {
        var first = movement(Kind.REFUND_PRIMARY, 30000, t);
        var second = new LedgerMovement(order, payment, id("second refund"), null, Kind.REFUND_PRIMARY, 20000, t);
        var reverse = movement(Kind.REVERSAL, 30000, t.plusSeconds(1));
        var result = LedgerProjection.read(end, both, List.of(obs(1, paid)),
                List.of(obs(2, primary), obs(3, first), obs(4, second), obs(5, reverse)));
        assertEquals(100000, result.totals().net());
        assertEquals(20000, result.totals().netRefund());
        assertEquals(first, result.rows().getLast().linkedRefundOrReversal());
        assertNull(result.rows().stream().filter(d -> d.movement().equals(second)).findFirst().orElseThrow()
                .linkedRefundOrReversal());
    }

    @Test
    void missingDatesAndExcessWithoutPaidHistoryCannotManufacturePurchases() {
        assertThrows(NullPointerException.class, () -> movement(Kind.REFUND_PRIMARY, 50000, null));
        var unpaid = version(OrderBucket.OTHER, t, null);
        var excess = movement(Kind.EXCESS, 120000, t);
        var result = LedgerProjection.read(end, both, List.of(obs(1, unpaid)), List.of(obs(2, excess)));
        assertTrue(result.paidOrderIds().isEmpty());
        assertEquals(new Totals(0, 120000, 0, 0), result.totals());
        assertTrue(LedgerProjection.read(end, both, List.of(obs(1, unpaid)),
                List.of(obs(2, primary))).paidOrderIds().isEmpty());
        assertTrue(LedgerProjection.read(end, both, List.of(obs(1, paid)), List.of()).paidOrderIds().isEmpty());
    }

    @Test
    void detailMarksMissingOrderEvidenceIndependentlyOfTheConfirmedCash() {
        var cash = List.of(obs(1, primary));
        var incomplete = LedgerProjection.read(end, both, List.of(), cash);
        assertTrue(incomplete.rows().getFirst().missingOrderHistory());
        assertEquals(120000, incomplete.totals().gross());
        assertTrue(incomplete.paidOrderIds().isEmpty());
        var complete = LedgerProjection.read(end, both, List.of(obs(2, paid)), cash);
        assertFalse(complete.rows().getFirst().missingOrderHistory());
    }

    @Test
    void reject09WithoutPriorSuccessNeverCreditsCashAndMismatched09CannotOffsetAnotherPayment() {
        var history = List.of(obs(1, paid));
        var reverse = movement(Kind.REVERSAL, 50000, t.plusSeconds(180));
        assertEquals(0, LedgerProjection.read(end, both, history, List.of(obs(3, reverse))).rows().size());
        var incorrect = new LedgerMovement(order, id("other"), refund, null, Kind.REFUND_PRIMARY, 50000, t);
        assertThrows(IllegalArgumentException.class,
                () -> LedgerProjection.read(end, both, history, List.of(obs(1, incorrect), obs(3, reverse))));
    }

    @Test
    void concurrentDuplicateDeliveriesWithDifferentObservationPositionsHaveOneTransition() {
        var deliveries = new ConcurrentLinkedQueue<Observation<LedgerMovement>>();
        IntStream.rangeClosed(1, 100).parallel().forEach(n -> deliveries.add(obs(n, primary)));
        var cut = new Cut(end.asOf(), 100);
        var result = LedgerProjection.read(cut, both, List.of(obs(1, paid)), deliveries);
        assertEquals(Set.of(order), result.paidOrderIds());
        assertEquals(1, result.rows().size());
        assertEquals(120000, result.totals().net());
        deliveries.add(obs(100, movement(Kind.EXCESS, 120000, t)));
        assertThrows(IllegalArgumentException.class, () -> LedgerProjection.read(cut, both, List.of(obs(1, paid)), deliveries));
    }

    @Test
    void sameDisplayNameDifferentIdsAndVoucherDiscountsDoNotMergePurchasesOrBecomeCash() {
        record Buyer(UUID id, String name) {}
        var a = new Buyer(buyer, "Nguyen An");
        var b = new Buyer(id("other buyer"), a.name());
        var voucher = id("voucher");
        var otherOrder = id("second order");
        var discounted = new OrderVersion(otherOrder, b.id(), product, voucher, 40000, null, OrderBucket.OTHER, t, t, t, null);
        var zero = new OrderVersion(id("FREE"), a.id(), product, voucher, 120000, null, OrderBucket.FREE, t, t, t, t);
        var pendingVoucher = new OrderVersion(id("PENDING"), a.id(), product, voucher, 50000, null, OrderBucket.PENDING, t, t, null, null);
        var second = new LedgerMovement(otherOrder, id("second attempt"), null, null, Kind.PRIMARY, 80000, t);
        var history = List.of(obs(1, paid), obs(2, discounted), obs(3, zero), obs(4, pendingVoucher));
        var cash = List.of(obs(4, primary), obs(5, second));
        var result = LedgerProjection.read(end, both, history, cash);
        assertEquals(Set.of(a.id(), b.id()), result.buyerIds());
        assertEquals(Set.of(order, otherOrder), result.paidOrderIds());
        assertEquals(Set.of(zero.orderId()), result.freeOrderIds());
        assertEquals(160000, result.totals().voucherDiscount());
        var subset = LedgerProjection.read(end, new Window(day, day, Channel.UNKNOWN, null, voucher), history, cash);
        assertEquals(Set.of(b.id()), subset.buyerIds());
        assertEquals(80000, subset.totals().net());
        assertEquals(160000, subset.totals().voucherDiscount());
        assertEquals(Set.of(zero.orderId()), subset.freeOrderIds());
        var appOnly = LedgerProjection.read(end, new Window(day, day, Channel.APP, null, null), history, cash);
        assertEquals(0, appOnly.totals().net());
        assertEquals(0, appOnly.totals().voucherDiscount());
    }

    @Test
    void lineAllocations() {
        var examA = new Product(ProductType.EXAM, id("exam-A"));
        var bundleB = new Product(ProductType.BUNDLE, id("bundle-B"));
        var lineA = id("line-A");
        var lineB = id("line-B");
        var voucher = id("voucher-multi");

        assertThrows(IllegalArgumentException.class, () -> new LedgerMovement(order, payment, null, null,
                Kind.PRIMARY, 460000, t, new LedgerMovement.Source(id("tr-bad"), null, false),
                List.of(new LedgerMovement.LineAllocation(lineA, examA, 160000))));

        var multiOrder = new OrderVersion(order, buyer, examA, voucher, 30000, Channel.WEB, OrderBucket.OTHER,
                t.minusSeconds(10), t, t, null, List.of(
                        new OrderLine(lineA, 1, examA, 2, 10000),
                        new OrderLine(lineB, 2, bundleB, 1, 20000)));
        var primaryMove = new LedgerMovement(order, payment, null, null, Kind.PRIMARY, 430000, t,
                new LedgerMovement.Source(id("tr-main"), null, false), List.of(
                        new LedgerMovement.LineAllocation(lineA, examA, 150000),
                        new LedgerMovement.LineAllocation(lineB, bundleB, 280000)));
        var refundMove = new LedgerMovement(order, payment, refund, null, Kind.REFUND_PRIMARY, 46000, t.plusSeconds(10),
                new LedgerMovement.Source(id("tr-ref"), null, false), List.of(
                        new LedgerMovement.LineAllocation(lineA, examA, 16000),
                        new LedgerMovement.LineAllocation(lineB, bundleB, 30000)));
        var reversalMove = new LedgerMovement(order, payment, refund, null, Kind.REVERSAL, 46000, t.plusSeconds(60),
                new LedgerMovement.Source(id("tr-rev"), id("tr-ref"), false), List.of(
                        new LedgerMovement.LineAllocation(lineA, examA, 16000),
                        new LedgerMovement.LineAllocation(lineB, bundleB, 30000)));

        var history = List.of(obs(1, multiOrder));
        var cashBeforeRev = List.of(obs(2, primaryMove), obs(3, refundMove));
        var resA = LedgerProjection.read(end, new Window(day, day.plusDays(1), null, examA, null), history, cashBeforeRev);
        assertEquals(150000, resA.totals().primary());
        assertEquals(16000, resA.totals().refund());
        assertEquals(134000, resA.totals().net());
        assertEquals(10000, resA.totals().voucherDiscount());
        assertEquals(2L, resA.quantity());

        var resB = LedgerProjection.read(end, new Window(day, day.plusDays(1), null, bundleB, null), history, cashBeforeRev);
        assertEquals(280000, resB.totals().primary());
        assertEquals(30000, resB.totals().refund());
        assertEquals(250000, resB.totals().net());
        assertEquals(20000, resB.totals().voucherDiscount());
        assertEquals(1L, resB.quantity());

        var cashWithRev = List.of(obs(2, primaryMove), obs(3, refundMove), obs(4, reversalMove));
        var afterA = LedgerProjection.read(end, new Window(day, day.plusDays(1), null, examA, null), history, cashWithRev);
        assertEquals(16000, afterA.totals().reversed());
        assertEquals(150000, afterA.totals().net());
        var afterAll = LedgerProjection.read(end, both, history, cashWithRev);
        assertEquals(430000, afterAll.totals().net());
        assertEquals(30000, afterAll.totals().voucherDiscount());
        assertEquals(3L, afterAll.quantity());
    }

    private OrderVersion version(OrderBucket bucket, Instant effectiveAt, Instant paidAt) {
        return new OrderVersion(order, buyer, product, null, Channel.WEB, bucket, t.minusSeconds(10),
                effectiveAt, paidAt, null);
    }
    private LedgerMovement movement(Kind kind, long amount, Instant time) {
        return new LedgerMovement(order, payment, kind == Kind.PRIMARY || kind == Kind.EXCESS ? null : refund,
                null, kind, amount, time);
    }
    private static <T> Observation<T> obs(long watermark, T value) { return new Observation<>(watermark, value); }
}
