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
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
import vn.unicom.thi360.identity.spi.SupportGroupDirectory;
import vn.unicom.thi360.identity.spi.SupportGroupRef;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;

/** Snapshot ownership is bound to realm + principal, not to a browser-provided scope/version. */
@Service
@Transactional(isolation = Isolation.REPEATABLE_READ)
public class AppliedReports implements ReportSnapshotReader {
    public record SupportTeamOption(UUID id, String nameVi, String nameEn, boolean active, boolean intake) {}

    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final OperationsAccess access;
    private final SupportReportScope supportScope;
    private final SupportGroupDirectory supportGroups;
    private final ReportSources sources;
    private final AuditRecorder audit;

    AppliedReports(JdbcTemplate db, ObjectMapper json, OperationsAccess access, SupportReportScope supportScope,
            SupportGroupDirectory supportGroups, ReportSources sources, AuditRecorder audit) {
        this.db = db;
        this.json = json;
        this.access = access;
        this.supportScope = supportScope;
        this.supportGroups = supportGroups;
        this.sources = sources;
        this.audit = audit;
    }

    public List<ReportDictionary.Definition> dictionary() {
        return ReportDictionary.forGroups(access.reportGroups(access.currentSession()));
    }

    @Transactional(readOnly = true)
    public List<SupportTeamOption> supportTeams() {
        Set<UUID> queueIds = supportScope.currentAggregateQueueIds();
        if (queueIds.isEmpty()) {
            return List.of();
        }
        return supportGroups.byIds(queueIds).values().stream()
                .sorted(Comparator.comparing(SupportGroupRef::intake).reversed()
                        .thenComparing(ref -> ref.nameVi() == null ? "" : ref.nameVi().toLowerCase(Locale.ROOT))
                        .thenComparing(SupportGroupRef::id))
                .map(ref -> new SupportTeamOption(ref.id(), ref.nameVi(), ref.nameEn(), ref.active(), ref.intake()))
                .toList();
    }

    private void requireScope(Session owner, ReportFilter f) {
        if (!access.reportGroups(owner).contains(f.group())) throw new ForbiddenException();
        if (f.teamId() != null) {
            if (f.group() != MetricGroup.SUPPORT) throw new ForbiddenException();
            if (owner.realm() != Realm.MASTER) {
                supportScope.requireAggregateQueue(owner, f.teamId());
            }
        }
    }

    public Summary apply(ReportFilter filter) {
        if (filter == null) throw ReportFilter.invalid();
        var owner = access.currentSession();
        requireScope(owner, filter);
        boolean allSupportQueues = false;
        Set<UUID> aggregateQueues = Set.of();
        if (filter.group() == MetricGroup.SUPPORT) {
            if (owner.realm() == Realm.MASTER) {
                if (filter.teamId() != null) {
                    aggregateQueues = Set.of(filter.teamId());
                } else {
                    allSupportQueues = true;
                }
            } else {
                var granted = Set.copyOf(supportScope.currentAggregateQueueIds());
                if (granted.isEmpty()) throw new ForbiddenException();
                if (filter.teamId() != null) {
                    if (!granted.contains(filter.teamId())) throw new ForbiddenException();
                    aggregateQueues = Set.of(filter.teamId());
                } else {
                    aggregateQueues = granted;
                }
            }
        }
        long version = access.scopeVersion(owner);
        var dictionary = ReportDictionary.forGroups(Set.of(filter.group()));
        var id = UUID.randomUUID();
        var asOf = db.queryForObject("select transaction_timestamp()", Timestamp.class).toInstant();
        var source = sources.capture(id, filter, dictionary, allSupportQueues, aggregateQueues, asOf);
        var result = new Summary(id, filter, 1, ReportDictionary.versionFor(filter.group()), version, asOf,
                Map.copyOf(source.cuts()), dictionary, Map.copyOf(source.measures()));
        var payload = new Payload(result, aggregateQueues, owner.sessionId());
        db.update("""
                INSERT INTO reporting.applied_snapshot(id,principal_id,realm,metric_group,summary)
                VALUES (?,?,?,?,?::jsonb)
                """, id, owner.principalId(), owner.realm().name(), filter.group().name(), encode(payload));
        requireScope(owner, filter);
        requireQueues(owner, aggregateQueues);
        audit.record(AuditEvent.builder("reporting", "REPORT_SNAPSHOT_APPLIED")
                .target("REPORT_SNAPSHOT", id.toString(), null)
                .after(Map.of("group", filter.group().name())).build());
        return result;
    }

    private void requireQueues(Session owner, Set<UUID> queues) {
        if (queues.isEmpty() || owner.realm() == Realm.MASTER) return;
        long before = access.scopeVersion(owner);
        for (UUID queue : queues) supportScope.requireAggregateQueue(owner, queue);
        if (before != access.scopeVersion(owner)) throw new ForbiddenException();
    }

    private record StoredSummary(MetricGroup group, String json, boolean expired, Set<UUID> aggregateQueues) {}

    /** Check principal before revealing even expiry or existence. Do not return source references in errors. */
    private StoredSummary stored(Session owner, UUID id) {
        return db.query("""
                SELECT metric_group,coalesce(summary->'result',summary),invalidated_at IS NOT NULL,
                       ARRAY(SELECT jsonb_array_elements_text(COALESCE(summary->'aggregateQueues',
                           CASE WHEN summary->>'aggregateQueue' IS NULL THEN '[]'::jsonb
                                ELSE jsonb_build_array(summary->>'aggregateQueue') END))::uuid)
                FROM reporting.applied_snapshot
                WHERE id=? AND principal_id=? AND realm=? AND summary->>'ownerSession'=?
                """, (rs, n) -> new StoredSummary(MetricGroup.valueOf(rs.getString(1)), rs.getString(2),
                        rs.getBoolean(3), queueIds(rs.getArray(4))),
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
        if (forExport && (s.group() == MetricGroup.AI || s.group() == MetricGroup.SUPPORT)) {
            requireExportableMeasures(summary);
        }
        requireQueues(owner, s.aggregateQueues());
        return summary;
    }

    private static boolean heldBy(ExportGrant grant, UUID id, MetricGroup group, Summary summary) {
        return id.equals(summary.snapshotId()) && summary.filter() != null
                && summary.filter().group() == group && grant.groups().equals(Set.of(group))
                && summary.scopeVersion() == grant.scopeVersion();
    }

    private static void requireExportableMeasures(Summary summary) {
        if (summary.totals() == null || summary.dictionary() == null) throw new ForbiddenException();
        for (var def : summary.dictionary()) {
            var m = summary.totals().get(def.key());
            if (m == null) throw new ForbiddenException();
            if ((m.availability() == Availability.DATA || m.availability() == Availability.CONFIRMED_ZERO)
                    && (m.value() == null || m.value() < 0)) {
                throw new ForbiddenException();
            }
        }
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

    private record Payload(Summary result, Set<UUID> aggregateQueues, String ownerSession) {}

    private String encode(Payload payload) {
        try {
            return json.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid report encoding", e);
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
