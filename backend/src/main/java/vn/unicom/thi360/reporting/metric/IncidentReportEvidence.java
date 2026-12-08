package vn.unicom.thi360.reporting.metric;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.PageMark;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.PageProof;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure.SavedEpochUnavailable;

/** Authenticated foreground aggregate only. REPORT retains the selection and receipt in server storage. */
@Service
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
public class IncidentReportEvidence {
    public record Selection(Set<MetricGroup> groups, ReportDetail detail, Set<UUID> teams,
                            Dataset dataset, Instant from, Instant until, UUID snapshotId) {
        public Selection { groups = Set.copyOf(groups); teams = Set.copyOf(teams); }
        @Override public String toString() { return "Selection[private]"; }
    }
    public record Cut(UUID epoch,long bootstrapThrough,long through,Instant coveredFrom,Instant capturedAt) {}
    public record ReadBinding(Session owner,long scopeVersion,Selection selection,Cut cut) {
        @Override public String toString() { return "ReadBinding[private]"; }
    }
    public record ReadReceipt(int format,ReadBinding binding,List<PageMark> pages) {
        public ReadReceipt { pages = List.copyOf(pages); }
        @Override public String toString() { return "ReadReceipt[private]"; }
    }

    private static final int FORMAT = 1;
    private final OperationsAccess access;
    private final SupportReportScope queues;
    private final JdbcTemplate db;
    private final IncidentExportEvidence evidence;

    public IncidentReportEvidence(OperationsAccess access, SupportReportScope queues, JdbcTemplate db, IncidentExportEvidence evidence) {
        this.access = access; this.queues = queues; this.db = db; this.evidence = evidence;
    }

    public Optional<ReadReceipt> pin(Selection serverSelection) {
        return verify(serverSelection,null);
    }

    public Reading read(Selection serverSelection, ReadReceipt saved) {
        if (saved != null && saved.format() == FORMAT && saved.binding() != null
                && saved.binding().selection().equals(serverSelection)) {
            var verified = verify(serverSelection,saved);
            if (verified.isPresent()) {
                long count = verified.get().pages().stream().mapToLong(PageMark::visibleCount).sum();
                return new Reading(count == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA,
                        Optional.of(new Counts(count,Optional.empty())));
            }
        }
        return new Reading(Availability.SOURCE_UNAVAILABLE,Optional.empty());
    }

    private Optional<ReadReceipt> verify(Selection s, ReadReceipt saved) {
        if (s == null || s.detail() != ReportDetail.TOTALS || !s.groups().contains(MetricGroup.SUPPORT)
                || s.teams().isEmpty() || s.dataset() != Dataset.OFFICIAL || s.snapshotId() == null
                || s.from() == null || s.until() == null || !s.from().isBefore(s.until())) return Optional.empty();
        try {
            var owner = access.currentSession();
            if (saved != null && !saved.binding().owner().equals(owner)) return Optional.empty();
            long version = access.scopeVersion(owner);
            if ((saved != null && version != saved.binding().scopeVersion())
                    || !access.reportGroups(owner).containsAll(s.groups())
                    || !queues.currentAggregateQueueIds().containsAll(s.teams())) return Optional.empty();
            for (UUID team : s.teams()) queues.requireAggregateQueue(owner,team);
            var cuts = db.query("""
                    SELECT epoch,bootstrap_through,source_through,covered_from,captured_at
                    FROM reporting.incident_membership_snapshot
                    WHERE id=? AND dataset='OFFICIAL' AND team_ids=?::uuid[] AND period_from=? AND period_until=?
                    """,(rs,i) -> new Cut(rs.getObject(1,UUID.class),rs.getLong(2),rs.getLong(3),
                            rs.getTimestamp(4).toInstant(),rs.getTimestamp(5).toInstant()),s.snapshotId(),
                    new SqlArrayValue("uuid",s.teams().stream().sorted().toArray()),Timestamp.from(s.from()),Timestamp.from(s.until()));
            if (cuts.size() != 1) return Optional.empty();
            var binding = new ReadBinding(owner,version,s,cuts.getFirst());
            if (saved != null && !saved.binding().equals(binding)) return Optional.empty();
            var result = evidence.pages(owner,version,s.teams(),s.dataset(),s.snapshotId(),
                    saved == null ? null : new PageProof(binding.cut().epoch(),saved.pages()));
            if (!(result instanceof PageProof p) || !binding.cut().epoch().equals(p.epoch())) return Optional.empty();
            return Optional.of(new ReadReceipt(FORMAT,binding,p.pages()));
        } catch (ForbiddenException | UnauthenticatedException | SavedEpochUnavailable | DataAccessException | IllegalStateException refused) {
            return Optional.empty();
        }
    }
}
