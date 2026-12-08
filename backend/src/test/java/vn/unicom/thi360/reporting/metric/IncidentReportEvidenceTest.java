package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.*;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.security.Realm;

class IncidentReportEvidenceTest {
    @Test
    void samePrincipalDifferentSessionCannotReuseReceiptAndChangedFinalProofWithholdsNumber() {
        var access=mock(OperationsAccess.class);
        var scope=mock(SupportReportScope.class);
        var db=mock(JdbcTemplate.class);
        var pages=mock(IncidentExportEvidence.class);
        var reader=new IncidentReportEvidence(access,scope,db,pages);
        var owner=new Session(UUID.randomUUID(),Realm.APP,"original");
        var s=new Selection(Set.of(MetricGroup.SUPPORT),ReportDetail.TOTALS,Set.of(UUID.randomUUID()),
                Dataset.OFFICIAL,Instant.EPOCH,Instant.EPOCH.plusSeconds(100),UUID.randomUUID());
        var cut=new Cut(UUID.randomUUID(),0,4,Instant.EPOCH,s.until());
        when(access.currentSession()).thenReturn(owner);
        when(access.scopeVersion(owner)).thenReturn(4L);
        when(access.reportGroups(owner)).thenReturn(s.groups());
        when(scope.currentAggregateQueueIds()).thenReturn(s.teams());
        doReturn(List.of(cut)).when(db).query(anyString(),any(RowMapper.class),any(Object[].class));
        var proof=new PageProof(cut.epoch(),List.of(new PageMark(List.of(UUID.randomUUID()),1,"first"),
                new PageMark(List.of(UUID.randomUUID()),1,"last")));
        when(pages.pages(owner,4,s.teams(),s.dataset(),s.snapshotId(),null)).thenReturn(proof);
        when(pages.pages(owner,4,s.teams(),s.dataset(),s.snapshotId(),proof)).thenReturn(proof,Refusal.CHANGED);
        var saved=reader.pin(s).orElseThrow();
        assertEquals(2,reader.read(s,saved).counts().orElseThrow().distinctIds());
        assertTrue(reader.read(s,saved).counts().isEmpty());
        clearInvocations(pages);
        when(access.currentSession()).thenReturn(new Session(owner.principalId(),owner.realm(),"replacement"));
        assertTrue(reader.read(s,saved).counts().isEmpty());
        verifyNoInteractions(pages);
        verify(access,never()).authorizeExport(any(),any(),any());
        verify(access,never()).queues(any(),any());
    }
}
