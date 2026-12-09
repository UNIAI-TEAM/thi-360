package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.sql.Array;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.audit.spi.AuditEvent;
import vn.unicom.thi360.audit.spi.AuditRecorder;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.Receipt;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence.ReadReceipt;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector;
import vn.unicom.thi360.shared.api.ForbiddenException;

/** Snapshot ownership is bound to realm + principal, not to a browser-provided scope/version. */
@Service
@Transactional(isolation = Isolation.REPEATABLE_READ)
public class AppliedReports implements ReportSnapshotReader {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final OperationsAccess access;
    private final SupportReportScope supportScope;
    private final ReportSources sources;
    private final ReportLearning learning;
    private final AuditRecorder audit;

    AppliedReports(JdbcTemplate db, ObjectMapper json, OperationsAccess access, SupportReportScope supportScope,
            ReportSources sources, ReportLearning learning, AuditRecorder audit) {
        this.db = db;
        this.json = json;
        this.access = access;
        this.supportScope = supportScope;
        this.sources = sources;
        this.learning = learning;
        this.audit = audit;
    }

    public List<ReportDictionary.Definition> dictionary() {
        return ReportDictionary.forGroups(access.reportGroups(access.currentSession()));
    }

    private void requireScope(Session owner, ReportFilter f) {
        if (!access.reportGroups(owner).contains(f.group())) throw new ForbiddenException();
        // Never accept an internal queue key from a client or a historical filter.
        if (f.teamId() != null) throw new ForbiddenException();
    }

    public Summary apply(ReportFilter filter) {
        if (filter == null) throw ReportFilter.invalid();
        var owner = access.currentSession();
        requireScope(owner, filter);
        Set<UUID> aggregateQueues = Set.of();
        if (filter.group() == MetricGroup.SUPPORT) {
            aggregateQueues = Set.copyOf(supportScope.currentAggregateQueueIds());
            // The platform admin passes every scope gate: with no queue yet it gets an empty support report,
            // never a refusal. Other accounts still need a granted queue.
            if (aggregateQueues.isEmpty() && owner.realm() != vn.unicom.thi360.shared.security.Realm.MASTER) {
                throw new ForbiddenException();
            }
        }
        long version = access.scopeVersion(owner);
        var dictionary = ReportDictionary.forGroups(Set.of(filter.group()));
        var id = UUID.randomUUID();
        var source = sources.capture(id, filter, dictionary, aggregateQueues, owner);
        var asOf = db.queryForObject("select transaction_timestamp()", Timestamp.class).toInstant();
        var result = new Summary(id, filter, 1, ReportDictionary.versionFor(filter.group()), version, asOf,
                Map.copyOf(source.cuts()), dictionary, Map.copyOf(source.measures()));
        var payload = new Payload(result, aggregateQueues, source.metricCuts(), source.incidentCut(),
                source.incidentReceipt(), source.readReceipt(), owner.sessionId(), source.learning());
        db.update("""
                INSERT INTO reporting.applied_snapshot(id,principal_id,realm,metric_group,summary)
                VALUES (?,?,?,?,?::jsonb)
                """, id, owner.principalId(), owner.realm().name(), filter.group().name(), encode(payload));
        requireScope(owner, filter);
        requireQueues(owner, aggregateQueues);
        if (!source.learning().isEmpty() && version != access.scopeVersion(owner)) throw new ForbiddenException();
        audit.record(AuditEvent.builder("reporting", "REPORT_SNAPSHOT_APPLIED")
                .target("REPORT_SNAPSHOT", id.toString(), null)
                .after(Map.of("group", filter.group().name())).build());
        return result;
    }

    private void requireQueues(Session owner, Set<UUID> queues) {
        if (queues.isEmpty()) return;
        long before = access.scopeVersion(owner);
        for (UUID queue : queues) supportScope.requireAggregateQueue(owner, queue);
        if (before != access.scopeVersion(owner)) throw new ForbiddenException();
    }

    private record StoredSummary(MetricGroup group, String json, boolean expired, Set<UUID> aggregateQueues,
            UUID incidentCut, String receipt, String readReceipt, String learning) {}

