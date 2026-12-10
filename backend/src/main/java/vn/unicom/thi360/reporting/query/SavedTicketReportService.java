package vn.unicom.thi360.reporting.query;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.ZoneId;
import java.util.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import vn.unicom.thi360.identity.spi.*;
import vn.unicom.thi360.identity.spi.OperationsAccess.*;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.security.Realm;
import vn.unicom.thi360.support.spi.SupportReportSource;
import vn.unicom.thi360.support.workflow.spi.TicketDetailDisclosure;

/** No old snapshot is promoted. All methods verify whole membership before pagination or metadata. */
@Service
@Transactional(propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ, readOnly = true)
class SavedTicketReportService implements SavedTicketReports {
    static final int FORMAT = 2;

    record Selection(UUID snapshotId, Session owner, long scopeVersion, Cell cell, Instant from, Instant until,
            Instant asOf, boolean allQueues, Set<UUID> queues, long distinctTickets) {
        public Selection {
            queues = Set.copyOf(queues);
        }
    }

    record Member(UUID ticketId, Instant occurredAt) {}

    record Receipt(int format, Selection cut, List<Member> original, Map<UUID, UUID> cursors,
            TicketDetailDisclosure.Receipt flowProof) {
        public Receipt {
            original = List.copyOf(original);
            cursors = Map.copyOf(cursors);
        }
    }

    private record Stored(ReportSnapshotReader.Summary summary, Set<UUID> queues, Receipt receipt, boolean expired) {}

    private final AppliedReports reports;
    private final OperationsAccess access;
    private final SupportReportScope scope;
    private final ObjectProvider<SupportReportSource> supportSource;
    private final TicketDetailDisclosure flow;
    private final JdbcTemplate db;
    private final ObjectMapper json;

    SavedTicketReportService(AppliedReports reports, OperationsAccess access, SupportReportScope scope,
            ObjectProvider<SupportReportSource> supportSource, TicketDetailDisclosure flow,
            JdbcTemplate db, ObjectMapper json) {
        this.reports = reports;
        this.access = access;
        this.scope = scope;
        this.supportSource = supportSource;
        this.flow = flow;
        this.db = db;
        this.json = json;
    }

    @Override
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public ReportSnapshotReader.Summary apply(ReportFilter filter, Cell cell) {
        if (filter == null || filter.group() != MetricGroup.SUPPORT || cell == null) throw ReportFilter.invalid();
        var owner = access.currentSession();
        access.requirePermission(owner, Permission.SUPPORT_VIEW);
        var summary = reports.apply(filter);
        var id = summary.snapshotId();
        var stored = load(owner, id);
        var cut = selection(owner, id, cell, stored);
        rights(cut);
        var source = source();
        var metric = cell == Cell.RECEIVED
                ? SupportReportSource.TicketMetric.RECEIVED
                : SupportReportSource.TicketMetric.RESOLVED;
        var rows = source.ticketRows(metric, cut.from(), cut.until(), cut.asOf(), cut.allQueues(), cut.queues(),
                        TicketDetailDisclosure.MAX_TICKETS + 1).stream()
                .map(r -> new Member(r.ticketId(), r.occurredAt()))
                .sorted(Comparator.comparing(Member::ticketId))
                .toList();
        if (rows.size() > TicketDetailDisclosure.MAX_TICKETS) throw new ReportSnapshotExpiredException();
        var cursors = new HashMap<UUID, UUID>();
        rows.forEach(r -> cursors.put(r.ticketId(), UUID.randomUUID()));
        var pinned = flow.capture(owner, cut.scopeVersion(), cut.queues(), Set.copyOf(cursors.keySet()));
        var receipt = new Receipt(FORMAT, cut, rows, cursors, pinned);
        validate(receipt);
        flow.requireCurrent(pinned, cursors.keySet());
        rights(cut);
        if (db.update("update reporting.applied_snapshot set summary=jsonb_set(summary,'{ticketDetail}',?::jsonb) where id=? and not jsonb_exists(summary,'ticketDetail')",
                encode(receipt), id) != 1) {
            throw new ReportSnapshotExpiredException();
        }
        return summary;
    }

