package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.reporting.ledger.CashLedgerImporter;
import vn.unicom.thi360.reporting.query.ReportFilter;

import vn.unicom.thi360.audit.spi.*;
import vn.unicom.thi360.reporting.metric.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.*;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.query.ReportFilter;


// Status polling and the export worker both perform independent live-permission reads.
@org.springframework.test.context.TestPropertySource(properties={"thi360.outbox.scheduling.enabled=false",
        "spring.datasource.hikari.maximum-pool-size=10"})
@org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="BOARD_HOST_STAGE",matches=".+")
class BoardJourneyIT extends ExportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired CashLedgerImporter importer;
    @Autowired MetricFactHistory history;
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager fixtureEntityManager;
    static final String origin = "http://localhost:39361";
    @org.springframework.test.context.DynamicPropertySource static void uiOrigin(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("thi360.security.admin-origins[0]",()->origin);
    }
    void support(Actor actor) {
        db.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'METRIC','SUPPORT')",actor.id());
        var a=UUID.randomUUID();var b=UUID.randomUUID();
        db.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'QUEUE',?),('APP',?,'QUEUE',?)",actor.id(),a.toString(),actor.id(),b.toString());
        var t=UUID.randomUUID();var at=Instant.parse("2018-07-01T17:01:00Z");var day=LocalDate.parse("2018-07-02");
        db.update("insert into support.ticket(id,owner_id,request_key,fingerprint,queue_id,category,channel,received_at) values (?,?,?,decode('00','hex'),?,'OTHER','WEB',?)",t,UUID.randomUUID(),UUID.randomUUID().toString(),a,java.sql.Timestamp.from(at));
        var event=new AuditEventView(UUID.randomUUID(),at,null,null,List.of(),AuditActorType.SYSTEM,"support","TICKET_RECEIVED","TICKET",t.toString(),null,null,Map.of("ticketId",t,"teamId",a),null,AuditOutcome.SUCCESS,null,null,null);
        var from=day.atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant();
        var period=Optional.of(new MetricFactHistory.ConfirmedPeriod(from,from.plusSeconds(86400)));
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,a),List.of(event),period);
        history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RECEIVED,b),List.of(),period);
        for (var queue : List.of(a,b))
            history.importBatch(new Partition(Dataset.OFFICIAL,Feed.TICKET_RESOLVED,queue),List.of(),period);

    }
    @Test void retainedReportJourneys(@Autowired org.springframework.context.ApplicationContext ctx) throws Exception {
        var root=Path.of(System.getenv("BOARD_HOST_STAGE")).toRealPath();
        var output=Path.of(System.getenv("BOARD_HOST_OUTPUT")).toRealPath();
        var ownerName="board."+UUID.randomUUID();var foreignName="board."+UUID.randomUUID();
        var ownerPass="Q7!"+UUID.randomUUID();var foreignPass="Q7!"+UUID.randomUUID();
        var owner=actorWithLogin(ownerName,ownerPass,"REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW","SUPPORT.VIEW");
        var foreign=actorWithLogin(foreignName,foreignPass,"REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW","SUPPORT.VIEW");
        assertNotEquals(owner.id(),foreign.id());support(owner);
        db.update("insert into identity.ops_group_grant(realm,principal_id,kind,group_key) values('APP',?,'METRIC','AI'),('APP',?,'METRIC','EXAM_LEARNING')",owner.id(),owner.id());
        // Coverage was available, then lost for AI only. The two support queues keep their proof.
        var ai = new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null);
        var from = LocalDate.parse("2018-07-02").atStartOfDay(ZoneId.of(ReportFilter.ZONE)).toInstant();
        long covered = history.importBatch(ai,List.of(),Optional.of(new MetricFactHistory.ConfirmedPeriod(from,from.plusSeconds(86400))));
        assertTrue(history.importBatch(ai,List.of(),Optional.empty()) > covered);
        var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2); var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE)).minusDays(1);
        reverse(seed(ctx,fixture,product,day));
        var cuts=seed(ctx,fixture,product,LocalDate.parse("2019-04-10"));
        var proc=new ProcessBuilder("node",System.getenv("BOARD_HOST_DRIVER")).directory(root.toFile()).inheritIO();
        var env=proc.environment();env.put("THI360_ADMIN_URL",origin);env.put("THI360_API_URL","http://127.0.0.1:"+port);
        env.put("BOARD_ACTORS",json.writeValueAsString(List.of(List.of(ownerName,ownerPass,owner.id()),List.of(foreignName,foreignPass,foreign.id()))));
        env.put("BOARD_DATES",json.writeValueAsString(List.of(day.minusDays(2),day.minusDays(1),day).stream().map(LocalDate::toString).toList()));
        var child=proc.start();
        UUID firstCut=null;
        boolean invalidated=false;
        try {
            // The child runs thirteen bounded browser tests, including startup and cleanup.
            var timeout=Instant.now().plus(Duration.ofMinutes(20));
            while(child.isAlive() && Instant.now().isBefore(timeout)){
                if(firstCut==null && Files.isRegularFile(output.resolve("reverse.request"))){
                    firstCut=UUID.fromString(Files.readString(output.resolve("reverse.request")).trim());
                    verifyCut(firstCut,owner.id(),cuts.day(),70000);
                    reverse(cuts);
                    Files.writeString(output.resolve("reverse.done"),firstCut.toString(),StandardOpenOption.CREATE_NEW);
                }
                if(firstCut!=null && !invalidated && Files.isRegularFile(output.resolve("expire.request"))){
                    UUID secondCut=UUID.fromString(Files.readString(output.resolve("expire.request")).trim());
                    assertNotEquals(firstCut,secondCut);
                    verifyCut(firstCut,owner.id(),cuts.day(),70000);
                    verifyCut(secondCut,owner.id(),cuts.day(),120000);
                    assertEquals(1,db.update("UPDATE reporting.applied_snapshot SET invalidated_at=now() WHERE id=? AND principal_id=? AND invalidated_at IS NULL",firstCut,owner.id()));
                    invalidated=true;
                    Files.writeString(output.resolve("expire.done"),secondCut.toString(),StandardOpenOption.CREATE_NEW);
                }
                jobs.runOne();child.waitFor(200,java.util.concurrent.TimeUnit.MILLISECONDS);
            }
            assertFalse(child.isAlive(),"bounded browser timeout");
            Files.writeString(output.resolve("driver.exit"),Integer.toString(child.exitValue()),StandardOpenOption.CREATE_NEW);
            assertEquals(0,child.exitValue());
            assertTrue(invalidated,"Both retained snapshots must be exercised by the browser");
        } finally {
            child.descendants().forEach(ProcessHandle::destroy);child.destroy();
        }
    }
    void verifyCut(UUID cut, UUID owner, LocalDate to, long net) throws Exception {
        var stored=json.readTree(db.queryForObject("SELECT coalesce(summary->'result',summary)::text FROM reporting.applied_snapshot WHERE id=? AND principal_id=? AND metric_group='COMMERCE'",String.class,cut,owner));
        assertEquals(to.minusDays(2).toString(),stored.at("/filter/fromDate").asText());
        assertEquals(to.toString(),stored.at("/filter/toDate").asText());
        assertEquals(net,stored.at("/totals/net/value").longValue());
    }

    record SourcePeriod(UUID order,UUID payment,UUID refund,LocalDate day) {}
    SourcePeriod seed(org.springframework.context.ApplicationContext ctx,CommerceTestFixtures fixture,CommerceTestFixtures.StoredTestProduct product,LocalDate day) {
        var zone=ZoneId.of(ReportFilter.ZONE);var previous=day.minusDays(2).atTime(12,0).atZone(zone).toInstant();
        var order=fixture.insertStubOrder(fixture.createLearner(),product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,120000,previous.plusSeconds(3600),null);
        var payment=fixture.insertStubPayment(order,1,120000,PaymentState.CREATED);
        var created=java.sql.Timestamp.from(previous.minusSeconds(300));
        db.update("update commerce.purchase_order set created_at=?,updated_at=? where id=?",created,created,order.id());
        db.update("update commerce.payment set created_at=?,updated_at=? where id=?",created,created,payment.id());
            var writer=new PaymentOutcomeApplier(
                    ctx.getBean(vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.order.infrastructure.OrderHistoryRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.payment.infrastructure.PaymentRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.payment.infrastructure.PaymentEventRepository.class),
                    ctx.getBean(vn.unicom.thi360.commerce.promotion.application.PromotionRedemptionService.class),
                    ctx.getBean(vn.unicom.thi360.audit.spi.AuditRecorder.class),fixtureEntityManager,
                    ctx.getBean(org.springframework.transaction.PlatformTransactionManager.class),Clock.fixed(previous,zone));
            assertEquals("00",writer.applyIpnOutcome(payment.id(),order.id(),Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode());
        var refund=UUID.randomUUID();var at=java.sql.Timestamp.from(day.minusDays(1).atTime(12,0).atZone(zone).toInstant());
        db.update("""
            insert into commerce.refund(id,order_id,payment_id,amount_vnd,kind,state,vnp_request_id,reason,requested_by,idempotency_key,requested_at,finished_at,created_at,updated_at)
            values(?,?,?,50000,'API','SUCCEEDED',?,'synthetic','synthetic',?,?,?,?,?)
            """,refund,order.id(),payment.id(),UUID.randomUUID().toString().replace("-",""),refund.toString(),at,at,at,at);

        importer.reconcile();
        long magnitude=db.queryForObject("select amount_vnd from commerce.refund where id=? and order_id=? and payment_id=? and state='SUCCEEDED'",Long.class,refund,order.id(),payment.id());
        assertTrue(magnitude>0);
        assertEquals(magnitude,movement(refund,order.id(),payment.id(),"REFUND_PRIMARY"));
        return new SourcePeriod(order.id(),payment.id(),refund,day);
    }
    void reverse(SourcePeriod c) {
        db.update("update commerce.refund set state='FAILED',vnp_transaction_status='09',updated_at=? where id=?",java.sql.Timestamp.from(c.day().atTime(12,0).atZone(ZoneId.of(ReportFilter.ZONE)).toInstant()),c.refund());

        importer.reconcile();assertEquals(50000L,movement(c.refund(),c.order(),c.payment(),"REVERSAL"));
    }
    long movement(UUID refund,UUID order,UUID payment,String kind){
        return db.queryForObject("select amount_vnd from reporting.cash_movement where refund_id=? and order_id=? and payment_id=? and kind=?",Long.class,refund,order,payment,kind);
    }
}
