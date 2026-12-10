package vn.unicom.thi360.reporting.query;
import java.util.*;
import java.time.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import vn.unicom.thi360.commerce.spi.CashDestinationFields;
import vn.unicom.thi360.reporting.ledger.*;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;
import static org.junit.jupiter.api.Assertions.*;
import static vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind.*;
class LedgerCashSelectionTest {
    static UUID id(int n){return new UUID(0,n);}
    Instant day(int n){return Instant.parse("2026-01-0"+n+"T04:00:00Z");}
    List<Observation<LedgerMovement>> cash=new ArrayList<>();
    void add(LedgerMovement.Kind kind,int date,int revision,UUID corrects) {
        cash.add(new Observation<>(revision,new LedgerMovement(id(10),id(11),kind==PRIMARY?null:id(12),null,kind,
                kind==PRIMARY?120000:50000,day(date),new LedgerMovement.Source(id(date),corrects,false))));
    }
    @Test void originalLedgerSignsAndBothRevisionsStayPrivateAcrossReopen() throws Exception {
        var fx=new RetainedCashDrillTest();add(PRIMARY,1,2,null);add(REFUND_PRIMARY,2,3,null);add(REVERSAL,3,4,id(2));
        CashLedger ledger=new CashLedger(){
            public Cut pin(){throw new AssertionError("no fresh cut");}
            public Result read(Cut cut,Window w){
                var version=new OrderVersion(id(10),id(20),new Product(ProductType.EXAM,id(30)),null,Channel.WEB,
                        OrderBucket.OTHER,day(1),day(1),day(1),null);
                return LedgerProjection.read(cut,w,List.of(new Observation<>(1,version)),cash);
            }};
        CashDestinationFields money=(b,pins)->{
            var fields=new HashMap<UUID,Set<CashDestinationFields.Field>>();
            for(var p:pins){assertNull(p.destinationDate());assertNull(p.orderCode());assertNull(p.paymentLookupCode());
                fields.put(p.transitionId(),Set.of(p.refundId()==null?CashDestinationFields.Field.PAYMENT_AMOUNT_VND:
                        p.correctsId()==null?CashDestinationFields.Field.REFUND_AMOUNT_VND:CashDestinationFields.Field.REVERSAL_AMOUNT_VND));}
            return Optional.of(fields);};
        var consumer=new LedgerCashSelection(ledger,fx.access,(o,ids)->Map.of(id(10),9L),fx.history,new OriginalCashFields(fx.access,money));
        var f=new ReportFilter(vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.COMMERCE,LocalDate.parse("2026-01-01"),
                LocalDate.parse("2026-01-03"),null,Channel.WEB,null,null,null,null,null);
        var m1=new RetainedCashDrill.Selection(id(100),fx.owner,9,ReportSnapshotReader.Dataset.OFFICIAL,f,new ReportSnapshotReader.Cut(day(3),3L),"net",70000L);
        var m2=new RetainedCashDrill.Selection(id(200),fx.owner,9,ReportSnapshotReader.Dataset.OFFICIAL,f,new ReportSnapshotReader.Cut(day(3),4L),"net",120000L);
        var json=new ObjectMapper().findAndRegisterModules();
        var orig=json.readValue(json.writeValueAsBytes(consumer.capture(m1)),LedgerCashSelection.Proof.class);
        var later=consumer.capture(m2);
        var projected=consumer.originalSourceFields(m1,consumer.capture(m1));assertEquals(2,projected.size());
        assertEquals(Set.of("{\"paymentAmountVnd\":120000}","{\"refundAmountVnd\":50000}"),
                Set.of(json.writeValueAsString(projected.getFirst()),json.writeValueAsString(projected.getLast())));
        var corrected=consumer.originalSourceFields(m2,consumer.capture(m2));assertEquals(3,corrected.size());
        assertEquals("{\"reversalAmountVnd\":50000}",json.writeValueAsString(corrected.getLast()));

        assertEquals(List.of(120000L,-50000L),orig.ledger().entries().stream().map(CashDrill.Entry::signedVnd).toList());
        var rev=later.ledger().entries().getLast();assertEquals(50000,rev.signedVnd());assertEquals(4,rev.evidence().observationRevision());
        assertEquals(3L,rev.evidence().linkedObservationRevision());consumer.verify(m1,orig);consumer.verify(m2,later);
        assertThrows(vn.unicom.thi360.shared.api.ForbiddenException.class,()->consumer.verify(m2,orig));
        var prev=cash.get(1);cash.set(1,new Observation<>(2,prev.fact()));
        assertThrows(ReportSnapshotExpiredException.class,()->consumer.verify(m1,orig));
    }

    @Test void emptyNoMatchSelectionCapturesEmptyProofAndRejectsNonEmptyEntries() {
        var fx=new RetainedCashDrillTest();
        CashLedger emptyLedger=new CashLedger(){
            public Cut pin(){throw new AssertionError("no fresh cut");}
            public Result read(Cut cut,Window w){
                return LedgerProjection.read(cut,w,List.of(),List.of());
            }};
        CashDestinationFields denyAny=(b,pins)->{throw new AssertionError("must not query money fields for empty period");};
        var consumer=new LedgerCashSelection(emptyLedger,fx.access,(o,ids)->Map.of(),fx.history,new OriginalCashFields(fx.access,denyAny));
        var f=new ReportFilter(vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.COMMERCE,LocalDate.parse("2026-01-01"),
                LocalDate.parse("2026-01-03"),null,Channel.WEB,null,null,null,null,null);
        var emptySel=new RetainedCashDrill.Selection(id(300),fx.owner,9,ReportSnapshotReader.Dataset.OFFICIAL,f,new ReportSnapshotReader.Cut(null,0L),"net",null);
        var proof=consumer.capture(emptySel);
        assertTrue(proof.ledger().entries().isEmpty());
        assertTrue(consumer.originalSourceFields(emptySel,proof).isEmpty());

        // Even if a zero-sum period (+50k, -50k) exists, net==null (NO_MATCH) rejects non-empty entries.
        var matchingZero=new ArrayList<Observation<LedgerMovement>>();
        matchingZero.add(new Observation<>(2,new LedgerMovement(id(10),id(11),null,null,PRIMARY,50000,day(1),new LedgerMovement.Source(id(1),null,false))));
        matchingZero.add(new Observation<>(3,new LedgerMovement(id(10),id(11),id(12),null,REFUND_PRIMARY,50000,day(2),new LedgerMovement.Source(id(2),null,false))));
        CashLedger nonEmptyZero=new CashLedger(){
            public Cut pin(){throw new AssertionError("no fresh cut");}
            public Result read(Cut cut,Window w){
                var version=new OrderVersion(id(10),id(20),new Product(ProductType.EXAM,id(30)),null,Channel.WEB,
                        OrderBucket.OTHER,day(1),day(1),day(1),null);
                return LedgerProjection.read(cut,w,List.of(new Observation<>(1,version)),matchingZero);
            }};
        var nonEmptyConsumer=new LedgerCashSelection(nonEmptyZero,fx.access,(o,ids)->Map.of(id(10),9L),fx.history,new OriginalCashFields(fx.access,denyAny));
        var forgedEmpty=new RetainedCashDrill.Selection(id(301),fx.owner,9,ReportSnapshotReader.Dataset.OFFICIAL,f,new ReportSnapshotReader.Cut(day(3),3L),"net",null);
        assertThrows(ReportSnapshotExpiredException.class,()->nonEmptyConsumer.capture(forgedEmpty));
    }
}