    @Override
    public Page read(UUID id, UUID cursor, int size) {
        return slice(checked(access.currentSession(), id, null).receipt, cursor, size);
    }

    @Override
    public Binding prepare(UUID id) {
        var owner = access.currentSession();
        var r = checked(owner, id, null).receipt;
        var grant = access.authorizeExport(owner, Set.of(MetricGroup.SUPPORT), ReportDetail.TICKET_DETAILS);
        if (!owner.equals(grant.owner()) || grant.scopeVersion() != r.cut.scopeVersion()) throw new ForbiddenException();
        var b = new Binding(id, r.cut.cell(), grant);
        checkGrant(b, false);
        return b;
    }

    @Override
    public Page page(Binding b, UUID cursor, int size) {
        return slice(export(b, false).receipt, cursor, size);
    }

    @Override
    public ExportCut requireReady(Binding b) {
        var stored = export(b, false);
        var feed = stored.receipt.cut().cell() == Cell.RECEIVED ? "TICKET_RECEIVED" : "TICKET_RESOLVED";
        return ExportCut.from(stored.summary, Map.of(feed, new ReportSnapshotReader.Cut(stored.summary.asOf(), null)));
    }

    @Override
    public void requireDownload(Binding b) {
        export(b, true);
    }

    private Stored export(Binding b, boolean download) {
        checkGrant(b, download);
        var r = checked(b.grant().owner(), b.snapshotId(), b);
        checkGrant(b, download);
        return r;
    }

    private void checkGrant(Binding b, boolean download) {
        if (b == null || b.grant() == null || b.cell() == null || b.grant().detail() != ReportDetail.TICKET_DETAILS
                || !b.grant().groups().equals(Set.of(MetricGroup.SUPPORT))) throw new ForbiddenException();
        if (download) {
            if (!b.grant().owner().equals(access.currentSession())) throw new ForbiddenException();
            access.requireDownload(b.grant());
        } else {
            access.recheckExport(b.grant());
        }
    }

    private Stored checked(Session owner, UUID id, Binding b) {
        var stored = load(owner, id);
        var r = stored.receipt;
        if (r == null || r.format != FORMAT || r.cut == null || !owner.equals(r.cut.owner())
                || !id.equals(r.cut.snapshotId())) throw new ForbiddenException();
        rights(r.cut);
        if (b != null && (b.cell() != r.cut.cell() || b.grant().scopeVersion() != r.cut.scopeVersion()))
            throw new ForbiddenException();
        if (stored.expired || !ReportDictionary.versionFor(MetricGroup.SUPPORT).equals(stored.summary.definitionVersion())
                || !selection(owner, id, r.cut.cell(), stored).equals(r.cut))
            throw new ReportSnapshotExpiredException();
        validate(r);
        flow.requireCurrent(r.flowProof, r.cursors.keySet());
        rights(r.cut);
        return stored;
    }

    private void rights(Selection cut) {
        var o = cut.owner();
        access.requirePermission(o, Permission.REPORT_VIEW);
        access.requirePermission(o, Permission.SUPPORT_VIEW);
        if (!access.reportGroups(o).contains(MetricGroup.SUPPORT) || access.scopeVersion(o) != cut.scopeVersion())
            throw new ForbiddenException();
        if (o.realm() == Realm.MASTER) return;
        if (cut.allQueues() || cut.queues().isEmpty()) throw new ForbiddenException();
        if (!access.queues(o, QueueAction.VIEW).containsAll(cut.queues())) throw new ForbiddenException();
        for (var queue : cut.queues()) scope.requireAggregateQueue(o, queue);
    }

    private SupportReportSource source() {
        var s = supportSource.getIfAvailable();
        if (s == null) throw new ReportSnapshotExpiredException();
        return s;
    }

