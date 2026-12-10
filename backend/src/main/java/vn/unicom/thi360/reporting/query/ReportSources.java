package vn.unicom.thi360.reporting.query;

import java.util.*;
import java.time.Instant;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence;
import vn.unicom.thi360.reporting.metric.IncidentReportEvidence.ReadReceipt;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence;
import vn.unicom.thi360.reporting.metric.IncidentExportEvidence.Receipt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.reporting.ledger.CashLedger;
import vn.unicom.thi360.reporting.ledger.LedgerProjection;
import vn.unicom.thi360.reporting.metric.MetricSnapshotReader;
import vn.unicom.thi360.reporting.metric.IncidentMembershipSnapshotReader;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.identity.spi.SupportReportScope;
import vn.unicom.thi360.shared.api.ForbiddenException;
import org.springframework.dao.DataAccessException;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;

@Component
class ReportSources {
    record PartitionCut(Partition partition,Instant from,Instant until,Long watermark) {}
    record Capture(Map<String, Cut> cuts, Map<String, Measure> measures, List<PartitionCut> metricCuts,
            UUID incidentCut, Receipt incidentReceipt, ReadReceipt readReceipt,
            Map<String, LearningCohortSelector.Receipt> learning) {}
    private final ReportLearning learning;
    private final CashLedger ledger;
    private final MetricSnapshotReader metrics;
    private final OperationsAccess access;
    private final SupportReportScope supportScope;
    private final IncidentExportEvidence evidence;
    private final IncidentReportEvidence reads;
    private final Optional<IncidentMembershipSnapshotReader> incidents;
    private final TransactionTemplate readPinned;

    ReportSources(CashLedger ledger, MetricSnapshotReader metrics, Optional<IncidentMembershipSnapshotReader> incidents,
            OperationsAccess access, SupportReportScope supportScope, IncidentExportEvidence evidence,
            IncidentReportEvidence reads, ReportLearning learning, PlatformTransactionManager tx) {
        this.incidents = incidents;
        this.access = access;
        this.supportScope = supportScope;
        this.evidence = evidence;
        this.reads = reads;
        this.learning = learning;
        this.ledger = ledger;
        this.metrics = metrics;
        this.readPinned = new TransactionTemplate(tx);
        readPinned.setReadOnly(true);
        readPinned.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        readPinned.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    Capture capture(UUID snapshot,ReportFilter f, List<ReportDictionary.Definition> dictionary,Set<UUID> aggregateQueues,OperationsAccess.Session owner) {
        var c = new Capture(new TreeMap<>(), new TreeMap<>(), new ArrayList<>(), null, null, null, new TreeMap<>());
        dictionary.forEach(d -> c.measures.put(d.key(), new Measure(Availability.SOURCE_UNAVAILABLE,null,"MISSING_HISTORY")));
        switch(f.group()) {
            case COMMERCE -> {
                if (f.dimensions() == null) cash(f,c);
                else dictionary.stream().filter(d -> !d.family().equals("GRANT"))
                        .forEach(d -> c.measures.put(d.key(),new Measure(Availability.NOT_APPLICABLE,null,"UNSUPPORTED_DIMENSION")));
            }
            case AI, SUPPORT -> {
                if (f.platform() != null || f.product() != null || f.voucherId() != null || f.dimensions() != null) {
                    dictionary.forEach(d -> c.measures.put(d.key(),new Measure(Availability.NOT_APPLICABLE,null,"UNSUPPORTED_DIMENSION")));
                } else if (f.group() == OperationsAccess.MetricGroup.AI)
                    pinMetrics(f,c,Set.of(new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null)));
                else {
                    var partitions=new HashSet<Partition>();
                    for (var queue:aggregateQueues) for (var feed:List.of(Feed.TICKET_RECEIVED,Feed.TICKET_RESOLVED))
                        partitions.add(new Partition(Dataset.OFFICIAL,feed,queue));
                    pinMetrics(f,c,Set.copyOf(partitions));
                    var cut = captureIncidents(f,aggregateQueues);
                    var selection=selection(f,aggregateQueues,cut.orElse(null));
                    var read=cut.isPresent() ? reads.pin(selection).orElse(null) : null;
                    var value=readIncident(f,aggregateQueues,cut.orElse(null),read);
                    c.measures.put("incidents",value);
                    var receipt=value.value()==null ? null : pinIncident(owner,aggregateQueues,cut.orElseThrow());
                    return new Capture(c.cuts, c.measures, c.metricCuts, cut.orElse(null), receipt, read, c.learning);
                }
            }
            case EXAM_LEARNING -> { /* Learning sources are pinned per measure below. */ }
        }
        learning.capture(snapshot,owner,f,c.measures,c.learning);
        return c;
    }

