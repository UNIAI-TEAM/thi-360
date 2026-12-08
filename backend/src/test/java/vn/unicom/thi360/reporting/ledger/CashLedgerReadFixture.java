package vn.unicom.thi360.reporting.ledger;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

abstract class CashLedgerReadFixture extends LedgerPostgresFixture {
    CashLedgerImporter importer;
    CashLedger ledger;
    static final Instant D2 = T.plusSeconds(60), D3 = T.plusSeconds(86460);
    static final Window PERIOD = new Window(DAY, DAY.plusDays(2), null, null, null);

    @BeforeEach
    void wireProjection() {
        importer = new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader, this::unidentifiedCodes);
        ledger = new JdbcCashLedger(db);
    }

    Cut cut() { return new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark()); }

    Result daily(Cut cut, int offset) {
        var day = DAY.plusDays(offset);
        return ledger.read(cut, new Window(day, day, null, null, null));
    }

    void pay(UUID order, Instant at) {
        db.update("UPDATE commerce.purchase_order SET state='PAID',paid_at=? WHERE id=?", Timestamp.from(at), order);
        history(order, "PENDING_PAYMENT", "PAID", "PAYMENT_SUCCEEDED", at);
    }

    UUID awaiting(UUID order, int seq, long vnd) {
        var id = attempt(db, order, seq, "FAILED", false);
        db.update("UPDATE commerce.payment SET amount_vnd=?,late_success_review='PENDING',late_success_at=? WHERE id=?",
                vnd, Timestamp.from(T), id);
        return id;
    }

    UUID finalized(UUID order, int seq, long vnd, boolean excess, String decision) {
        var id = awaiting(order, seq, vnd);
        classify(id, excess, decision);
        return id;
    }
}