    /** Check principal before revealing even expiry or existence. Do not return source references in errors. */
    private StoredSummary stored(Session owner, UUID id) {
        return db.query("""
                SELECT metric_group,coalesce(summary->'result',summary),invalidated_at IS NOT NULL,
                       ARRAY(SELECT jsonb_array_elements_text(COALESCE(summary->'aggregateQueues',
                           CASE WHEN summary->>'aggregateQueue' IS NULL THEN '[]'::jsonb
                                ELSE jsonb_build_array(summary->>'aggregateQueue') END))::uuid),
                       (summary->>'incidentCut')::uuid,summary->>'incidentReceipt',summary->>'readReceipt',summary->>'learning'
                FROM reporting.applied_snapshot
                WHERE id=? AND principal_id=? AND realm=? AND summary->>'ownerSession'=?
                """, (rs, n) -> new StoredSummary(MetricGroup.valueOf(rs.getString(1)), rs.getString(2),
                        rs.getBoolean(3), queueIds(rs.getArray(4)), rs.getObject(5, UUID.class),
                        rs.getString(6), rs.getString(7), rs.getString(8)),
                id, owner.principalId(), owner.realm().name(), owner.sessionId())
                .stream().findFirst().orElseThrow(ForbiddenException::new);
    }

    private Summary saved(Session owner, UUID id, boolean forExport) {
        return saved(owner, id, forExport, null);
    }

    private Summary saved(Session owner, UUID id, boolean forExport, ExportGrant heldGrant) {
        var s = stored(owner, id);
        if (!access.reportGroups(owner).contains(s.group())) throw new ForbiddenException();
        requireQueues(owner, s.aggregateQueues());
        var summary = decode(s.json());
        if (heldGrant != null && !heldBy(heldGrant, id, s.group(), summary)) throw new ForbiddenException();
        requireScope(owner, summary.filter());
        if (s.expired() || !ReportDictionary.versionFor(s.group()).equals(summary.definitionVersion()))
            throw new ReportSnapshotExpiredException();
        learning.verify(owner, summary, s.learning(), json, forExport);
        if (s.group() != MetricGroup.SUPPORT) return summary;
        var incident = summary.totals().get("incidents");
        boolean disclosed = incident != null && incident.value() != null;
        if (!disclosed) {
            if (forExport) throw new ForbiddenException();
            return summary;
        }
        var read = privateProof(s.readReceipt(), ReadReceipt.class);
        if (heldGrant != null) {
            requireFinalIncidents(s, summary, incident, read, heldGrant);
            requireQueues(owner, s.aggregateQueues());
            return summary;
        }
        var checked = forExport
                ? exportIncidents(owner, s, summary, read)
                : sources.readIncident(summary.filter(), s.aggregateQueues(), s.incidentCut(), read);
        if (!incident.equals(checked)) {
            if (forExport) throw new ForbiddenException();
            summary = withoutIncidents(summary);
        }
        requireQueues(owner, s.aggregateQueues());
        return summary;
    }

    private static boolean heldBy(ExportGrant grant, UUID id, MetricGroup group, Summary summary) {
        return id.equals(summary.snapshotId()) && summary.filter() != null
                && summary.filter().group() == group && grant.groups().equals(Set.of(group));
    }

    private void requireFinalIncidents(StoredSummary s, Summary summary, Measure incident, ReadReceipt read,
            ExportGrant grant) {
        var receipt = privateProof(s.receipt(), Receipt.class);
        var expected = incident.value() == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA;
        if (summary.scopeVersion() != grant.scopeVersion() || incident.value() < 0
                || incident.availability() != expected || !"AT_INCIDENT_MEMBERSHIP_CUT".equals(incident.reason()))
            throw new ForbiddenException();
        sources.requireFinalIncidents(grant, summary.filter(), s.aggregateQueues(), s.incidentCut(), read, receipt,
                incident.value());
    }

    private Measure exportIncidents(Session owner, StoredSummary s, Summary summary, ReadReceipt read) {
        var receipt = privateProof(s.receipt(), Receipt.class);
        if (!boundToSnapshot(owner, s, summary, read, receipt)) throw new ForbiddenException();
        return sources.readIncidents(owner, s.aggregateQueues(), s.incidentCut(), receipt);
    }

    /** The foreground read receipt and the export receipt must belong to this owner, scope and selection. */
    private static boolean boundToSnapshot(Session owner, StoredSummary s, Summary summary, ReadReceipt read,
            Receipt receipt) {
        if (read == null || read.format() != 1 || read.binding() == null || read.binding().cut() == null) return false;
        if (receipt == null || receipt.binding() == null || receipt.binding().grant() == null) return false;
        var selection = ReportSources.selection(summary.filter(), s.aggregateQueues(), s.incidentCut());
        return read.binding().scopeVersion() == summary.scopeVersion()
                && receipt.binding().grant().scopeVersion() == summary.scopeVersion()
                && owner.equals(read.binding().owner())
                && selection.equals(read.binding().selection())
                && Objects.equals(read.binding().cut().epoch(), receipt.epoch())
                && read.pages().equals(receipt.pages());
    }

