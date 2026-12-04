package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.MoneyCursor;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** The MONEY migration must be on the classpath; the suite never synthesizes a money_transition table. */
class LedgerSourceFeedIT extends LedgerPostgresFixture {
    @Test
    void earlierOpenXidBlocksLaterCommitAndPagingSurvivesSequenceInversionAndSameXid() throws Exception {
        UUID a = order(false), b = order(false), c = order(false);
        UUID first, second, third;
        try (var conn = source.getConnection()) {
            conn.setAutoCommit(false);
            var slow = new JdbcTemplate(new SingleConnectionDataSource(conn, true));
            slow.queryForObject("SELECT pg_current_xact_id()::text", String.class);
            third = attempt(db, c, 1, "SUCCEEDED", false);
            assertTrue(reader.moneyAfter(MoneyCursor.START, 1).isEmpty(), "later committed xid must wait");
            first = attempt(slow, a, 1, "SUCCEEDED", false);
            second = attempt(slow, b, 1, "SUCCEEDED", false);
            conn.commit();
        }
        var p1 = reader.moneyAfter(MoneyCursor.START, 1).getFirst();
        var p2 = reader.moneyAfter(p1.cursor(), 1).getFirst();
        var p3 = reader.moneyAfter(p2.cursor(), 1).getFirst();
        assertEquals(List.of(first, second, third), List.of(p1, p2, p3).stream().map(e -> e.movement().paymentId()).toList());
        assertEquals(p1.cursor().xid(), p2.cursor().xid());
        assertTrue(p3.cursor().sequence() < p1.cursor().sequence());
        assertEquals(List.of(p2), reader.moneyAfter(p1.cursor(), 1));
        assertTrue(reader.moneyAfter(p3.cursor(), 1).isEmpty());
    }

    @Test
    void failedPendingAndTheThreeLateClassificationsReadOnlyFinalizedTransitions() {
        UUID accepted = order(false), rejected = order(false), auto = order(false), alreadyPaid = order(false);
        UUID pa = attempt(db, accepted, 1, "FAILED", false), pr = attempt(db, rejected, 1, "FAILED", false);
        UUID px = attempt(db, auto, 1, "FAILED", false);
        db.update("UPDATE commerce.payment SET late_success_review='PENDING',late_success_at=?",
                Timestamp.from(T));
        assertTrue(reader.moneyAfter(MoneyCursor.START, 20).isEmpty());
        classify(pa, false, "ACCEPTED");
        classify(pr, true, "REJECTED");
        attempt(db, auto, 2, "SUCCEEDED", false);
        classify(px, true, "AUTO_EXCESS");
        attempt(db, alreadyPaid, 1, "SUCCEEDED", false);
        UUID duplicate = attempt(db, alreadyPaid, 2, "FAILED", false);
        classify(duplicate, true, null);
        classify(pa, false, "ACCEPTED"); // redelivery of an unchanged source state
        var cash = reader.moneyAfter(MoneyCursor.START, 20);
        assertEquals(6, cash.size());
        for (var row : cash) {
            boolean late = Set.of(pa, pr, px, duplicate).contains(row.movement().paymentId());
            if (late) assertEquals(T.plusSeconds(60), row.movement().confirmedAt());
            assertEquals(Set.of(pr, px, duplicate).contains(row.movement().paymentId()) ? Kind.EXCESS : Kind.PRIMARY,
                    row.movement().kind());
        }
    }

    @Test
    void successAnd09AreLinkedToOriginalSourceIdsAtTheirOwnVietnameseDatesAndCuts() {
        UUID order = order(false), free = order(true);
        history(order, null, "PENDING_PAYMENT", "ORDER_CREATED", T.minusSeconds(1));
        history(free, null, "PAID", "FREE_ORDER_PAID", T);
        var before = reader.historyAfter(null, 10);
        assertEquals(2, before.size());
        var observed = new ArrayList<Observation<OrderVersion>>();
        before.forEach(r -> observed.add(new Observation<>(1, r.order())));
        UUID pay = attempt(db, order, 1, "SUCCEEDED", false);
        db.update("UPDATE commerce.purchase_order SET state='PAID',paid_at=? WHERE id=?", Timestamp.from(T), order);
        history(order, "PENDING_PAYMENT", "PAID", "PAYMENT_SUCCEEDED", T);
        var allHistory = reader.historyAfter(null, 10);
        assertEquals(allHistory.subList(1, 3), reader.historyAfter(allHistory.getFirst().cursor(), 2));
        for (var r : allHistory) {
            if (before.stream().noneMatch(old -> old.cursor().equals(r.cursor()))) observed.add(new Observation<>(2, r.order()));
            else assertTrue(before.contains(r), "later payment must not rewrite the pending observation");
        }
        UUID refund = refund(order, pay, "SUCCEEDED", T.plusSeconds(60));
        var m1Rows = reader.moneyAfter(MoneyCursor.START, 10);
        assertEquals(2, m1Rows.size());
        var cash = new ArrayList<Observation<LedgerMovement>>();
        m1Rows.forEach(r -> cash.add(new Observation<>(2, r.movement())));
        var m1 = new Cut(T.plusSeconds(172800), 2);
        var m2 = new Cut(m1.asOf(), 3);
        var whole = new Window(DAY, DAY.plusDays(2), Channel.UNKNOWN, null, null);
        var result1 = LedgerProjection.read(m1, whole, observed, cash);
        assertEquals(70000, result1.totals().net());
        assertEquals(Set.of(order), result1.paidOrderIds());
        assertEquals(Set.of(free), result1.freeOrderIds());
        reject09(refund);
        UUID failed = refund(order, pay, "PROCESSING", null);
        reject09(failed); // no prior success
        var correction = reader.moneyAfter(m1Rows.getLast().cursor(), 10);
        assertEquals(1, correction.size());
        var reverse = correction.getFirst().movement();
        assertEquals(m1Rows.getLast().movement().source().transitionId(), reverse.source().correctsId());
        assertEquals(refund, reverse.refundId());
        assertEquals(T.plusSeconds(86460), reverse.confirmedAt());
        cash.add(new Observation<>(3, reverse));
        assertEquals(result1, LedgerProjection.read(m1, whole, observed, cash));
        assertEquals(120000, LedgerProjection.read(m2, whole, observed, cash).totals().net());
        var reversalDay = new Window(DAY.plusDays(2), DAY.plusDays(2), null, null, null);
        assertEquals(50000, LedgerProjection.read(m2, reversalDay, observed, cash).totals().net());
        var refundDay = new Window(DAY.plusDays(1), DAY.plusDays(1), null, null, null);
        assertEquals(reverse, LedgerProjection.read(m2, refundDay, observed, cash).rows().getFirst().linkedRefundOrReversal());
        assertEquals(Set.of(order), LedgerProjection.read(new Cut(m1.asOf(), 1), whole, observed, cash).pendingOrderIds());
    }

}
