package vn.unicom.thi360.reporting.metric;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.*;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure.Outcome;

class IncidentExportEvidenceTest {
    final JdbcTemplate db = mock(JdbcTemplate.class);
    final BackgroundIncidentDisclosure flow = mock(BackgroundIncidentDisclosure.class);
    final IncidentExportEvidence export = new IncidentExportEvidence(db,Optional.of(flow));
    final UUID saved = UUID.randomUUID(), epoch = UUID.randomUUID();
    final Set<UUID> teams = Set.of(UUID.randomUUID());
    final Session session = new Session(UUID.randomUUID(),Realm.APP,"fixture");
    final ExportGrant grant = new ExportGrant(session,Set.of(MetricGroup.SUPPORT),ReportDetail.TOTALS,7);
    final Binding job = new Binding(grant,teams,Dataset.OFFICIAL,saved);

    @Test
    void sameCountWithChangedPageProofCannotReleaseTheOriginalReceipt() {
        var ids = IntStream.rangeClosed(1,101).mapToObj(i -> new UUID(0,i)).toList();
        snapshot();
        when(db.queryForList(startsWith("SELECT DISTINCT incident_id"),eq(UUID.class),any(Object[].class)))
                .thenAnswer(inv -> inv.getArguments()[3] == null ? ids.subList(0,100) : ids.subList(100,101));
        when(flow.evaluate(session,7,epoch,teams,Set.copyOf(ids.subList(0,100))))
                .thenReturn(new Outcome(100,"first"));
        when(flow.evaluate(session,7,epoch,teams,Set.of(ids.getLast())))
                .thenReturn(new Outcome(1,"second"),new Outcome(1,"second"),new Outcome(1,"changed"));
        var original = assertInstanceOf(Receipt.class,export.pin(job));
        assertEquals(2,original.pages().size());
        assertEquals(original,export.recheck(job,original));
        assertEquals(Refusal.CHANGED,export.recheck(job,original));
        assertEquals(Refusal.DENIED,export.recheck(new Binding(grant,teams,Dataset.OFFICIAL,UUID.randomUUID()),original));
        var replacement = new ExportGrant(new Session(session.principalId(),Realm.APP,"other"),
                grant.groups(),grant.detail(),grant.scopeVersion());
        assertEquals(Refusal.DENIED,export.recheck(new Binding(replacement,teams,Dataset.OFFICIAL,saved),original));
        assertFalse(original.toString().contains("second"));
    }

    @Test
    void missingSnapshotAndDeniedEmptySelectionDoNotProveAnEmptyAggregate() {
        when(db.queryForList(startsWith("SELECT epoch"),eq(UUID.class),any(Object[].class)))
                .thenReturn(List.of(),List.of(epoch));
        when(db.queryForList(startsWith("SELECT DISTINCT incident_id"),eq(UUID.class),any(Object[].class)))
                .thenReturn(List.of());
        when(flow.evaluate(session,7,epoch,teams,Set.of())).thenReturn(new Outcome(0,"empty"))
                .thenThrow(new ForbiddenException()).thenThrow(new IllegalStateException("source unavailable"));
        assertEquals(Refusal.UNAVAILABLE,export.pin(job));
        verifyNoInteractions(flow);
        var original = assertInstanceOf(Receipt.class,export.pin(job));
        assertEquals(0,original.pages().getFirst().visibleCount());
        assertEquals(Refusal.DENIED,export.recheck(job,original));
        assertEquals(Refusal.UNAVAILABLE,export.recheck(job,original));
    }

    @Test
    void translatedEpochFailureOnLastPageInvalidatesTheEntireSavedResult() {
        var ids = IntStream.rangeClosed(1,101).mapToObj(i -> new UUID(0,i)).toList();
        snapshot();
        when(db.queryForList(startsWith("SELECT DISTINCT incident_id"),eq(UUID.class),any(Object[].class)))
                .thenAnswer(inv -> inv.getArguments()[3] == null ? ids.subList(0,100) : ids.subList(100,101));
        when(flow.evaluate(session,7,epoch,teams,Set.copyOf(ids.subList(0,100))))
                .thenReturn(new Outcome(100,"a".repeat(64)));
        when(flow.evaluate(session,7,epoch,teams,Set.of(ids.getLast())))
                .thenReturn(new Outcome(1,"b".repeat(64)))
                .thenThrow(new InvalidDataAccessApiUsageException("Saved epoch unavailable",
                        new IllegalStateException("Epoch mismatch")));
        var original = assertInstanceOf(Receipt.class,export.pin(job));
        assertEquals(Refusal.UNAVAILABLE,export.recheck(job,original));
    }

    private void snapshot() {
        when(db.queryForList(startsWith("SELECT epoch"),eq(UUID.class),any(Object[].class)))
                .thenReturn(List.of(epoch));
    }
}
