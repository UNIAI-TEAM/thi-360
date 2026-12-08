package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector.*;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Scale;
import vn.unicom.thi360.reporting.metric.OfficialGradeEvidence.Segment;
import vn.unicom.thi360.shared.security.Realm;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ReportProjectionTest {
    @Test void equalDescriptorsKeepDistinctSnapshotRefsOnReopenWithoutIdentifiers() throws Exception {
        var service=mock(LearningCohortSelector.class);
        var factory=new DefaultListableBeanFactory(); factory.registerSingleton("selector",service);
        var learning=new ReportLearning(factory.getBeanProvider(LearningCohortSelector.class));
        var owner=new Session(UUID.randomUUID(),Realm.APP,"projection-fixture");
        var f=new ReportFilter(MetricGroup.EXAM_LEARNING,LocalDate.of(2026,2,1),LocalDate.of(2026,2,1),null,null,null,null,null,null,null);
        var key=Measure.SCORE_DISTRIBUTION;
        var selection=new Filter(key,vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset.OFFICIAL,
                f.start(),f.until(),null,null,null,null,null);
        var ref=new SourceRef("fixture","af".repeat(32));
        var receipt=new Receipt(1,new Binding(owner,1,selection,f.until()),ref,ref);
        var exam=UUID.randomUUID(); var a=UUID.randomUUID(); var b=UUID.randomUUID();
        var first=new Scale(exam,1,"F","S","P",a,Set.of(new Segment("P","S",a)),"LINEAR",BigDecimal.TEN,BigDecimal.TEN);
        var second=new Scale(exam,1,"F","S","P",b,Set.of(new Segment("P","S",b)),"LINEAR",BigDecimal.TEN,BigDecimal.TEN);
        var zero=new ScoreBucket(first,BigDecimal.ZERO,1);
        var ten=new ScoreBucket(second,BigDecimal.TEN,1);
        var reading=new Reading(State.DATA,null,List.of(zero,ten),null,Reason.NONE);
        when(service.pin(selection)).thenReturn(Optional.of(receipt));
        when(service.read(selection,receipt)).thenReturn(reading);
        var totals=new HashMap<String,ReportSnapshotReader.Measure>(); var receipts=new HashMap<String,Receipt>();
        var id=UUID.randomUUID(); learning.capture(id,owner,f,totals,receipts);
        var bands=totals.get("scoreDistribution").distribution();
        assertEquals(2,bands.size());assertNotNull(bands.getFirst().scaleRef());assertNotNull(bands.getLast().scaleRef());
        assertNotEquals(bands.getFirst().scaleRef(),bands.getLast().scaleRef());
        var json=new ObjectMapper().findAndRegisterModules();
        var wire=json.writeValueAsString(bands);
        for (var hidden:List.of(a.toString(),b.toString(),exam.toString(),ref.digest())) assertFalse(wire.contains(hidden));
        var saved=new ReportSnapshotReader.Summary(id,f,1,"v4",1,f.until(),Map.of(),List.of(),totals);
        var raw=json.writeValueAsString(receipts);
        when(service.read(selection,receipt)).thenReturn(new Reading(State.DATA,null,List.of(ten,zero),null,Reason.NONE));
        learning.verify(owner,json.readValue(json.writeValueAsString(saved),ReportSnapshotReader.Summary.class),raw,json,false);
        verify(service,times(1)).pin(selection);
        var fresh=ReportLearning.project(reading,key,UUID.randomUUID(),receipt).distribution();
        assertTrue(fresh.stream().noneMatch(x->bands.stream().anyMatch(y->x.scaleRef().equals(y.scaleRef()))));
        var single=ReportLearning.project(new Reading(State.DATA,null,List.of(zero),null,Reason.NONE),key,id,receipt);
        assertNull(single.distribution().getFirst().scaleRef());
        assertEquals(BigDecimal.ZERO,single.distribution().getFirst().buckets().getFirst().display());
    }
}
