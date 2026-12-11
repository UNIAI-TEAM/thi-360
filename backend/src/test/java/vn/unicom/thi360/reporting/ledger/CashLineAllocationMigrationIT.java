package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.DriverManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.ApplicationFlyway;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

@Testcontainers
class CashLineAllocationMigrationIT {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    private static final Instant T = Instant.parse("2026-12-01T16:59:00Z");
    private static final Instant D2 = T.plusSeconds(60);
    private static final Instant D3 = T.plusSeconds(86460);
    private static final LocalDate DAY = LocalDate.parse("2026-12-01");

    private record IsolatedDb(DriverManagerDataSource dataSource, JdbcTemplate db,
            org.flywaydb.core.api.configuration.FluentConfiguration flyway) {}

    private IsolatedDb createPreMigrationDatabase() throws Exception {
        String name = "alloc_mig_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = "jdbc:postgresql://" + PG.getHost() + ":" + PG.getMappedPort(5432) + "/";
        try (var conn = DriverManager.getConnection(prefix + "postgres", PG.getUsername(), PG.getPassword());
             var st = conn.createStatement()) {
            st.execute("CREATE DATABASE " + name + " TEMPLATE template0");
        }
        String url = prefix + name;
        var fly = Flyway.configure().dataSource(url, PG.getUsername(), PG.getPassword())
                .defaultSchema("shared")
                .schemas(ApplicationFlyway.schemas())
                .placeholders(Map.of("auditAppRole", PG.getUsername()));
        fly.target("202612111800").load().migrate();
        var ds = new DriverManagerDataSource(url, PG.getUsername(), PG.getPassword());
        return new IsolatedDb(ds, new JdbcTemplate(ds), fly);
    }

    @Test
    void legacySingleLineExcessPreserved() throws Exception {
        var iso = createPreMigrationDatabase();
        var db = iso.db();

        UUID buyer = UUID.randomUUID();
        UUID examA = UUID.randomUUID();
        UUID orderId = UUID.randomUUID();
        UUID lineId = UUID.randomUUID();
        UUID primaryPay = UUID.randomUUID();
        UUID excessPay = UUID.randomUUID();
        UUID historyId = UUID.randomUUID();
        UUID trPrimary = UUID.randomUUID();
        UUID trExcess = UUID.randomUUID();

        new TransactionTemplate(new DataSourceTransactionManager(iso.dataSource())).executeWithoutResult(status -> {
            db.update("""
                    INSERT INTO commerce.purchase_order(id,code,user_id,buyer_username,buyer_full_name,product_type,
                        exam_id,exam_version_no,product_code,product_name,list_price_vnd,promotion_discount_vnd,
                        voucher_discount_vnd,discount_applied,amount_due_vnd,attempts_granted,payment_method,state,
                        paid_at,created_at,updated_at,creation_channel)
                    VALUES (?,'ORD-LEGACY-1',?,'legacy','Legacy User','EXAM',?,1,'EX-A','Exam A',100000,0,0,'NONE',
                        100000,1,'VNPAY','PAID',?,?,?,'WEB')
                    """, orderId, buyer, examA, Timestamp.from(T), Timestamp.from(T.minusSeconds(10)), Timestamp.from(T));
            db.update("""
                    INSERT INTO commerce.purchase_order_line(id,order_id,position,product_type,exam_id,exam_version_no,
                        product_code,product_name,option_codes,benefits,quantity,attempts_per_unit,created_at)
                    VALUES (?,?,1,'EXAM',?,1,'EX-A','Exam A','{}'::text[],'{}'::jsonb,1,1,?)
                    """, lineId, orderId, examA, Timestamp.from(T.minusSeconds(10)));
            db.update("""
                    INSERT INTO commerce.purchase_order_unit(id,line_id,order_id,ordinal,list_price_vnd,
                        promotion_discount_vnd,voucher_discount_vnd,amount_due_vnd)
                    VALUES (?,?,?,1,100000,0,0,100000)
                    """, UUID.randomUUID(), lineId, orderId);
        });

        db.update("""
                INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                    voucher_discount_vnd,channel,bucket,created_at,effective_at,paid_at)
                VALUES (?,1,?,?,'EXAM',?,0,'WEB','OTHER',?,?,?)
                """, historyId, orderId, buyer, examA,
                Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T));
        db.update("""
                INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,kind,excess,amount_vnd,confirmed_at)
                VALUES (?,2,?,?,'PRIMARY',false,100000,?),
                       (?,3,?,?,'EXCESS',true,100000,?)
                """, trPrimary, orderId, primaryPay, Timestamp.from(T),
                trExcess, orderId, excessPay, Timestamp.from(D2));
        db.update("UPDATE reporting.cash_checkpoint SET watermark=3, synced_at=? WHERE singleton",
                Timestamp.from(D3));

        var upgrade = iso.flyway().target("202612120200").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        upgrade.validate();

