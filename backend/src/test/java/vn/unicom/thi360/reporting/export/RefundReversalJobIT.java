package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.time.*;
import java.nio.charset.StandardCharsets;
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

class RefundReversalJobIT extends ExportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired CashLedgerImporter importer;
    @jakarta.persistence.PersistenceContext jakarta.persistence.EntityManager fixtureEntityManager;
    static class Shape {
        static boolean exact(com.fasterxml.jackson.databind.JsonNode n,long value) {
            return n!=null && n.isIntegralNumber() && java.math.BigInteger.valueOf(value).equals(n.bigIntegerValue());
        }
        static boolean one(com.fasterxml.jackson.databind.JsonNode response,String field,long value) {
            var rows=response.path("sourceFields");
            return exact(response.path("total"),1) && rows.isArray() && rows.size()==1 &&
                    rows.get(0).isObject() && rows.get(0).size()==1 && exact(rows.get(0).get(field),value);
        }
    }
    record Proof(UUID snapshot,UUID job){}
    Proof export(Actor owner,UUID product,LocalDate day,String field,long magnitude) throws Exception {
        var request=Map.of("filterVersion",1,"filter",Map.of("group","COMMERCE","fromDate",day.toString(),"toDate",day.toString(),"product",Map.of("type","EXAM","id",product)));
        var res=req("POST",ROOT+"/snapshots/cash-source-fields",owner,request,null);assertEquals(200,res.statusCode());
        var selected=json.readTree(res.body());
        assertTrue(Shape.one(selected,field,magnitude),"Expected exactly one original integral field");
        var snap=UUID.fromString(selected.required("snapshotId").asText());
        var queued=req("POST",EXPORT,owner,Map.of("snapshotId",snap,"detail","ORDER_DETAILS","metric","cashSourceFields"),UUID.randomUUID());
        assertEquals(202,queued.statusCode());var id=UUID.fromString(json.readTree(queued.body()).required("jobId").asText());
        assertTrue(jobs.runOne());assertEquals("READY",stage(id));
        var get=req("GET",path(id)+"/download",owner,null,null);assertEquals(200,get.statusCode());
        String row=field.equals("refundAmountVnd")?","+magnitude+",":",,"+magnitude;
        var expected=("paymentAmountVnd,refundAmountVnd,reversalAmountVnd\r\n"+row+"\r\n").getBytes(StandardCharsets.UTF_8);
        assertTrue(Arrays.equals(expected,get.body()),"CSV failed exact field/empty-cell check");
        var desc=req("GET",path(id)+"/download?format=description",owner,null,null);assertEquals(200,desc.statusCode());
        assertTrue(Shape.exact(json.readTree(desc.body()).required("rowCount"),1));
        var out=evidence;
        Files.write(out.resolve(field+".csv"),get.body(),StandardOpenOption.CREATE_NEW);
        Files.write(out.resolve(field+"-description.json"),desc.body(),StandardOpenOption.CREATE_NEW);
        return new Proof(snap,id);
    }
    @org.junit.jupiter.api.io.TempDir Path evidence;
    @Test void savedRefundAndLinkedReversalUseDistinctOriginalDayFields(@Autowired org.springframework.context.ApplicationContext ctx) throws Exception {
        var owner=actor("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW");
        var fixture=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=fixture.insertOnSaleProduct("HSA",120000,2);var zone=ZoneId.of(ReportFilter.ZONE);
        var day=LocalDate.now(zone).minusDays(1);var previous=day.minusDays(2).atTime(12,0).atZone(zone).toInstant();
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
        var first=export(owner,product.examId(),day.minusDays(1),"refundAmountVnd",magnitude);
        db.update("update commerce.refund set state='FAILED',vnp_transaction_status='09',updated_at=? where id=?",java.sql.Timestamp.from(day.atTime(12,0).atZone(zone).toInstant()),refund);

        importer.reconcile();assertEquals(magnitude,movement(refund,order.id(),payment.id(),"REVERSAL"));
        var second=export(owner,product.examId(),day,"reversalAmountVnd",magnitude);
        assertNotEquals(first.snapshot(),second.snapshot());assertNotEquals(first.job(),second.job());
    }
    long movement(UUID refund,UUID order,UUID payment,String kind){
        return db.queryForObject("select amount_vnd from reporting.cash_movement where refund_id=? and order_id=? and payment_id=? and kind=?",Long.class,refund,order,payment,kind);
    }
}
