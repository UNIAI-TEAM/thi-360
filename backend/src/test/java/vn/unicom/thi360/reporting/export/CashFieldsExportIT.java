package vn.unicom.thi360.reporting.export;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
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

class CashFieldsExportIT extends ExportHttpFixture {
    @Autowired CatalogLookup catalog;
    @Autowired PromotionRepository promotions;
    @Autowired PaymentOutcomeApplier payments;
    @Autowired CashLedgerImporter importer;
    static final int PRICE=120000;
    record Sample(Actor owner,Actor admin,UUID snap,UUID key,UUID job){}
    Sample sample() throws Exception {
        var owner=actor("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW");
        var admin=actor("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW","ROLE.MODIFY");
        var f=new CommerceTestFixtures(db,json,catalog,promotions,testSecuritySupport);
        var product=f.insertOnSaleProduct("HSA",PRICE,2);
        var order=f.insertStubOrder(f.createLearner(),product,OrderState.PENDING_PAYMENT,PaymentMethod.VNPAY,PRICE,Instant.now().plusSeconds(3600),null);
        var payment=f.insertStubPayment(order,1,PRICE,PaymentState.CREATED);
        assertEquals("00",payments.applyIpnOutcome(payment.id(),order.id(),Map.of("vnp_ResponseCode","00","vnp_TransactionStatus","00"),Map.of()).rspCode());
        importer.reconcile();
        var day=LocalDate.now(ZoneId.of(ReportFilter.ZONE));
        var res=req("POST",ROOT+"/snapshots/cash-source-fields",owner,Map.of("filterVersion",1,"filter",Map.of("group","COMMERCE",
                "fromDate",day.minusDays(1).toString(),"toDate",day.plusDays(1).toString(),"product",Map.of("type","EXAM","id",product.examId()))),null);
        assertEquals(200,res.statusCode());var snap=UUID.fromString(json.readTree(res.body()).required("snapshotId").asText());
        var key=UUID.randomUUID();var queued=req("POST",EXPORT,owner,request(snap),key);assertEquals(202,queued.statusCode());
        return new Sample(owner,admin,snap,key,UUID.fromString(json.readTree(queued.body()).required("jobId").asText()));
    }
    Map<String,Object> request(UUID snap){return Map.of("snapshotId",snap,"detail","ORDER_DETAILS","metric","cashSourceFields");}
    void permission(Sample s,boolean restore) throws Exception{
        var rights=restore?List.of("REPORT.VIEW","REPORT.EXPORT","ORDER.VIEW"):List.of("REPORT.VIEW","REPORT.EXPORT");
        assertEquals(200,req("PUT","/api/v1/admin/roles/"+s.owner.role()+"/permissions",s.admin,Map.of("permissionCodes",rights),null).statusCode());
    }
    void refuses(Sample s) throws Exception {
        clearInvocations(storage);denied(s.owner,s.job,403);
        assertEquals(403,req("POST",EXPORT,s.owner,request(s.snap),s.key).statusCode());verify(storage,never()).get(anyString());
    }
    @Test void permissionLossAfterPrivatePutPreventsReady() throws Exception {
        var s=sample();doAnswer(i->{var r=i.callRealMethod();permission(s,false);return r;}).when(storage).put(anyString(),any(),anyString());
        assertTrue(jobs.runOne());assertEquals("REVOKED",stage(s.job));assertTrue(storage.exists(objectKey(s.job)));
        permission(s,true);refuses(s);while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(s.job)));
    }
    @Test void permissionLossAfterBufferWithholdsOwnerBytes() throws Exception {
        var s=sample();assertTrue(jobs.runOne());assertEquals("READY",stage(s.job));
        denied(s.admin,s.job,404);var path=path(s.job)+"/download";
        var expected=("paymentAmountVnd,refundAmountVnd,reversalAmountVnd\r\n"+PRICE+",,\r\n").getBytes(StandardCharsets.UTF_8);
        for(int i=0;i<2;i++){var r=req("GET",path,s.owner,null,null);assertEquals(200,r.statusCode());assertTrue(Arrays.equals(expected,r.body()));}
        assertEquals(200,req("HEAD",path,s.owner,null,null).statusCode());
        var manifest=req("GET",path+"?format=description",s.owner,null,null);assertEquals(200,manifest.statusCode());
        var meta=json.readTree(manifest.body());
        var read=req("GET",ROOT+"/snapshots/"+s.snap,s.owner,null,null);
        assertEquals(200,read.statusCode());var summary=json.readTree(read.body());
        assertEquals(summary.required("filter"),meta.required("filter"));
        assertEquals(summary.required("asOf"),meta.required("asOf"));
        assertEquals(summary.required("watermarks").required("commerce"),meta.at("/watermarks/commerce"));
        assertEquals(ReportFilter.ZONE,meta.required("zone").asText());
        assertEquals("ORDER_DETAILS",meta.required("level").asText());
        assertEquals("VND",meta.required("currency").asText());
        assertEquals(1,meta.required("rowCount").asInt());
        assertFalse(meta.has("proofId"));assertFalse(meta.has("totals"));
        doAnswer(i->{var r=i.callRealMethod();permission(s,false);return r;}).when(storage).get(objectKey(s.job));
        var denied=req("GET",path,s.owner,null,null);assertEquals(403,denied.statusCode());assertEquals(0,denied.body().length);
        assertTrue(denied.headers().firstValue("Content-Disposition").isEmpty());permission(s,true);refuses(s);
        while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(s.job)));
    }
    @Test void legacyNetReceiptCannotOpenQualifiedJobFile() throws Exception {
        var s=sample();assertTrue(jobs.runOne());assertEquals("READY",stage(s.job));
        assertEquals(1,db.update("update reporting.export_job set binding=jsonb_set(binding,'{metric}',to_jsonb('net'::text)) where id=?",s.job));
        assertTrue(storage.exists(objectKey(s.job)));refuses(s);while(jobs.cleanOne()){}assertFalse(storage.exists(objectKey(s.job)));
    }
}
