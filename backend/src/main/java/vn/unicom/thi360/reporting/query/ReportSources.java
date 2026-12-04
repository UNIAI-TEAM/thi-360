package vn.unicom.thi360.reporting.query;

import java.util.*;
import java.time.Instant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import vn.unicom.thi360.reporting.ledger.CashLedger;
import vn.unicom.thi360.reporting.ledger.LedgerProjection;
import vn.unicom.thi360.reporting.metric.MetricSnapshotReader;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection;
import vn.unicom.thi360.reporting.metric.OperationalMetricProjection.Partition;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Feed;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;

@Component
class ReportSources {
    record Candidate(OrderLine line, UUID transition) {}
    record PartitionCut(Partition partition,Instant from,Instant until,Long watermark) {}
    record Capture(Map<String,Cut> cuts, Map<String,Measure> measures, List<Candidate> rows,List<PartitionCut> metricCuts) {}
    private final CashLedger ledger;
    private final MetricSnapshotReader metrics;
    private final TransactionTemplate readPinned;

    ReportSources(CashLedger ledger, MetricSnapshotReader metrics, PlatformTransactionManager tx) {
        this.ledger = ledger;
        this.metrics = metrics;
        this.readPinned = new TransactionTemplate(tx);
        readPinned.setReadOnly(true);
        readPinned.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        readPinned.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    Capture capture(ReportFilter f, List<ReportDictionary.Definition> dictionary,Set<UUID> aggregateQueues) {
        var c = new Capture(new TreeMap<>(),new TreeMap<>(),new ArrayList<>(),new ArrayList<>());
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
                } else if (f.group() == vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup.AI)
                    pinMetrics(f,c,Set.of(new Partition(Dataset.OFFICIAL,Feed.AI_TASK,null)));
                else {
                    var partitions=new HashSet<Partition>();
                    for (var queue:aggregateQueues) for (var feed:List.of(Feed.TICKET_RECEIVED,Feed.TICKET_RESOLVED))
                        partitions.add(new Partition(Dataset.OFFICIAL,feed,queue));
                    pinMetrics(f,c,Set.copyOf(partitions));
                }
            }
            case EXAM_LEARNING -> { /* Pending published score, attempt and FR-15 history. */ }
        }
        return c;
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
                "reversed",t.reversed(),"netRefund",t.netRefund(),"net",t.net());
        amounts.forEach((k,v) -> c.measures.put(k,observed ? new Measure(Availability.DATA,v,
                incomplete ? "CONFIRMED_CASH_WITH_MISSING_ORDER_HISTORY" : "AT_LEDGER_CUT")
                : new Measure(Availability.NO_MATCH,null,"NO_MATCHING_ROWS")));
        for (var detail : r.rows()) {
            var m = detail.movement();
            if (m.source() != null) c.rows.add(new Candidate(new OrderLine(m.orderId(),m.kind().name(),m.confirmedAt(),m.vnd()),m.source().transitionId()));
        }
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
        } else c.measures.put(feed == Feed.TICKET_RECEIVED ? "received" : "resolved",
                new Measure(state,counts.map(OperationalMetricProjection.Counts::distinctIds).orElse(null),feed.name()));
    }

    static boolean matches(String metric, String kind) {
        return switch(metric) {
            case "primary" -> kind.equals("PRIMARY"); case "excess" -> kind.equals("EXCESS");
            case "gross" -> kind.equals("PRIMARY") || kind.equals("EXCESS");
            case "refund" -> kind.startsWith("REFUND_"); case "reversed" -> kind.equals("REVERSAL");
            case "netRefund" -> kind.startsWith("REFUND_") || kind.equals("REVERSAL"); case "net" -> true;
            default -> false;
        };
    }
}