    private Optional<UUID> captureIncidents(ReportFilter f,Set<UUID> teams) {
        try {
            return incidents.flatMap(reader -> reader.capture(Dataset.OFFICIAL,teams,f.start(),f.until()));
        } catch (DataAccessException | ForbiddenException unavailable) {
            return Optional.empty();
        }
    }

    static IncidentReportEvidence.Selection selection(ReportFilter filter,Set<UUID> teams,UUID cut) {
        return new IncidentReportEvidence.Selection(Set.of(filter.group()),OperationsAccess.ReportDetail.TOTALS,
                teams,Dataset.OFFICIAL,filter.start(),filter.until(),cut);
    }

    Measure readIncident(ReportFilter filter,Set<UUID> teams,UUID cut,ReadReceipt receipt) {
        if (receipt==null || cut==null) return incidentUnavailable();
        var result=reads.read(selection(filter,teams,cut),receipt);
        if (result.counts().isEmpty()) return incidentUnavailable();
        return new Measure(Availability.valueOf(result.availability().name()),result.counts().get().distinctIds(),"AT_INCIDENT_MEMBERSHIP_CUT");
    }

    private void requireSelectedQueues(OperationsAccess.Session owner, Set<UUID> teams) {
        if (teams.isEmpty()) throw new ForbiddenException();
        for (UUID team : teams) supportScope.requireAggregateQueue(owner,team);
    }

    private IncidentExportEvidence.Binding incidentBinding(OperationsAccess.Session owner, Set<UUID> teams, UUID cut) {
        requireSelectedQueues(owner,teams);
        var grant=access.authorizeExport(owner,Set.of(OperationsAccess.MetricGroup.SUPPORT),OperationsAccess.ReportDetail.TOTALS);
        return new IncidentExportEvidence.Binding(grant,teams,Dataset.OFFICIAL,cut);
    }

    private Receipt pinIncident(OperationsAccess.Session owner,Set<UUID> teams,UUID cut) {
        try {
            return evidence.pin(incidentBinding(owner,teams,cut)) instanceof Receipt r ? r : null;
        } catch (ForbiddenException unavailable) { return null; }
    }

    void requireFinalIncidents(OperationsAccess.ExportGrant grant,ReportFilter filter,Set<UUID> teams,UUID cut,
            ReadReceipt read,Receipt receipt,long expectedCount) {
        if (cut==null || read==null || receipt==null)
            throw new ForbiddenException();
        requireSelectedQueues(grant.owner(),teams);
        var original=new IncidentExportEvidence.Binding(grant,teams,Dataset.OFFICIAL,cut);
        evidence.requireFinalExport(original,selection(filter,teams,cut),read,receipt,expectedCount);
        requireSelectedQueues(grant.owner(),teams);
    }

    Measure readIncidents(OperationsAccess.Session owner,Set<UUID> teams,UUID cut,Receipt receipt) {
        if (cut==null || receipt==null) return incidentUnavailable();
        try {
            var binding=incidentBinding(owner,teams,cut);
            var reading=evidence.read(binding,receipt);
            if (reading.counts().isPresent() && incidentBinding(owner,teams,cut).equals(binding))
                return new Measure(Availability.valueOf(reading.availability().name()),reading.counts().get().distinctIds(),"AT_INCIDENT_MEMBERSHIP_CUT");
        } catch (ForbiddenException unavailable) { return incidentUnavailable(); }
        return incidentUnavailable();
    }

    static Measure incidentUnavailable() {
        return new Measure(Availability.SOURCE_UNAVAILABLE,null,"INCIDENT_SOURCE_UNAVAILABLE");
    }

