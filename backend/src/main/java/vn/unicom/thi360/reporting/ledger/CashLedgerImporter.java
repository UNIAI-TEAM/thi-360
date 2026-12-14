package vn.unicom.thi360.reporting.ledger;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.HistoryCursor;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.MoneyCursor;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource;
import vn.unicom.thi360.reporting.ledger.LedgerSourceReader.OrderInput;

/** Publishes cash, order observations and the durable source cursor in the same commit. */
@Service
public class CashLedgerImporter {
    private static final Logger log = LoggerFactory.getLogger(CashLedgerImporter.class);
    private static final int PAGE = 500;
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;
    private final TransactionTemplate transaction;
    private final LedgerSourceReader source;
    private final CashMovementDisplaySource display;
    private record Position(MoneyCursor cursor, long watermark) {}

    public CashLedgerImporter(JdbcTemplate db, PlatformTransactionManager manager, LedgerSourceReader source,
            CashMovementDisplaySource display) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
        this.source = source;
        this.display = display;
        this.transaction = new TransactionTemplate(manager);
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void reconcile() {
        transaction.executeWithoutResult(status -> {
            if (!Boolean.TRUE.equals(db.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM reporting.cash_checkpoint WHERE singleton)", Boolean.class))) {
                int inserted = db.update("""
                        INSERT INTO reporting.cash_checkpoint (singleton, money_xid, money_seq, watermark)
                        VALUES (
                            true,
                            '0'::xid8,
                            0,
                            GREATEST(
                                COALESCE((SELECT max(observed) FROM reporting.cash_order_history), 0),
                                COALESCE((SELECT max(observed) FROM reporting.cash_movement), 0)
                            )
                        )
                        ON CONFLICT (singleton) DO NOTHING
                        """);
                if (inserted > 0) {
                    log.warn("Missing reporting.cash_checkpoint singleton row; re-seeded before cash ledger reconcile");
                }
            }
            var locked = db.query("""
                    SELECT money_xid::text, money_seq, watermark FROM reporting.cash_checkpoint
                    WHERE singleton FOR UPDATE SKIP LOCKED
                    """, (rs, n) -> new Position(new MoneyCursor(rs.getString(1), rs.getLong(2)), rs.getLong(3)));
            if (locked.isEmpty()) return;
            var before = locked.getFirst();
            long watermark = before.watermark;
            Instant maxObserved = null;
            HistoryCursor scanned = null;
            // History has no commit-order cursor. Rescan IDs in this consistent snapshot; never checkpoint event time.
            while (true) {
                var page = source.historyAfter(scanned, PAGE);
                if (page.isEmpty()) break;
                var ids = page.stream().map(o -> o.cursor().historyId()).toList();
                var known = new HashSet<>(named.queryForList(
                        "SELECT history_id FROM reporting.cash_order_history WHERE history_id IN (:ids)",
                        Map.of("ids", ids), UUID.class));
                for (var input : page) {
                    if (known.add(input.cursor().historyId())) {
                        insertOrder(input, ++watermark);
                        var o = input.order();
                        maxObserved = max(maxObserved, o.effectiveAt());
                        maxObserved = max(maxObserved, o.paidAt());
                        maxObserved = max(maxObserved, o.freeConfirmedAt());
                    }
                }
                scanned = page.getLast().cursor();
                if (page.size() < PAGE) break;
            }

            MoneyCursor cursor = before.cursor;
            while (true) {
                var page = source.moneyAfter(cursor, PAGE);
                if (page.isEmpty()) break;
                var unseen = new HashSet<UUID>();
                for (var input : page) unseen.add(input.movement().source().transitionId());
                unseen.removeAll(named.queryForList(
                        "SELECT transition_id FROM reporting.cash_movement WHERE transition_id IN (:ids)",
                        Map.of("ids", unseen), UUID.class));
                // Both commerce reads share the importing transaction's repeatable-read snapshot.
                var bindings = unseen.isEmpty() ? Map.<UUID, CashMovementDisplaySource.Binding>of()
                        : display.forTransitions(Set.copyOf(unseen));
                if (!bindings.keySet().equals(unseen)) {
                    throw new IllegalStateException("Display source did not identify the requested cash transitions");
                }
                for (var input : page) {
                    var m = input.movement();
                    cursor = input.cursor();
                    if (!unseen.remove(m.source().transitionId())) continue;
                    var binding = bindings.get(m.source().transitionId());
                    if (binding == null || !m.source().transitionId().equals(binding.transitionId())
                            || !m.orderId().equals(binding.orderId()) || !m.paymentId().equals(binding.paymentId())
                            || !Objects.equals(m.refundId(), binding.refundId())
                            || (m.refundId() == null && binding.refundLookupCode() != null)) {
                        throw new IllegalStateException("Display source disagrees with cash transition identity");
                    }
                    db.update("""
                            INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,
                                refund_id,decision_id,corrects_id,kind,excess,amount_vnd,confirmed_at,
                                payment_lookup_code,refund_lookup_code)
                            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                            """, m.source().transitionId(), ++watermark, m.orderId(), m.paymentId(), m.refundId(),
                            m.decisionId(), m.source().correctsId(), m.kind().name(), m.source().excess(),
                            m.vnd(), ts(m.confirmedAt()), binding.paymentLookupCode(), binding.refundLookupCode());
                    for (var share : m.lines()) {
                        db.update("""
                                INSERT INTO reporting.cash_line_allocation(transition_id,line_id,product_type,product_id,amount_vnd)
                                VALUES (?,?,?,?,?)
                                ON CONFLICT (transition_id, line_id) DO NOTHING
                                """, m.source().transitionId(), share.lineId(), share.product().type().name(),
                                share.product().id(), share.amountVnd());
                    }
                    maxObserved = max(maxObserved, m.confirmedAt());
                }
                if (page.size() < PAGE) break;
            }
            db.update("""
                    UPDATE reporting.cash_checkpoint
                    SET money_xid=CAST(? AS xid8), money_seq=?, watermark=?,
                        synced_at=GREATEST(COALESCE(synced_at, '-infinity'::timestamptz), statement_timestamp(),
                            COALESCE(CAST(? AS timestamptz), '-infinity'::timestamptz))
                    WHERE singleton
                    """, cursor.xid(), cursor.sequence(), watermark, ts(maxObserved));
        });
    }

    private void insertOrder(OrderInput input, long watermark) {
        var o = input.order();
        db.update("""
                INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                    voucher_id,voucher_discount_vnd,channel,bucket,created_at,effective_at,paid_at,free_confirmed_at)
                VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, input.cursor().historyId(), watermark, o.orderId(), o.buyerId(), o.product().type().name(),
                o.product().id(), o.voucherId(), o.voucherDiscountVnd(), o.channel().name(), o.bucket().name(),
                ts(o.createdAt()), ts(o.effectiveAt()), ts(o.paidAt()), ts(o.freeConfirmedAt()));
        for (var line : o.lines()) {
            db.update("""
                    INSERT INTO reporting.cash_order_line(history_id,line_id,position,product_type,product_id,
                        quantity,voucher_discount_vnd)
                    VALUES (?,?,?,?,?,?,?)
                    ON CONFLICT (history_id, line_id) DO NOTHING
                    """, input.cursor().historyId(), line.lineId(), line.position(), line.product().type().name(),
                    line.product().id(), line.quantity(), line.voucherDiscountVnd());
        }
    }

    private static Instant max(Instant a, Instant b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.isAfter(b) ? a : b;
    }

    private static Timestamp ts(Instant time) { return time == null ? null : Timestamp.from(time); }
}
