package vn.unicom.thi360.reporting.metric;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.identity.spi.OperationsAccess.Session;
import vn.unicom.thi360.identity.spi.OperationsAccess.ExportGrant;
import vn.unicom.thi360.identity.spi.OperationsAccess.MetricGroup;
import vn.unicom.thi360.identity.spi.OperationsAccess.ReportDetail;
import vn.unicom.thi360.reporting.metric.MetricEventConsumer.Dataset;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.UnauthenticatedException;
import vn.unicom.thi360.support.workflow.spi.BackgroundIncidentDisclosure;
import java.sql.Connection;

/** Server-only receipts for REPORT. REPORT retains these with its original job, grant and exact teams.
 * READY and download each require their own live export authorization before the receipt recheck.
 * Denials raised by ACCESS or FLOW must abort artifact release; no public endpoint exposes receipts. */
@Service
public class IncidentExportEvidence {
    // Page boundaries are part of the stored proof: never reinterpret receipts under a new layout.
    private static final int FORMAT = 2;
    private static final int PAGE_SIZE = 100;
    public record PageMark(List<UUID> candidates, int visibleCount, String comparisonDigest) {
        public PageMark { candidates = List.copyOf(candidates); }
        @Override public String toString() { return "PageMark[private]"; }
    }
    public record Binding(ExportGrant grant, Set<UUID> teams, Dataset dataset, UUID snapshotId) {
        public Binding { teams = Set.copyOf(teams); }
        @Override public String toString() { return "Binding[private]"; }
    }
    public sealed interface Decision permits Receipt, Refusal {}
    public enum Refusal implements Decision, PageResult { DENIED, UNAVAILABLE, CHANGED }
    public record Receipt(int format, Binding binding, UUID epoch, List<PageMark> pages) implements Decision {
        public Receipt { pages = List.copyOf(pages); }
        @Override public String toString() { return "Receipt[private]"; }
    }

