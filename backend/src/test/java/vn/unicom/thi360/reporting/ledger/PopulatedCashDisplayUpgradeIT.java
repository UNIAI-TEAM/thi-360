package vn.unicom.thi360.reporting.ledger;

import static org.junit.jupiter.api.Assertions.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

@Testcontainers
class PopulatedCashDisplayUpgradeIT {
    @Container static final PostgreSQLContainer<?> pg = new PostgreSQLContainer<>("postgres:16-alpine");

    @Test
    void populated1111KeepsBothOriginalRevisionsAndNullLabelsAfter1111point1() {
        var db = new JdbcTemplate(new DriverManagerDataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword()));
        var fly = Flyway.configure().dataSource(pg.getJdbcUrl(), pg.getUsername(), pg.getPassword())
                .defaultSchema("shared").schemas("shared","identity","catalog","audit","classroom","questionbank",
                        "exam","commerce","attempt","support","reporting").placeholders(Map.of("auditAppRole",pg.getUsername()));
        fly.target("202612031111").load().migrate();
        assertEquals(0, db.queryForObject("select count(*) from information_schema.columns where table_schema='reporting' and table_name='cash_movement' and column_name in ('payment_lookup_code','refund_lookup_code')",Integer.class));
        var order=UUID.randomUUID(); var attempt=UUID.randomUUID(); var refund=UUID.randomUUID();
        var primary=UUID.randomUUID(); var paidBack=UUID.randomUUID();
        db.update("insert into reporting.cash_movement(transition_id,observed,order_id,payment_id,kind,excess,amount_vnd,confirmed_at) values (?,1,?,?,'PRIMARY',false,120000,'2026-12-01 16:59:00Z')",primary,order,attempt);
        db.update("insert into reporting.cash_movement(transition_id,observed,order_id,payment_id,refund_id,kind,excess,amount_vnd,confirmed_at) values (?,2,?,?,?,'REFUND_PRIMARY',false,50000,'2026-12-01 17:00:00Z')",paidBack,order,attempt,refund);
        db.update("update reporting.cash_checkpoint set watermark=2 where singleton");
        var upgrade=fly.target("202612031111.1").load();
        assertEquals(1,upgrade.migrate().migrationsExecuted); upgrade.validate();
        var cash=new JdbcCashLedger(db);
        var date=LocalDate.of(2026,12,1);
        var win=new Window(date,date.plusDays(1),null,null,null);
        var asOf=Instant.parse("2026-12-03T00:00:00Z");
        assertEquals(120000,cash.read(new Cut(asOf,1),win).totals().net());
        var result=cash.read(new Cut(asOf,2),win);
        assertEquals(70000,result.totals().net()); assertEquals(2,result.rows().size());
        for (var detail:result.rows()) {
            assertNull(detail.movement().source().paymentLookupCode()); assertNull(detail.movement().source().refundLookupCode());
        }
        assertEquals(2,cash.pin().commerceWatermark());
        assertEquals(2,db.queryForObject("select count(*) from reporting.cash_movement where (observed=1 and transition_id=?) or (observed=2 and transition_id=?)",Integer.class,primary,paidBack));
        assertThrows(DataIntegrityViolationException.class,()->db.update("update reporting.cash_movement set refund_lookup_code='LATE' where transition_id=?",paidBack));
    }
}