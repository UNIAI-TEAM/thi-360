package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import org.apache.commons.csv.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import vn.unicom.thi360.catalog.spi.CatalogLookup;
import vn.unicom.thi360.commerce.order.domain.*;
import vn.unicom.thi360.commerce.payment.application.PaymentOutcomeApplier;
import vn.unicom.thi360.commerce.payment.domain.PaymentState;
import vn.unicom.thi360.commerce.promotion.domain.DiscountType;
import vn.unicom.thi360.commerce.promotion.domain.PromotionScope;
import vn.unicom.thi360.commerce.promotion.infrastructure.PromotionRepository;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderLineSnapshot;
import vn.unicom.thi360.commerce.support.CommerceTestFixtures.OrderSnapshot;
import vn.unicom.thi360.reporting.ledger.CashLedgerImporter;

class ReportCsvContentIT extends ExportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier payments;
    @Autowired CashLedgerImporter importer;

    private CommerceTestFixtures commerce;

    @BeforeEach
    void initCommerce() {
        commerce = new CommerceTestFixtures(db, json, catalog, promotions, testSecuritySupport);
    }

    @AfterEach
    void cleanupCommerce() {
        if (commerce != null) {
            commerce.cleanup();
        }
    }

    @Test void authorizedAggregateIsOneParsedRecordAtOriginalCutAfterRefundReversal() throws Exception {
        var actor=owner();
        var buyer=commerce.createLearner(); var product=commerce.insertOnSaleProduct("HSA",120000,2);
        var order=commerce.insertStubOrder(buyer,product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,
                120000,Instant.now().plusSeconds(3600),null);
        var pay=commerce.insertStubPayment(order,1,120000,PaymentState.CREATED);
        assertEquals("00",payments.applyIpnOutcome(pay.id(),order.id(),
                Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode());
        UUID refund=UUID.randomUUID(); var then=Timestamp.from(Instant.now().minusSeconds(1));
        db.update("""
                INSERT INTO commerce.refund(id,vnp_request_id,payment_id,order_id,amount_vnd,kind,state,reason,
                    requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at)
                VALUES (?,?,?,?,50000,'API','SUCCEEDED','fixture','fixture',?,?,?,?,?)
                """,refund,refund.toString().replace("-",""),pay.id(),order.id(),then,then,refund.toString(),then,then);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            importer.reconcile();
            assertEquals(2, db.queryForObject("""
                    SELECT count(DISTINCT m.kind) FROM reporting.cash_movement m
                    JOIN reporting.cash_order_history h ON h.order_id=m.order_id
                    WHERE h.order_id=? AND h.product_id=? AND m.payment_id=?
                      AND (m.kind='PRIMARY' OR (m.kind='REFUND_PRIMARY' AND m.refund_id=?))
                      AND h.paid_at<=statement_timestamp() AND h.effective_at<=statement_timestamp()
                      AND m.confirmed_at<=statement_timestamp()
                    """, Integer.class, order.id(), product.examId(), pay.id(), refund));
        });
        var day=LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh"));
        var filter=Map.<String,Object>of("group","COMMERCE","fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),
                "product",Map.of("type","EXAM","id",product.examId()));
        var m1=snapshot(actor,filter); var id=UUID.fromString(m1.required("snapshotId").asText());
        assertEquals("v9",m1.required("definitionVersion").asText());
        assertEquals(70000,m1.at("/totals/net/value").longValue());
        assertFalse(m1.required("totals").has("reversed"));
        assertFalse(m1.required("totals").has("netRefund"));
        var job=queue(actor,id,UUID.randomUUID());
        db.update("UPDATE commerce.refund SET state='FAILED',vnp_transaction_status='09',finished_at=now(),updated_at=now() WHERE id=?",refund);
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            importer.reconcile();
            assertEquals(1, db.queryForObject("""
                    SELECT count(*) FROM reporting.cash_movement WHERE refund_id=? AND kind='REVERSAL'
                      AND confirmed_at <= statement_timestamp()
                    """, Integer.class, refund));
        });
        var m2=snapshot(actor,filter);
        assertEquals(120000,m2.at("/totals/net/value").longValue());
        assertFalse(m2.required("totals").has("reversed"));
        assertFalse(m2.required("totals").has("netRefund"));
        assertTrue(jobs.runOne());
        var csv=req("GET",path(job)+"/download",actor,null,null);
        assertEquals(200,csv.statusCode()); var raw=new String(csv.body(),StandardCharsets.UTF_8);
        try (var parser=CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get().parse(new StringReader(raw))) {
            assertEquals(List.of("people","paidOrders","quantity","primary","excess","gross","voucherDiscount","refund","net"),parser.getHeaderNames());
            var rows=parser.getRecords(); assertEquals(1,rows.size()); assertEquals("70000",rows.getFirst().get("net"));
            assertEquals("50000",rows.getFirst().get("refund"));
        }
        assertFalse(raw.contains(order.id().toString())); assertFalse(raw.contains(buyer.id().toString()));
        var manifest=req("GET",path(job)+"/download?format=description",actor,null,null);
        assertEquals(200,manifest.statusCode()); var meta=json.readTree(manifest.body());
        assertEquals(m1.required("watermarks"),meta.required("watermarks")); assertEquals(m1.required("filter"),meta.required("filter"));
        assertEquals(id.toString(),meta.required("snapshotId").asText()); assertEquals("VND",meta.at("/measures/net/unit").asText());
        assertEquals(1,meta.required("rowCount").intValue());
        var key=objectKey(job);
        var anon=http.send(java.net.http.HttpRequest.newBuilder(endpoint.resolve("/"+BUCKET+"/"+key)).GET().build(),
                java.net.http.HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(403,anon.statusCode()); assertArrayEquals(csv.body(),s3.getObjectAsBytes(b->b.bucket(BUCKET).key(key)).asByteArray());
        var entries=db.queryForList("""
                SELECT payload::text FROM shared.outbox_event WHERE topic='audit' AND payload->>'targetId'=?
                """,String.class,job.toString());
        var stages=new HashSet<String>();
        for (var entry:entries) {
            var event=json.readTree(entry); var after=event.required("after"); var result=after.required("result").asText();
            assertEquals(actor.id().toString(),event.required("actorId").asText());
            assertEquals("REPORT_EXPORT_"+result,event.required("action").asText());
            assertEquals(Set.of("groups","detail","scopeVersion","executor","result"),
                    json.convertValue(after,new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){}).keySet());
            assertEquals("COMMERCE",after.at("/groups/0").asText()); assertEquals("TOTALS",after.required("detail").asText());
            assertEquals(Set.of("RUNNING","READY").contains(result)?"WORKER":"REQUEST",after.required("executor").asText());
            stages.add(result);
        }
        assertTrue(stages.containsAll(List.of("QUEUED","RUNNING","READY","DOWNLOAD")));
    }
    @Test void noMatchingCashHasHeadersAndNoInventedZeros() throws Exception {
        var a=owner(); var id=queue(a,snapshot(a),UUID.randomUUID()); jobs.runOne();
        var csv=req("GET",path(id)+"/download",a,null,null); assertEquals(200,csv.statusCode());
        assertEquals("people,paidOrders,quantity,primary,excess,gross,voucherDiscount,refund,net\r\n",new String(csv.body(),StandardCharsets.UTF_8));
        var r=req("GET",path(id)+"/download?format=description",a,null,null); assertEquals(200,r.statusCode());
        var meta=json.readTree(r.body()); assertEquals(0,meta.required("rowCount").intValue());
        assertEquals("NO_MATCH",meta.at("/measures/net/availability").asText());
    }
    @Test void preV8CommerceSnapshotExpiresOnReopenAndExport() throws Exception {
        var a=owner(); var snap=snapshot(a);
        assertEquals(1,db.update("UPDATE reporting.applied_snapshot SET summary=jsonb_set(summary,'{result,definitionVersion}',to_jsonb('v7'::text)) WHERE id=?",snap));
        var read=req("GET",ROOT+"/snapshots/"+snap,a,null,null);
        assertEquals(410,read.statusCode());
        assertEquals("REPORT_SNAPSHOT_EXPIRED",json.readTree(read.body()).required("code").asText());
        var export=req("POST",EXPORT,a,Map.of("snapshotId",snap,"detail","TOTALS"),UUID.randomUUID());
        assertEquals(410,export.statusCode());
        assertEquals("REPORT_SNAPSHOT_EXPIRED",json.readTree(export.body()).required("code").asText());
    }
    @Test void dailyWindowsAndLateClassificationsUseOriginalVietnameseDates() throws Exception {
        var a=owner();
        var fixture=commerce;
        var product=fixture.insertOnSaleProduct("HSA",120000,2);
        var buyer=fixture.createLearner();
        var start=Instant.parse("2020-03-01T16:59:00Z");
        var order=fixture.insertStubOrder(buyer,product,OrderState.PAID,PaymentMethod.VNPAY,120000,null,start);
        db.update("INSERT INTO commerce.order_history(id,order_id,from_state,to_state,actor,reason,at) VALUES (?,?,'PENDING_PAYMENT','PAID','fixture','PAYMENT_SUCCEEDED',?)",
                UUID.randomUUID(),order.id(),Timestamp.from(start));
        movement(order.id(),1,start,120000,"SUCCEEDED",false);
        var extra=movement(order.id(),2,start.plusSeconds(86400),120000,"SUCCEEDED",true);
        var refund=UUID.randomUUID(); var at=Timestamp.from(start.plusSeconds(172800));
        db.update("""
                INSERT INTO commerce.refund(id,vnp_request_id,payment_id,order_id,amount_vnd,kind,state,reason,
                    requested_by,requested_at,finished_at,idempotency_key,created_at,updated_at)
                VALUES (?,?,?,?,120000,'API','SUCCEEDED','fixture','fixture',?,?,?,?,?)
                """,refund,refund.toString().replace("-",""),extra,order.id(),at,at,refund.toString(),at,at);
        importer.reconcile();
        assertNet(a,product.examId(),"2020-03-01","2020-03-01",120000);
        assertNet(a,product.examId(),"2020-03-02","2020-03-02",120000);
        assertNet(a,product.examId(),"2020-03-03","2020-03-03",-120000);
        assertNet(a,product.examId(),"2020-03-01","2020-03-03",120000);
        // The four late-payment examples use distinct orders: only one counted primary may exist per order.
        var late=fixture.insertOnSaleProduct("HSA",70000,2);
        var latePromo=fixture.createAutoPromotion("Late Discount",DiscountType.AMOUNT,10_000L,null,
                Instant.now().minusSeconds(600),Instant.now().plusSeconds(3600),null,PromotionScope.ALL);
        var day2=start.plusSeconds(86400);
        for (String decision:List.of("ACCEPTED","REJECTED","AUTO_EXCESS","IMMEDIATE_EXCESS")) {
            boolean hasEarlierPayment=decision.equals("AUTO_EXCESS") || decision.equals("IMMEDIATE_EXCESS");
            boolean paid=!decision.equals("REJECTED");
            long amount=switch(decision) { case "ACCEPTED"->40000; case "REJECTED"->20000; case "AUTO_EXCESS"->60000; default->70000; };
            long promoDiscount=70000-amount;
            UUID promoId=promoDiscount>0?latePromo.getId():null;
            var lateOrder=fixture.insertOrder(fixture.createLearner(),new OrderSnapshot(
                    paid?OrderState.PAID:OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,
                    List.of(OrderLineSnapshot.exam(late,1,late.attemptsGranted(),promoId,promoDiscount,0L,
                            List.of("OPT-A"),Map.of("aiExplanation",true))),
                    null,null,paid?day2:null,null,start));
            db.update("INSERT INTO commerce.order_history(id,order_id,to_state,actor,reason,at) VALUES (?,?,'PENDING_PAYMENT','fixture','ORDER_CREATED',?)",
                    UUID.randomUUID(),lateOrder.id(),Timestamp.from(start));
            if (paid) db.update("INSERT INTO commerce.order_history(id,order_id,from_state,to_state,actor,reason,at) VALUES (?,?,'PENDING_PAYMENT','PAID','fixture','PAYMENT_SUCCEEDED',?)",
                    UUID.randomUUID(),lateOrder.id(),Timestamp.from(day2));
            if (hasEarlierPayment) movement(lateOrder.id(),1,day2,amount,"SUCCEEDED",false);
            var id=movement(lateOrder.id(),hasEarlierPayment?2:1,start,amount,"FAILED",false);
            db.update("UPDATE commerce.payment SET late_success_review='PENDING',late_success_at=? WHERE id=?",Timestamp.from(start),id);
            db.update("UPDATE commerce.payment SET state='SUCCEEDED',is_duplicate=?,late_success_review=?,updated_at=? WHERE id=?",
                    !decision.equals("ACCEPTED"),decision.equals("IMMEDIATE_EXCESS")?null:decision,Timestamp.from(day2.plusSeconds(1)),id);
        }
        importer.reconcile();
        assertNet(a,late.examId(),"2020-03-02","2020-03-02",320000);
    }
    private UUID movement(UUID order,int sequence,Instant at,long amount,String state,boolean excess) {
        UUID id=UUID.randomUUID();
        db.update("""
                INSERT INTO commerce.payment(id,order_id,attempt_seq,txn_ref,vnp_create_date,vnp_expire_date,
                    amount_vnd,state,is_duplicate,created_at,updated_at)
                VALUES (?,?,?,?,'20200301165900','20200301171500',?,?,?, ?,?)
                """,id,order,sequence,id.toString(),amount,state,excess,Timestamp.from(at),Timestamp.from(at));
        return id;
    }
    private void assertNet(Actor a,UUID product,String from,String to,long expected) throws Exception {
        var snapshot=snapshot(a,Map.of("group","COMMERCE","fromDate",from,"toDate",to,
                "product",Map.of("type","EXAM","id",product)));
        assertEquals(expected,snapshot.at("/totals/net/value").longValue());
        var job=queue(a,UUID.fromString(snapshot.required("snapshotId").asText()),UUID.randomUUID());
        assertTrue(jobs.runOne());
        var csv=req("GET",path(job)+"/download",a,null,null); assertEquals(200,csv.statusCode());
        try (var parser=CSVFormat.RFC4180.builder().setHeader().setSkipHeaderRecord(true).get()
                .parse(new StringReader(new String(csv.body(),StandardCharsets.UTF_8)))) {
            var rows=parser.getRecords(); assertEquals(1,rows.size());
            assertEquals(Long.toString(expected),rows.getFirst().get("net"));
        }
    }
}
