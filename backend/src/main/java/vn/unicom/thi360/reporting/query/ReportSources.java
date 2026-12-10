package vn.unicom.thi360.reporting.query;

import java.time.Instant;
import java.util.*;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.ai.spi.AiReportSource;
import vn.unicom.thi360.commerce.metricfeed.spi.GrantUsageEvidence;
import vn.unicom.thi360.identity.spi.OperationsAccess;
import vn.unicom.thi360.reporting.ledger.CashLedger;
import vn.unicom.thi360.reporting.ledger.LedgerProjection;
import vn.unicom.thi360.reporting.metric.LearningCohortSelector;
import vn.unicom.thi360.support.spi.SupportReportSource;
import static vn.unicom.thi360.reporting.query.ReportSnapshotReader.*;

@Component
class ReportSources {
    record Capture(Map<String, Cut> cuts, Map<String, Measure> measures,
            Map<String, LearningCohortSelector.Receipt> learning) {}
    private static final List<String> GRANT_KEYS = List.of(
            "issuedGrants", "purchaseGrants", "classGrants", "compensationGrants", "allowedAttempts", "usedAttempts");
    private final ReportLearning learning;
    private final CashLedger ledger;
    private final Optional<GrantUsageEvidence> grants;
    private final Optional<AiReportSource> aiSource;
    private final Optional<SupportReportSource> supportSource;

    ReportSources(CashLedger ledger, Optional<GrantUsageEvidence> grants, Optional<AiReportSource> aiSource,
            Optional<SupportReportSource> supportSource, ReportLearning learning) {
        this.ledger = ledger;
        this.grants = grants;
        this.aiSource = aiSource;
        this.supportSource = supportSource;
        this.learning = learning;
    }

    Capture capture(UUID snapshot, ReportFilter f, List<ReportDictionary.Definition> dictionary,
            boolean allSupportQueues, Set<UUID> aggregateQueues, Instant asOf, OperationsAccess.Session owner) {
        var c = new Capture(new TreeMap<>(), new TreeMap<>(), new TreeMap<>());
        dictionary.forEach(d -> c.measures.put(d.key(), new Measure(Availability.SOURCE_UNAVAILABLE, null, "MISSING_HISTORY")));
        switch (f.group()) {
            case COMMERCE -> {
                if (f.dimensions() == null) cash(f, c);
                else dictionary.stream().filter(d -> !d.family().equals("GRANT"))
                        .forEach(d -> c.measures.put(d.key(), new Measure(Availability.NOT_APPLICABLE, null, "UNSUPPORTED_DIMENSION")));
                grants(f, c);
            }
            case AI, SUPPORT -> {
                if (f.platform() != null || f.product() != null || f.voucherId() != null || f.dimensions() != null) {
                    dictionary.forEach(d -> c.measures.put(d.key(), new Measure(Availability.NOT_APPLICABLE, null, "UNSUPPORTED_DIMENSION")));
                } else if (f.group() == OperationsAccess.MetricGroup.AI) {
                    ai(f, asOf, c);
                } else {
                    support(f, allSupportQueues, aggregateQueues, asOf, c);
                }
            }
            case EXAM_LEARNING -> { /* Learning sources are pinned per measure below. */ }
        }
        learning.capture(snapshot, owner, f, c.measures, c.learning);
        return c;
    }

    private void ai(ReportFilter f, Instant asOf, Capture c) {
        if (aiSource.isEmpty()) {
            for (var key : List.of("tasks", "processing", "succeeded", "failed", "aiUsers", "chargedUnits")) {
                c.measures.put(key, new Measure(Availability.SOURCE_UNAVAILABLE, null, "AI_TASK"));
            }
            return;
        }
        var summary = aiSource.get().summarize(f.start(), f.until(), asOf, Optional.ofNullable(f.feature()));
        c.cuts.put("AI_TASK", new Cut(asOf, null));
        c.measures.put("tasks", measured(summary.tasks(), "AI_TASK"));
        c.measures.put("processing", measured(summary.processing(), "AI_TASK"));
        c.measures.put("succeeded", measured(summary.succeeded(), "AI_TASK"));
        c.measures.put("failed", measured(summary.failed(), "AI_TASK"));
        c.measures.put("aiUsers", measured(summary.distinctUsers(), "AI_USAGE_AT_CUT"));
        c.measures.put("chargedUnits", measured(summary.chargedUnits(), "AI_USAGE_AT_CUT"));
    }

