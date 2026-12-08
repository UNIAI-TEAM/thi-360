package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.ledger.CashDrill.Metric.NET;
import static vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind.*;
import static vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CashDrillTest {
    static UUID id(int n) { return new UUID(0, n); }
    static Instant day(int n) { return Instant.parse("2026-12-0" + n + "T04:00:00Z"); }
    static final Window period = new Window(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-03"),
            Channel.WEB, null, null);
    static final Cut m1 = new Cut(day(3), 3), m2 = new Cut(day(3), 4);
    static LedgerMovement movement(LedgerMovement.Kind kind, int n, UUID corrects) {
        return new LedgerMovement(id(10), id(11), kind == PRIMARY ? null : id(12), null, kind,
                kind == PRIMARY ? 120000 : 50000, day(n), new LedgerMovement.Source(id(n), corrects, false));
    }
    static final class Reader implements CashLedger {
        final List<Observation<LedgerMovement>> cash = new ArrayList<>(List.of(
                new Observation<>(4, movement(REVERSAL, 3, id(2))),
                new Observation<>(2, movement(PRIMARY, 1, null)),
                new Observation<>(3, movement(REFUND_PRIMARY, 2, null))));
        public Cut pin() { throw new AssertionError("never repin"); }
        public Result read(Cut cut, Window w) {
            var order = new OrderVersion(id(10), id(20), new Product(ProductType.EXAM, id(30)), null,
                    Channel.WEB, OrderBucket.OTHER, day(1), day(1), day(1), null);
            return LedgerProjection.read(cut, w, List.of(new Observation<>(1, order)), cash);
        }
    }

    @Test void signedCellsAndStablePagesAtEachOriginalCut() {
        var reader = new Reader();
        var first = CashDrill.capture(reader, m1, period, NET, 70000).orElseThrow();
        var later = CashDrill.capture(reader, m2, period, NET, 120000).orElseThrow();
        Collections.reverse(reader.cash);
        assertEquals(List.of(120000L, -50000L), first.entries().stream().map(CashDrill.Entry::signedVnd).toList());
        assertNull(first.entries().get(1).evidence().linkedRefundOrReversal());
        assertEquals(first.entries(), CashDrill.page(reader, first, 0, 2).orElseThrow());
        var page = CashDrill.page(reader, later, 2, 1).orElseThrow();
        assertEquals(50000, page.getFirst().signedVnd());
        var detail = page.getFirst().evidence();
        assertEquals(4, detail.observationRevision());
        assertEquals(3L, detail.linkedObservationRevision().longValue());
        assertEquals(detail.linkedRefundOrReversal().source().transitionId(), detail.movement().source().correctsId());
        assertNull(detail.movement().source().paymentLookupCode());
        assertNull(detail.linkedRefundOrReversal().source().refundLookupCode());
        var reversalDay = new Window(period.to(), period.to(), Channel.WEB, null, null);
        for (var metric : CashDrill.Metric.values()) {
            long expected = switch (metric) {
                case NET, REVERSED -> 50000; case NET_REFUND -> -50000; default -> 0;
            };
            assertTrue(CashDrill.capture(reader, m2, reversalDay, metric, expected).isPresent());
        }
        assertTrue(CashDrill.capture(reader, new Cut(day(2), 4), period, NET, 70000).isPresent());
        assertTrue(CashDrill.capture(reader, m2, period, NET, 70000).isEmpty());
        assertTrue(CashDrill.capture(reader, m2, new Window(period.from(), period.to(), Channel.APP, null, null),
                NET, 120000).isEmpty());
    }

    @Test void changedRevisionIdentityMissingAndIncompatibleEvidenceInvalidateWholePage() {
        var reader = new Reader();
        var original = CashDrill.capture(reader, m2, period, NET, 120000).orElseThrow();
        var r = reader.cash.getFirst().fact();
        reader.cash.set(0, new Observation<>(3, r));
        assertTrue(CashDrill.page(reader, original, 0, 1).isEmpty());
        reader.cash.set(0, new Observation<>(4, new LedgerMovement(r.orderId(), r.paymentId(), r.refundId(), null,
                r.kind(), r.vnd(), r.confirmedAt(), new LedgerMovement.Source(id(80), id(2), false))));
        assertTrue(CashDrill.page(reader, original, 0, 1).isEmpty());
        reader.cash.set(0, new Observation<>(4, movement(REVERSAL, 3, id(99))));
        assertTrue(CashDrill.page(reader, original, 0, 1).isEmpty());
        reader.cash.removeFirst();
        reader.cash.removeLast();
        assertTrue(CashDrill.page(reader, original, 0, 1).isEmpty()); // Same amount; missing refund/09 pair.
    }
}
