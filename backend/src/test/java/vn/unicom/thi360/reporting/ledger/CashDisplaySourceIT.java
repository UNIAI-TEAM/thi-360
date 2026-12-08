package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import vn.unicom.thi360.commerce.ledgerfeed.JdbcCommerceLedgerFeed;
import vn.unicom.thi360.commerce.spi.CashMovementDisplaySource;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

class CashDisplaySourceIT extends LedgerPostgresFixture {
    private static final Window PERIOD = new Window(DAY, DAY.plusDays(2), null, null, null);

    @Test
    void issuedCodesStayWithTheirExactAttemptCommandAndPeerAcrossCuts() {
        exercise(false);
    }

    @Test
    void preIssuanceRefundStaysUnknownOnBothSidesDespiteAnotherKnownCommand() {
        var name = "historical_" + UUID.randomUUID().toString().replace("-", "");
        String prefix = "jdbc:postgresql://" + DB.getHost() + ":" + DB.getMappedPort(5432) + "/";
        db.execute("CREATE DATABASE " + name);
        source = new DriverManagerDataSource(prefix + name, DB.getUsername(), DB.getPassword());
        db = new JdbcTemplate(source);
        reader = new LedgerSourceReader(new JdbcCommerceLedgerFeed(db));
        migrations().target("202612031109.3").load().migrate();
        exercise(true);
    }

    private org.flywaydb.core.api.configuration.FluentConfiguration migrations() {
        return Flyway.configure().dataSource(source).defaultSchema("shared")
                .schemas("shared","identity","catalog","audit","classroom","questionbank","exam","commerce",
                        "attempt","support","reporting").placeholders(Map.of("auditAppRole", DB.getUsername()));
    }

    private void exercise(boolean historical) {
        var order = order(false);
        var first = attempt(db, order, 1, "SUCCEEDED", false);
        var second = attempt(db, order, 2, "SUCCEEDED", true);
        var command = refund(order, second, "SUCCEEDED", T.plusSeconds(60));
        if (historical) migrations().load().migrate();
        var other = refund(order, first, "SUCCEEDED", T.plusSeconds(60));
        String tt1 = tt(first), tt2 = tt(second), otherRf = rf(other), rf = rf(command);
        assertNotEquals(tt1, tt2);
        assertTrue(tt1.matches("TT-[0-9A-F]{16}") && tt2.matches("TT-[0-9A-F]{16}"));
        assertTrue(otherRf.matches("RF-[0-9A-F]{16}"));
        if (historical) assertNull(rf);
        else { assertTrue(rf.matches("RF-[0-9A-F]{16}")); assertNotEquals(otherRf, rf); }

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean(JdbcClient.class, () -> JdbcClient.create(db));
            var scanner = new ClassPathBeanDefinitionScanner(context, false);
            scanner.addIncludeFilter(new AssignableTypeFilter(CashMovementDisplaySource.class));
            scanner.scan("vn.unicom.thi360.commerce");
            context.refresh();
            var importer = new CashLedgerImporter(db, new DataSourceTransactionManager(source), reader,
                    context.getBean(CashMovementDisplaySource.class));
            var ledger = new JdbcCashLedger(db);
            importer.reconcile();
            var m1 = new Cut(T.plusSeconds(172800), ledger.pin().commerceWatermark());
            var saved = ledger.read(m1, PERIOD);
            assertEquals(4, saved.rows().size());
            assertEquals(tt1, row(saved, Kind.PRIMARY).movement().source().paymentLookupCode());
            assertEquals(tt2, row(saved, Kind.EXCESS).movement().source().paymentLookupCode());
            var original = row(saved, Kind.REFUND_EXCESS);
            assertEquals(command, original.movement().refundId());
            assertEquals(second, original.movement().paymentId());
            assertEquals(tt2, original.movement().source().paymentLookupCode());
            assertEquals(rf, original.movement().source().refundLookupCode());
            assertNull(original.linkedRefundOrReversal());
            assertEquals(otherRf, row(saved, Kind.REFUND_PRIMARY).movement().source().refundLookupCode());

            reject09(command);
            db.update("UPDATE reporting.cash_checkpoint SET money_xid='0',money_seq=0 WHERE singleton");
            importer.reconcile();
            var m2 = new Cut(m1.asOf(), ledger.pin().commerceWatermark());
            assertEquals(m1.commerceWatermark()+1, m2.commerceWatermark());
            var later = ledger.read(m2, PERIOD);
            var peer = row(later, Kind.REVERSAL);
            assertEquals(original.movement(), peer.linkedRefundOrReversal());
            assertEquals(peer.movement(), row(later, Kind.REFUND_EXCESS).linkedRefundOrReversal());
            assertEquals(original.movement().source().transitionId(), peer.movement().source().correctsId());
            assertEquals(command, peer.movement().refundId());
            assertEquals(second, peer.movement().paymentId());
            assertEquals(tt2, peer.movement().source().paymentLookupCode());
            assertEquals(rf, peer.movement().source().refundLookupCode());
            assertNull(row(later, Kind.REFUND_PRIMARY).linkedRefundOrReversal());
            assertEquals(saved, ledger.read(m1, PERIOD));
            assertEquals(saved, ledger.read(new Cut(T.plusSeconds(61), m2.commerceWatermark()), PERIOD));
        }
    }

    private String tt(UUID id) {
        return db.queryForObject("SELECT code FROM commerce.payment_lookup_code WHERE payment_id=?", String.class,id);
    }
    private String rf(UUID id) {
        return db.queryForObject("SELECT (SELECT code FROM commerce.refund_lookup_code WHERE refund_id=?)", String.class,id);
    }
    private static Detail row(Result result, Kind kind) {
        var rows = result.rows().stream().filter(d -> d.movement().kind()==kind).toList();
        assertEquals(1, rows.size());
        return rows.getFirst();
    }
}