    private void support(ReportFilter f, boolean allSupportQueues, Set<UUID> aggregateQueues, Instant asOf, Capture c) {
        if (supportSource.isEmpty()) {
            c.measures.put("incidents", new Measure(Availability.SOURCE_UNAVAILABLE, null, "INCIDENT_SOURCE_UNAVAILABLE"));
            return;
        }
        var summary = supportSource.get().summarize(f.start(), f.until(), asOf, allSupportQueues, aggregateQueues);
        c.cuts.put("TICKET_RECEIVED", new Cut(asOf, null));
        c.cuts.put("TICKET_RESOLVED", new Cut(asOf, null));
        c.measures.put("received", measured(summary.received(), "TICKET_RECEIVED"));
        c.measures.put("resolved", measured(summary.resolved(), "TICKET_RESOLVED"));
        c.measures.put("incidents", measured(summary.incidents(), "SUPPORT_INCIDENTS"));
        c.measures.put("firstResponseOverdue", measured(summary.firstResponseOverdue(), "FIRST_RESPONSE_SLA"));
    }

    private static Measure measured(long value, String reason) {
        return new Measure(value == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA, value, reason);
    }

    private void cash(ReportFilter f, Capture c) {
        var cut = ledger.pin();
        var r = ledger.read(cut, new LedgerProjection.Window(f.fromDate(), f.toDate(), f.platform(), f.product(), f.voucherId()));
        c.cuts.put("commerce", new Cut(cut.asOf(), cut.commerceWatermark()));
        boolean incomplete = r.rows().stream().anyMatch(LedgerProjection.Detail::missingOrderHistory);
        var t = r.totals();
        var counts = Map.of("people", r.buyerIds().size(), "paidOrders", r.paidOrderIds().size(),
                "freeOrders", r.freeOrderIds().size(), "pendingOrders", r.pendingOrderIds().size());
        // A cash cut establishes observed amounts; it does not attest full source-period coverage.
        boolean observed = !r.rows().isEmpty() || counts.values().stream().anyMatch(n -> n > 0);
        counts.forEach((k, v) -> c.measures.put(k, incomplete ? new Measure(Availability.SOURCE_UNAVAILABLE, null, "MISSING_ORDER_HISTORY")
                : observed ? new Measure(Availability.DATA, v.longValue(), "AT_LEDGER_CUT") : new Measure(Availability.NO_MATCH, null, "NO_MATCHING_ROWS")));
        var amounts = Map.of("primary", t.primary(), "excess", t.excess(), "gross", t.gross(), "refund", t.refund(),
                "net", t.net());
        amounts.forEach((k, v) -> c.measures.put(k, observed ? new Measure(Availability.DATA, v,
                incomplete ? "CONFIRMED_CASH_WITH_MISSING_ORDER_HISTORY" : "AT_LEDGER_CUT")
                : new Measure(Availability.NO_MATCH, null, "NO_MATCHING_ROWS")));
        c.measures.put("voucherDiscount", incomplete ? new Measure(Availability.SOURCE_UNAVAILABLE, null, "MISSING_ORDER_HISTORY")
                : observed ? new Measure(Availability.DATA, t.voucherDiscount(), "AT_LEDGER_CUT")
                : new Measure(Availability.NO_MATCH, null, "NO_MATCHING_ROWS"));
    }
    private void grants(ReportFilter f, Capture c) {
        if (f.platform() != null || f.product() != null || f.voucherId() != null) {
            putAllGrants(c, new Measure(Availability.NOT_APPLICABLE, null, "UNSUPPORTED_SELLING_DIMENSION"));
            return;
        }
        var d = f.dimensions();
        if (d != null && (d.productVersionId() != null || d.form() != null || d.subjectId() != null || d.status() != null)) {
            putAllGrants(c, new Measure(Availability.NOT_APPLICABLE, null, "UNSUPPORTED_DIMENSION"));
            return;
        }
        var source = grants.orElse(null);
        if (source == null) {
            return;
        }
        var period = source.summarizePeriod(new GrantUsageEvidence.PeriodFilter(
                f.start(), f.until(), d == null ? null : d.examId()));
        c.cuts.put("grants", new Cut(period.asOf(), null));
        c.measures.put("issuedGrants", grantMeasure(period.issuedGrants()));
        c.measures.put("purchaseGrants", grantMeasure(period.purchaseGrants()));
        c.measures.put("classGrants", grantMeasure(period.classGrants()));
        c.measures.put("compensationGrants", grantMeasure(period.compensationGrants()));
        c.measures.put("allowedAttempts", grantMeasure(period.allowedAttempts()));
        c.measures.put("usedAttempts", grantMeasure(period.usedAttempts()));
    }

    private static void putAllGrants(Capture c, Measure measure) {
        for (var key : GRANT_KEYS) {
            c.measures.put(key, measure);
        }
    }

    private static Measure grantMeasure(long count) {
        return new Measure(count == 0 ? Availability.CONFIRMED_ZERO : Availability.DATA, count, "AT_GRANT_CUT");
    }
}