        assertEquals(1, db.queryForObject("SELECT count(*) FROM reporting.cash_order_line WHERE history_id=?", Integer.class, historyId));
        assertEquals(2, db.queryForObject("SELECT count(*) FROM reporting.cash_line_allocation WHERE line_id=?", Integer.class, lineId));

        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("UPDATE reporting.cash_line_allocation SET amount_vnd=1 WHERE transition_id=?", trExcess));
        assertThrows(DataIntegrityViolationException.class,
                () -> db.update("DELETE FROM reporting.cash_order_line WHERE history_id=?", historyId));

        var ledger = new JdbcCashLedger(db);
        var cut = new Cut(D3, 3L);
        var filteredA = ledger.read(cut, new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examA), null));
        assertEquals(100_000L, filteredA.totals().primary());
        assertEquals(100_000L, filteredA.totals().excess());
        assertEquals(200_000L, filteredA.totals().gross());
        assertEquals(1L, filteredA.quantity());
    }

    @Test
    void reportsUnchanged() throws Exception {
        var iso = createPreMigrationDatabase();
        var db = iso.db();

        UUID examA = UUID.randomUUID();
        UUID bundleB = UUID.randomUUID();
        UUID childExam = UUID.randomUUID();
        UUID examC = UUID.randomUUID();
        UUID voucherId = UUID.randomUUID();

        UUID buyer1 = UUID.randomUUID(), buyer2 = UUID.randomUUID(), buyer3 = UUID.randomUUID();
        UUID orderRev = UUID.randomUUID(), orderExcess = UUID.randomUUID(), orderBundle = UUID.randomUUID(),
                orderFree = UUID.randomUUID(), orderPending = UUID.randomUUID();
        UUID payRev = UUID.randomUUID(), payExcessMain = UUID.randomUUID(), payExcessDup = UUID.randomUUID(),
                payBundle = UUID.randomUUID();
        UUID refRev = UUID.randomUUID(), refExcess = UUID.randomUUID();
        UUID trRevMain = UUID.randomUUID(), trRevRef = UUID.randomUUID(), trRev09 = UUID.randomUUID();
        UUID trExMain = UUID.randomUUID(), trExDup = UUID.randomUUID(), trExRef = UUID.randomUUID();
        UUID trBundleMain = UUID.randomUUID();

        long obs = 0;
        db.update("""
                INSERT INTO reporting.cash_order_history(history_id,observed,order_id,buyer_id,product_type,product_id,
                    voucher_id,voucher_discount_vnd,channel,bucket,created_at,effective_at,paid_at,free_confirmed_at)
                VALUES (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'BUNDLE', ?, ?, 40000, 'APP', 'OTHER', ?, ?, ?, NULL),
                       (?,?,?,?, 'EXAM', ?, ?, 50000, 'WEB', 'FREE', ?, ?, NULL, ?),
                       (?,?,?,?, 'EXAM', ?, NULL, 0, 'WEB', 'PENDING', ?, ?, NULL, NULL)
                """,
                UUID.randomUUID(), ++obs, orderRev, buyer1, examA, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderExcess, buyer2, examA, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderBundle, buyer1, bundleB, voucherId, Timestamp.from(T.minusSeconds(10)), Timestamp.from(D2), Timestamp.from(D2),
                UUID.randomUUID(), ++obs, orderFree, buyer3, examC, voucherId, Timestamp.from(T.minusSeconds(10)), Timestamp.from(T), Timestamp.from(T),
                UUID.randomUUID(), ++obs, orderPending, buyer3, examA, Timestamp.from(T), Timestamp.from(T));

        db.update("""
                INSERT INTO reporting.cash_movement(transition_id,observed,order_id,payment_id,refund_id,corrects_id,
                    kind,excess,amount_vnd,confirmed_at)
                VALUES (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 120000, ?),
                       (?,?,?, ?, ?, NULL, 'REFUND_PRIMARY', false, 50000, ?),
                       (?,?,?, ?, ?, ?, 'REVERSAL', false, 50000, ?),
                       (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 100000, ?),
                       (?,?,?, ?, NULL, NULL, 'EXCESS', true, 100000, ?),
                       (?,?,?, ?, ?, NULL, 'REFUND_EXCESS', true, 100000, ?),
                       (?,?,?, ?, NULL, NULL, 'PRIMARY', false, 260000, ?)
                """,
                trRevMain, ++obs, orderRev, payRev, Timestamp.from(T),
                trRevRef, ++obs, orderRev, payRev, refRev, Timestamp.from(D2),
                trRev09, ++obs, orderRev, payRev, refRev, trRevRef, Timestamp.from(D3),
                trExMain, ++obs, orderExcess, payExcessMain, Timestamp.from(T),
                trExDup, ++obs, orderExcess, payExcessDup, Timestamp.from(D2),
                trExRef, ++obs, orderExcess, payExcessDup, refExcess, Timestamp.from(D3),
                trBundleMain, ++obs, orderBundle, payBundle, Timestamp.from(D2));

        long finalWatermark = obs;
        db.update("UPDATE reporting.cash_checkpoint SET watermark=?, synced_at=? WHERE singleton",
                finalWatermark, Timestamp.from(D3.plusSeconds(10)));

        Cut cut = new Cut(D3.plusSeconds(10), finalWatermark);
        Map<String, Window> matrix = new LinkedHashMap<>();
        matrix.put("all-3-days", new Window(DAY, DAY.plusDays(2), null, null, null));
        matrix.put("day-0", new Window(DAY, DAY, null, null, null));
        matrix.put("day-1", new Window(DAY.plusDays(1), DAY.plusDays(1), null, null, null));
        matrix.put("day-2", new Window(DAY.plusDays(2), DAY.plusDays(2), null, null, null));
        matrix.put("exam-A", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examA), null));
        matrix.put("bundle-B", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.BUNDLE, bundleB), null));
        matrix.put("child-exam", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, childExam), null));
        matrix.put("exam-C-free", new Window(DAY, DAY.plusDays(2), null, new Product(ProductType.EXAM, examC), null));
        matrix.put("voucher", new Window(DAY, DAY.plusDays(2), null, null, voucherId));

        Map<String, Result> before = new LinkedHashMap<>();
        for (var entry : matrix.entrySet()) {
            before.put(entry.getKey(), readLegacyPreMigration(db, cut, entry.getValue()));
        }

        var upgrade = iso.flyway().target("202612120200").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        upgrade.validate();

        Integer mismatched = db.queryForObject("""
                SELECT count(*) FROM reporting.cash_movement m
                WHERE m.amount_vnd <> COALESCE((
                    SELECT SUM(a.amount_vnd) FROM reporting.cash_line_allocation a
                    WHERE a.transition_id = m.transition_id
                ), 0)
                """, Integer.class);
        assertEquals(0, mismatched);

        var ledger = new JdbcCashLedger(db);
        for (var entry : matrix.entrySet()) {
            Result prev = before.get(entry.getKey());
            Result after = ledger.read(cut, entry.getValue());
            String label = entry.getKey();
            assertEquals(prev.buyerIds(), after.buyerIds(), label + " buyers");
            assertEquals(prev.paidOrderIds(), after.paidOrderIds(), label + " paidOrders");
            assertEquals(prev.freeOrderIds(), after.freeOrderIds(), label + " freeOrders");
            assertEquals(prev.pendingOrderIds(), after.pendingOrderIds(), label + " pendingOrders");
            assertEquals(prev.totals(), after.totals(), label + " totals");
            assertEquals(prev.rows().size(), after.rows().size(), label + " detail row count");
        }
        assertEquals(0L, ledger.read(cut, matrix.get("child-exam")).totals().gross());
        assertEquals(90_000L, ledger.read(cut, matrix.get("voucher")).totals().voucherDiscount());
    }

    private static Result readLegacyPreMigration(JdbcTemplate db, Cut cut, Window window) {
        var history = db.query("SELECT * FROM reporting.cash_order_history", (rs, n) ->
                new Observation<>(rs.getLong("observed"), new OrderVersion(
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("buyer_id", UUID.class),
                        new Product(ProductType.valueOf(rs.getString("product_type")), rs.getObject("product_id", UUID.class)),
                        rs.getObject("voucher_id", UUID.class),
                        rs.getLong("voucher_discount_vnd"),
                        Channel.valueOf(rs.getString("channel")),
                        OrderBucket.valueOf(rs.getString("bucket")),
                        rs.getTimestamp("created_at").toInstant(),
                        rs.getTimestamp("effective_at").toInstant(),
                        rs.getTimestamp("paid_at") == null ? null : rs.getTimestamp("paid_at").toInstant(),
                        rs.getTimestamp("free_confirmed_at") == null ? null : rs.getTimestamp("free_confirmed_at").toInstant())));
        var cash = db.query("SELECT * FROM reporting.cash_movement", (rs, n) ->
                new Observation<>(rs.getLong("observed"), new LedgerMovement(
                        rs.getObject("order_id", UUID.class),
                        rs.getObject("payment_id", UUID.class),
                        rs.getObject("refund_id", UUID.class),
                        rs.getObject("decision_id", UUID.class),
                        LedgerMovement.Kind.valueOf(rs.getString("kind")),
                        rs.getLong("amount_vnd"),
                        rs.getTimestamp("confirmed_at").toInstant(),
                        new LedgerMovement.Source(
                                rs.getObject("transition_id", UUID.class),
                                rs.getObject("corrects_id", UUID.class),
                                rs.getBoolean("excess"),
                                rs.getString("payment_lookup_code"),
                                rs.getString("refund_lookup_code")))));
        return LedgerProjection.read(cut, window, history, cash);
    }
}