    private final JdbcTemplate db;
    private final Optional<BackgroundIncidentDisclosure> disclosure;
    public IncidentExportEvidence(JdbcTemplate db, Optional<BackgroundIncidentDisclosure> disclosure) {
        this.db = db;
        this.disclosure = disclosure;
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Decision pin(Binding binding) {
        return check(binding,null);
    }

    private Decision check(Binding binding, Receipt original) {
        try {
            return evaluate(binding,original);
        } catch (ForbiddenException | UnauthenticatedException denied) {
            return Refusal.DENIED;
        } catch (DataAccessException | IllegalStateException | BackgroundIncidentDisclosure.SavedEpochUnavailable unavailable) {
            return Refusal.UNAVAILABLE;
        }
    }

    private Decision evaluate(Binding binding, Receipt original) {
        var grant = binding.grant();
        var teams = binding.teams();
        var snapshotId = binding.snapshotId();
        if (teams.isEmpty() || grant == null || grant.detail() != ReportDetail.TOTALS
                || !grant.groups().contains(MetricGroup.SUPPORT)) return Refusal.DENIED;
        var result = pages(grant.owner(),grant.scopeVersion(),teams,binding.dataset(),snapshotId,
                original == null ? null : new PageProof(original.epoch(),original.pages()));
        return result instanceof PageProof verified
                ? new Receipt(FORMAT,binding,verified.epoch(),verified.pages()) : (Refusal)result;
    }

    sealed interface PageResult permits PageProof, Refusal {}
    record PageProof(UUID epoch,List<PageMark> pages) implements PageResult {
        PageProof { pages = List.copyOf(pages); }
        @Override public String toString() { return "PageProof[private]"; }
    }

    // Both callers hold their entry point's repeatable-read transaction. Join it without a new
    // boundary; FLOW and ACCESS still open independent transactions for live authorization.
    PageResult pages(Session owner,long version,Set<UUID> teams,Dataset dataset,UUID snapshotId,PageProof original) {
        if (disclosure.isEmpty() || snapshotId == null || dataset != Dataset.OFFICIAL)
            return Refusal.UNAVAILABLE;
        var epochs = db.queryForList("""
                SELECT epoch FROM reporting.incident_membership_snapshot
                WHERE id=? AND dataset='OFFICIAL' AND team_ids=?::uuid[]
                """, UUID.class, snapshotId, new SqlArrayValue("uuid",teams.stream().sorted().toArray()));
        if (epochs.size() != 1) return Refusal.UNAVAILABLE;
        if (original != null && !epochs.getFirst().equals(original.epoch())) return Refusal.UNAVAILABLE;
        UUID after = null;
        var pages = new ArrayList<PageMark>();
        while (true) {
            List<UUID> batch = db.queryForList("""
                    SELECT DISTINCT incident_id FROM reporting.incident_membership_snapshot_row
                    WHERE snapshot_id=? AND (?::uuid IS NULL OR incident_id>?)
                    ORDER BY incident_id LIMIT ?
                    """, UUID.class, snapshotId, after, after, PAGE_SIZE);
            // A truly empty selection still requires live authorization and a receipt. A trailing
            // empty query after a full final page is only end-of-stream, not another proof page.
            if (batch.isEmpty() && !pages.isEmpty()) break;
            int index = pages.size();
            if (original != null && (index >= original.pages().size()
                    || !batch.equals(original.pages().get(index).candidates()))) return Refusal.CHANGED;
            var proof = disclosure.get().evaluate(owner,version,epochs.getFirst(),
                    teams,Set.copyOf(batch));
            if (proof == null || proof.visibleCount() < 0 || proof.visibleCount() > batch.size()
                    || proof.comparisonDigest() == null || proof.comparisonDigest().isBlank()) return Refusal.UNAVAILABLE;
            if (proof.visibleCount() < batch.size()) return Refusal.DENIED;
            pages.add(new PageMark(batch,proof.visibleCount(),proof.comparisonDigest()));
            if (batch.size() < PAGE_SIZE) break;
            after = batch.getLast();
        }
        var result = new PageProof(epochs.getFirst(),pages);
        return original == null || original.equals(result) ? result : Refusal.CHANGED;
    }

    /** Numeric saved-report read. Callers supply the trusted original binding after authenticating
     * the requester. READY and download call recheck separately; neither may use a cached read. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public OperationalMetricProjection.Reading read(Binding serverJob, Receipt original) {
        if (!(recheck(serverJob,original) instanceof Receipt verified))
            return new OperationalMetricProjection.Reading(OperationalMetricProjection.Availability.SOURCE_UNAVAILABLE,Optional.empty());
        long n = verified.pages().stream().mapToLong(PageMark::visibleCount).sum();
        return new OperationalMetricProjection.Reading(n == 0 ? OperationalMetricProjection.Availability.CONFIRMED_ZERO
                : OperationalMetricProjection.Availability.DATA,Optional.of(new OperationalMetricProjection.Counts(n,Optional.empty())));
    }

    /**
     * Server-only final SUPPORT totals check. REPORT must have just started its own fresh
     * read-only repeatable-read transaction, after EXPORT acquired the job lock. REPORT
     * enforces live export authority and exact downloader session. Never cache this decision.
     */
    @Transactional(readOnly = true, propagation = Propagation.MANDATORY)
    public void requireFinalExport(Binding original, IncidentReportEvidence.Selection selection,
            IncidentReportEvidence.ReadReceipt read, Receipt receipt, long expectedCount) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
                || !TransactionSynchronizationManager.isCurrentTransactionReadOnly()
                || !Integer.valueOf(Connection.TRANSACTION_REPEATABLE_READ)
                        .equals(TransactionSynchronizationManager.getCurrentTransactionIsolationLevel()))
            throw new IllegalStateException("Fresh repeatable-read REPORT transaction required");
        if (expectedCount < 0 || original == null || original.grant() == null || original.snapshotId() == null
                || read == null || read.format() != 1 || read.binding() == null || read.binding().cut() == null
                || receipt == null || receipt.format() != FORMAT || !original.equals(receipt.binding())
                || selection == null || !selection.equals(read.binding().selection())
                || selection.from() == null || selection.until() == null || !selection.from().isBefore(selection.until())
                || selection.detail() != ReportDetail.TOTALS || selection.detail() != original.grant().detail()
                || !selection.groups().equals(Set.of(MetricGroup.SUPPORT)) || !original.grant().groups().equals(selection.groups())
                || !original.grant().owner().equals(read.binding().owner())
                || original.grant().scopeVersion() != read.binding().scopeVersion()
                || !original.teams().equals(selection.teams()) || !original.snapshotId().equals(selection.snapshotId())
                || selection.dataset() != Dataset.OFFICIAL || selection.dataset() != original.dataset()
                || !read.binding().cut().epoch().equals(receipt.epoch()) || !read.pages().equals(receipt.pages()))
            throw new ForbiddenException();
        var cut = read.binding().cut();
        boolean sameCut = Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM reporting.incident_membership_snapshot
                WHERE id=? AND dataset='OFFICIAL' AND team_ids=?::uuid[] AND period_from=? AND period_until=?
                  AND epoch=? AND bootstrap_through=? AND source_through=? AND covered_from=? AND captured_at=?)
                """, Boolean.class, original.snapshotId(), new SqlArrayValue("uuid",original.teams().stream().sorted().toArray()),
                Timestamp.from(selection.from()),Timestamp.from(selection.until()),cut.epoch(),cut.bootstrapThrough(),
                cut.through(),Timestamp.from(cut.coveredFrom()),Timestamp.from(cut.capturedAt())));
        // check() uses this transaction for METRIC storage. FLOW and ACCESS remain independent.
        if (!sameCut || !(check(original,receipt) instanceof Receipt actual) || !receipt.equals(actual)
                || actual.pages().stream().mapToLong(PageMark::visibleCount).sum() != expectedCount)
            throw new ForbiddenException();
    }

    /** Reuses the job's saved snapshot and never replaces its receipt or historical cut. */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW, isolation = Isolation.REPEATABLE_READ)
    public Decision recheck(Binding serverJob, Receipt original) {
        if (original == null || original.format() != FORMAT) return Refusal.UNAVAILABLE;
        if (!original.binding().equals(serverJob)) return Refusal.DENIED;
        var current = check(serverJob,original);
        if (current instanceof Receipt) return original.equals(current) ? original : Refusal.CHANGED;
        return current;
    }
}