    private void cash(ReportFilter f, Capture c) {
        var cut = ledger.pin();
        var r = ledger.read(cut,new LedgerProjection.Window(f.fromDate(),f.toDate(),f.platform(),f.product(),f.voucherId()));
        c.cuts.put("commerce",new Cut(cut.asOf(),cut.commerceWatermark()));
        boolean incomplete = r.rows().stream().anyMatch(LedgerProjection.Detail::missingOrderHistory);
        var t = r.totals();
        var counts = Map.of("people",r.buyerIds().size(),"paidOrders",r.paidOrderIds().size(),
                "freeOrders",r.freeOrderIds().size(),"pendingOrders",r.pendingOrderIds().size());
        // A cash cut establishes observed amounts; it does not attest full source-period coverage.
        boolean observed = !r.rows().isEmpty() || counts.values().stream().anyMatch(n -> n > 0);
        counts.forEach((k,v) -> c.measures.put(k, incomplete ? new Measure(Availability.SOURCE_UNAVAILABLE,null,"MISSING_ORDER_HISTORY")
                : observed ? new Measure(Availability.DATA,v.longValue(),"AT_LEDGER_CUT") : new Measure(Availability.NO_MATCH,null,"NO_MATCHING_ROWS")));
        var amounts = Map.of("primary",t.primary(),"excess",t.excess(),"gross",t.gross(),"refund",t.refund(),
                "net",t.net());
        amounts.forEach((k,v) -> c.measures.put(k,observed ? new Measure(Availability.DATA,v,
                incomplete ? "CONFIRMED_CASH_WITH_MISSING_ORDER_HISTORY" : "AT_LEDGER_CUT")
                : new Measure(Availability.NO_MATCH,null,"NO_MATCHING_ROWS")));
        c.measures.put("voucherDiscount", incomplete ? new Measure(Availability.SOURCE_UNAVAILABLE,null,"MISSING_ORDER_HISTORY")
                : observed ? new Measure(Availability.DATA,t.voucherDiscount(),"AT_LEDGER_CUT")
                : new Measure(Availability.NO_MATCH,null,"NO_MATCHING_ROWS"));
    }

    private void pinMetrics(ReportFilter f,Capture c,Set<Partition> authorized) {
        var cuts = metrics.pin(authorized,f.start(),f.until());
        // pin() runs in a new transaction. The caller may already be on a database snapshot
        // older than the committed cuts; read exactly those cuts in a snapshot opened after pin.
        readPinned.executeWithoutResult(ignored -> {
            for (var feed:Feed.values()) {
                var selected=authorized.stream().filter(p -> p.feed()==feed)
                        .sorted(Comparator.comparing(Partition::teamId,Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
                if (selected.isEmpty()) continue;
                var subset=new HashMap<Partition,MetricSnapshotReader.Cut>();
                for (int i=0;i<selected.size();i++) {
                    var p=selected.get(i);
                    var cut=Objects.requireNonNull(cuts.get(p));
                    Long mark=cut.watermark().isPresent() ? cut.watermark().getAsLong() : null;
                    c.metricCuts.add(new PartitionCut(p,cut.from(),cut.until(),mark));
                    // Ordinals distinguish the selected source cuts without publishing internal queue IDs.
                    c.cuts.put(selected.size()==1 ? feed.name() : feed.name()+":"+(i+1),new Cut(null,mark));
                    subset.put(p,cut);
                }
                var reading=feed==Feed.AI_TASK ? metrics.read(subset.get(selected.getFirst()),Optional.ofNullable(f.feature()))
                        : metrics.readSupport(Set.copyOf(selected),Map.copyOf(subset));
                measures(c,feed,reading);
            }
        });
    }

    private void measures(Capture c,Feed feed,OperationalMetricProjection.Reading r) {
        var state = Availability.valueOf(r.availability().name());
        var counts = r.counts();
        if (feed == Feed.AI_TASK) {
            var tasks = counts.flatMap(OperationalMetricProjection.Counts::tasks);
            c.measures.put("tasks",new Measure(state,counts.map(OperationalMetricProjection.Counts::distinctIds).orElse(null),feed.name()));
            c.measures.put("processing",new Measure(state,tasks.map(OperationalMetricProjection.TaskCounts::processing).orElse(null),feed.name()));
            c.measures.put("succeeded",new Measure(state,tasks.map(OperationalMetricProjection.TaskCounts::succeeded).orElse(null),feed.name()));
            c.measures.put("failed",new Measure(state,tasks.map(OperationalMetricProjection.TaskCounts::failed).orElse(null),feed.name()));
            var usage = counts.flatMap(OperationalMetricProjection.Counts::usage);
            var missing = new Measure(state == Availability.NO_MATCH ? state : Availability.SOURCE_UNAVAILABLE,
                    null, "AI_USAGE_NOT_MEASURED");
            c.measures.put("aiUsers", usage.map(u -> measuredUsage(u.distinctUsers())).orElse(missing));
            c.measures.put("chargedUnits", usage.map(u -> measuredUsage(u.chargedUnits())).orElse(missing));
        } else c.measures.put(feed == Feed.TICKET_RECEIVED ? "received" : "resolved",
                new Measure(state,counts.map(OperationalMetricProjection.Counts::distinctIds).orElse(null),feed.name()));
    }

    private static Measure measuredUsage(long value) {
        return new Measure(value == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA, value, "AI_USAGE_AT_CUT");
    }

}