    private static Summary withoutIncidents(Summary summary) {
        var totals = new TreeMap<>(summary.totals());
        totals.put("incidents", ReportSources.incidentUnavailable());
        return new Summary(summary.snapshotId(), summary.filter(), summary.filterVersion(), summary.definitionVersion(),
                summary.scopeVersion(), summary.asOf(), summary.watermarks(), summary.dictionary(), Map.copyOf(totals));
    }

    public Summary summary(UUID id) {
        return saved(access.currentSession(), id, false);
    }

    private static Set<UUID> queueIds(Array array) throws SQLException {
        try {
            return Arrays.stream((Object[]) array.getArray()).map(v -> UUID.fromString(v.toString()))
                    .collect(Collectors.toUnmodifiableSet());
        } finally {
            array.free();
        }
    }

    @Override
    @FreshExportRead
    public Binding prepareExport(UUID id, ReportDetail detail, String metric) {
        var owner = access.currentSession();
        access.requirePermission(owner, Permission.REPORT_VIEW);
        access.requirePermission(owner, Permission.REPORT_EXPORT);
        if (detail == null || detail == ReportDetail.TICKET_DETAILS || (detail == ReportDetail.TOTALS) != (metric == null))
            throw ReportFilter.invalid();
        // Order rows are exported from the cash source fields, never from an applied summary.
        if (detail != ReportDetail.TOTALS) throw new ForbiddenException();
        var summary = saved(owner, id, true);
        var grant = access.authorizeExport(owner, Set.of(summary.filter().group()), detail);
        access.recheckExport(grant);
        return new Binding(id, Dataset.OFFICIAL, grant, null);
    }

    private Summary checked(Binding binding, boolean download, boolean held) {
        if (binding == null || binding.grant() == null || binding.dataset() != Dataset.OFFICIAL) throw new ForbiddenException();
        var grant = binding.grant();
        if (download) {
            if (!grant.owner().equals(access.currentSession())) throw new ForbiddenException();
            access.requireDownload(grant);
        } else access.recheckExport(grant);
        // Ticket and order details have dedicated saved readers; an applied summary only exports totals.
        if (grant.detail() != ReportDetail.TOTALS || binding.metric() != null) throw new ForbiddenException();
        var summary = saved(grant.owner(), binding.snapshotId(), true, held ? grant : null);
        if (!grant.groups().equals(Set.of(summary.filter().group()))) throw new ForbiddenException();
        return summary;
    }

    @Override
    @FreshExportRead
    public Summary exportSummary(Binding binding) {
        return checked(binding, false, false);
    }

    @Override
    @FreshExportRead
    public void requireReady(Binding binding) {
        checkArtifact(binding, false);
    }

    @Override
    @FreshExportRead
    public void requireDownload(Binding binding) {
        checkArtifact(binding, true);
    }

    @FreshExportRead
    void requireFinal(Binding binding, HeldReportAuthorization.Gate gate) {
        boolean download = gate == HeldReportAuthorization.Gate.DOWNLOAD;
        checked(binding, download, true);
        if (download) {
            if (!binding.grant().owner().equals(access.currentSession())) throw new ForbiddenException();
            access.requireDownload(binding.grant());
        } else access.recheckExport(binding.grant());
    }

    private void checkArtifact(Binding binding, boolean download) {
        checked(binding, download, false);
        access.recheckExport(binding.grant());
    }

    /** The export worker can itself be in an older repeatable-read transaction. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    private @interface FreshExportRead {}

    private record Payload(Summary result, Set<UUID> aggregateQueues, List<ReportSources.PartitionCut> metricCuts,
            UUID incidentCut, Receipt incidentReceipt, ReadReceipt readReceipt, String ownerSession,
            Map<String, LearningCohortSelector.Receipt> learning) {}

    private String encode(Payload payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid report encoding", e);
        }
    }

    private <T> T privateProof(String raw, Class<T> type) {
        if (raw == null) return null;
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private Summary decode(String s) {
        try {
            return json.readValue(s, Summary.class);
        } catch (JsonProcessingException e) {
            throw new ReportSnapshotExpiredException();
        }
    }
}