    static void validate(Receipt r) {
        if (r.cut.distinctTickets() != r.original.size() || r.cursors.size() != r.original.size()
                || new HashSet<>(r.cursors.values()).size() != r.original.size())
            throw new ReportSnapshotExpiredException();
        if (r.flowProof == null || !r.cut.owner().equals(r.flowProof.owner())
                || r.cut.scopeVersion() != r.flowProof.authorityVersion()
                || !r.flowProof.teams().equals(r.cut.queues())
                || !r.flowProof.rows().keySet().equals(r.cursors.keySet()))
            throw new ReportSnapshotExpiredException();
        Set<UUID> ids = new HashSet<>();
        for (var m : r.original) {
            if (m.ticketId() == null || !ids.add(m.ticketId()) || r.cursors.get(m.ticketId()) == null
                    || m.occurredAt() == null || m.occurredAt().isBefore(r.cut.from())
                    || !m.occurredAt().isBefore(r.cut.until()) || m.occurredAt().isAfter(r.cut.asOf()))
                throw new ReportSnapshotExpiredException();
        }
    }

    static Page slice(Receipt r, UUID cursor, int size) {
        if (size < 1 || size > 200) throw ReportFilter.invalid();
        int start = 0;
        if (cursor != null) {
            while (start < r.original.size() && !cursor.equals(r.cursors.get(r.original.get(start).ticketId())))
                start++;
            if (start == r.original.size()) throw new ForbiddenException();
            start++;
        }
        int end = start + Math.min(size, r.original.size() - start);
        var items = r.original.subList(start, end).stream()
                .map(m -> new Row(r.cut.cell(), m.occurredAt().atZone(ZoneId.of(ReportFilter.ZONE)).toLocalDate()))
                .toList();
        return new Page(r.cut.snapshotId(), items, r.original.size(),
                end < r.original.size() ? r.cursors.get(r.original.get(end - 1).ticketId()) : null);
    }

    private Selection selection(Session owner, UUID id, Cell cell, Stored s) {
        var summary = s.summary;
        var f = summary.filter();
        if (!id.equals(summary.snapshotId()) || f.group() != MetricGroup.SUPPORT
                || f.feature() != null || f.platform() != null || f.product() != null
                || f.voucherId() != null || f.dimensions() != null)
            throw ReportFilter.invalid();
        String key = cell == Cell.RECEIVED ? "received" : "resolved";
        var m = summary.totals().get(key);
        if (m == null || m.value() == null || m.value() < 0
                || !(m.availability() == ReportSnapshotReader.Availability.DATA
                        || m.availability() == ReportSnapshotReader.Availability.CONFIRMED_ZERO))
            throw new ReportSnapshotExpiredException();
        boolean allQueues = owner.realm() == Realm.MASTER && s.queues.isEmpty();
        if (m.value() > TicketDetailDisclosure.MAX_TICKETS || s.queues.size() > TicketDetailDisclosure.MAX_TEAMS
                || (!allQueues && s.queues.isEmpty()) || summary.asOf() == null)
            throw new ReportSnapshotExpiredException();
        return new Selection(id, owner, summary.scopeVersion(), cell, f.start(), f.until(),
                summary.asOf(), allQueues, s.queues, m.value());
    }

    private Stored load(Session owner, UUID id) {
        access.requirePermission(owner, Permission.REPORT_VIEW);
        access.requirePermission(owner, Permission.SUPPORT_VIEW);
        if (!access.reportGroups(owner).contains(MetricGroup.SUPPORT)) throw new ForbiddenException();
        return db.query("""
                select summary->>'result',summary->>'aggregateQueues',summary->>'ticketDetail',invalidated_at is not null
                from reporting.applied_snapshot where id=? and principal_id=? and realm=? and metric_group='SUPPORT' and summary->>'ownerSession'=?
                """, (rs, i) -> new Stored(
                        decode(rs.getString(1), new TypeReference<>() {}),
                        decode(rs.getString(2), new TypeReference<>() {}),
                        rs.getString(3) == null ? null : decode(rs.getString(3), new TypeReference<>() {}),
                        rs.getBoolean(4)),
                id, owner.principalId(), owner.realm().name(), owner.sessionId())
                .stream().findFirst().orElseThrow(ForbiddenException::new);
    }

    private <T> T decode(String raw, TypeReference<T> type) {
        try {
            return json.readValue(raw, type);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new ReportSnapshotExpiredException();
        }
    }

    private String encode(Receipt r) {
        try {
            return json.writeValueAsString(r);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid private ticket proof", e);
        }
    }
}
