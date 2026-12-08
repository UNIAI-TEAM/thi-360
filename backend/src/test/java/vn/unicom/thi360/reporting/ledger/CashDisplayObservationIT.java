package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource.Binding;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** Tests the importer against a controlled display SPI; the cash feed, publication and cut reads use PostgreSQL. */
class CashDisplayObservationIT extends LedgerPostgresFixture {
    private static final Window PERIOD = new Window(DAY, DAY.plusDays(2), null, null, null);

    @Test
    void pinsAttemptAndRefundCommandLabelsOnceEvenWhenTheCursorIsReplayed() {
        var order = order(false);
        var firstAttempt = attempt(db, order, 1, "SUCCEEDED", false);
        var secondAttempt = attempt(db, order, 2, "SUCCEEDED", true);
        var refund = refund(order, secondAttempt, "SUCCEEDED", T.plusSeconds(60));
        var resolvedLater = new AtomicBoolean();
        var lookedUp = new HashSet<UUID>();
        var importer = importer(ids -> {
            assertTrue(TransactionSynchronizationManager.isActualTransactionActive());
            for (var id : ids) assertTrue(lookedUp.add(id), "Already published transition was looked up again");
            var bindings = unidentifiedCodes(ids);
            bindings.replaceAll((id, b) -> new Binding(id, b.orderId(), b.paymentId(), b.refundId(),
                    b.paymentId().equals(secondAttempt) ? "TT-SECOND" : resolvedLater.get() ? "TT-LATE" : null,
                    b.refundId() == null ? null : "REFUND-COMMAND"));
            return bindings;
        });
        importer.reconcile();
        var ledger = new JdbcCashLedger(db);
        var m1 = new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark());
        var original = ledger.read(m1, PERIOD);
        var primary = detail(original, Kind.PRIMARY);
        assertEquals(firstAttempt, primary.movement().paymentId());
        assertNull(primary.movement().source().paymentLookupCode());
        var excess = detail(original, Kind.EXCESS).movement();
        assertEquals(secondAttempt, excess.paymentId());
        assertEquals("TT-SECOND", excess.source().paymentLookupCode());
        assertNull(excess.source().refundLookupCode());
        var success = detail(original, Kind.REFUND_EXCESS);
        assertEquals(refund, success.movement().refundId());
        assertEquals("REFUND-COMMAND", success.movement().source().refundLookupCode());
        assertNull(success.linkedRefundOrReversal());

        resolvedLater.set(true);
        reject09(refund);
        db.update("UPDATE reporting.cash_checkpoint SET money_xid='0',money_seq=0 WHERE singleton");
        importer.reconcile();
        var m2 = new Cut(m1.asOf(), ledger.pin().commerceWatermark());
        assertEquals(m1.commerceWatermark() + 1, m2.commerceWatermark());
        var updated = ledger.read(m2, PERIOD);
        assertEquals(primary, detail(updated, Kind.PRIMARY));
        var correction = detail(updated, Kind.REVERSAL).movement();
        assertEquals(success.movement().source().transitionId(), correction.source().correctsId());
        assertEquals(refund, correction.refundId());
        assertEquals("REFUND-COMMAND", correction.source().refundLookupCode());
        assertEquals("TT-SECOND", correction.source().paymentLookupCode());
        assertEquals(correction, detail(updated, Kind.REFUND_EXCESS).linkedRefundOrReversal());
        assertEquals(original, ledger.read(m1, PERIOD));
        assertEquals(4, lookedUp.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"missing", "transition", "order", "payment", "refund", "refundCode"})
    void inconsistentBindingRollsBackThePublication(String error) {
        var order = order(false);
        history(order, null, "PENDING_PAYMENT", "ORDER_CREATED", T);
        attempt(db, order, 1, "SUCCEEDED", false);
        var bad = importer(ids -> {
            if (error.equals("missing")) return Map.of();
            var b = unidentifiedCodes(ids).values().iterator().next();
            var wrong = UUID.randomUUID();
            return Map.of(b.transitionId(), new Binding(error.equals("transition") ? wrong : b.transitionId(),
                    error.equals("order") ? wrong : b.orderId(), error.equals("payment") ? wrong : b.paymentId(),
                    error.equals("refund") ? wrong : null, "TT-1", error.equals("refundCode") ? "UNRELATED" : null));
        });
        assertThrows(IllegalStateException.class, bad::reconcile);
        assertEquals(0L, new JdbcCashLedger(db).pin().commerceWatermark());
        assertEquals("0:0", db.queryForObject(
                "SELECT concat(money_xid,':',money_seq) FROM reporting.cash_checkpoint", String.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM reporting.cash_movement", Integer.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM reporting.cash_order_history", Integer.class));
    }

    @Test
    void newlyEvidencedRefundCodeDoesNotFillTheOriginalNull() {
        var order = order(false);
        var pay = attempt(db, order, 1, "SUCCEEDED", false);
        var refund = refund(order, pay, "SUCCEEDED", T.plusSeconds(60));
        var issued = new AtomicBoolean();
        var importer = importer(ids -> {
            var bindings = unidentifiedCodes(ids);
            bindings.replaceAll((id, b) -> new Binding(id, b.orderId(), b.paymentId(), b.refundId(), null,
                    issued.get() && refund.equals(b.refundId()) ? "REFUND-COMMAND" : null));
            return bindings;
        });
        var ledger = new JdbcCashLedger(db);
        importer.reconcile();
        var m1 = new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark());
        var earlier = ledger.read(m1, PERIOD);
        issued.set(true);
        reject09(refund);
        importer.reconcile();
        var later = ledger.read(new Cut(m1.asOf(), ledger.pin().commerceWatermark()), PERIOD);
        var original = detail(later, Kind.REFUND_PRIMARY);
        assertNull(original.movement().source().refundLookupCode());
        assertEquals("REFUND-COMMAND", original.linkedRefundOrReversal().source().refundLookupCode());
        assertEquals(earlier, ledger.read(m1, PERIOD));
    }

    private CashLedgerImporter importer(CashMovementDisplaySource display) {
        return new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader, display);
    }

    private static Detail detail(Result result, Kind kind) {
        var matches = result.rows().stream().filter(d -> d.movement().kind() == kind).toList();
        assertEquals(1, matches.size());
        return matches.getFirst();
    }
}
