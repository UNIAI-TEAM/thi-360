package vn.unicom.thi360.audit.trace;

import static vn.unicom.thi360.audit.trace.TraceChain.*;
import static vn.unicom.thi360.audit.trace.TraceChain.Kind.*;
import static vn.unicom.thi360.audit.trace.TraceChain.State.*;
import static vn.unicom.thi360.audit.trace.TraceHops.*;

import java.time.Clock;
import java.util.ArrayList;
import java.util.UUID;
import vn.unicom.thi360.attempt.tracefeed.spi.PublishedScoreFeed;
import vn.unicom.thi360.audit.trace.DirectAuditStore.PathSource;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.attempt.tracefeed.spi.IssuedAttemptFeed;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.support.workflow.spi.SupportWorkflowGraph.Origin;

/** Branches read from each live source owner: orders, grants, attempts, results, workflow and files. */
final class SourceTraceBranches {
    private final MoneyTraceFeed money;
    private final DirectAuditStore store;
    private final CommittedUsageFeed usage;
    private final IssuedAttemptFeed attempts;
    private final PublishedScoreFeed grades;
    private final GrantIssuanceEvidenceReader issuance;
    private final WorkflowEvidenceReader workflow;
    private final EventWorkflowBindingReader bindings;
    private final VisibleEventFileLinks fileLinks;
    private final Clock clock;

    SourceTraceBranches(MoneyTraceFeed money, DirectAuditStore store, CommittedUsageFeed usage,
            IssuedAttemptFeed attempts, PublishedScoreFeed grades, GrantIssuanceEvidenceReader issuance,
            WorkflowEvidenceReader workflow, EventWorkflowBindingReader bindings, VisibleEventFileLinks fileLinks,
            Clock clock) {
        this.money = money;
        this.store = store;
        this.usage = usage;
        this.attempts = attempts;
        this.grades = grades;
        this.issuance = issuance;
        this.workflow = workflow;
        this.bindings = bindings;
        this.fileLinks = fileLinks;
        this.clock = clock;
    }

    Batch fileBranch(Node n, AuditEventSummary row, UUID after, int size) {
        var visible = fileLinks.desk(row, n.id());
        int start = 0;
        if (after != null) {
            while (start < visible.size() && !visible.get(start).fileId().equals(after)) start++;
            if (start == visible.size()) return Batch.empty(RESTRICTED);
            start++;
        }
        return page(n, visible.subList(start, visible.size()), size,
                link -> new Hop(n.child(FILE, link.fileId(), null), "MESSAGE_FILE", link.messageId(), link.fileId()),
                RESTRICTED);
    }

    Batch order(Node n, Kind k, UUID after, int size) {
        var free = money.freeOrder(n.id());
        if (k == PRODUCT)
            return page(
                    n,
                    money.purchasedVersions(n.id(), after, size + 1),
                    size,
                    p ->
                            hop(
                                    n,
                                    PRODUCT,
                                    p.examId(),
                                    (long) p.version(),
                                    "PURCHASED_VERSION",
                                    p.lineId()),
                    MISSING_SOURCE);
        if (k == GRANT) {
            if (n.payment() != null) return paidGrants(n, n.payment(), after, size);
            return Batch.empty(MISSING_SOURCE);
        }
        if (n.payment() != null) return Batch.empty(NOT_APPLICABLE);
        if (free.isEmpty()) return Batch.empty(MISSING_SOURCE);
        if (free.get()) return Batch.empty(NOT_APPLICABLE);
        return page(
                n,
                money.paymentsForOrder(n.id(), after, size + 1),
                size,
                id -> hop(n, k, id, null, "ORDER_PAYMENT_ATTEMPT", id),
                NOT_YET);
    }

    Batch paidGrants(Node n, UUID payment, UUID after, int size) {
        var awaiting = money.awaitingFirstGrant(payment);
        if (awaiting.isEmpty()) return Batch.empty(RESTRICTED);
        var found = new ArrayList<Hop>();
        boolean restricted = false;
        UUID cursor = null;
        boolean started = after == null;
        while (true) {
            var ids = store.issuanceEventsForPayment(payment, cursor, MAX);
            for (UUID event : ids) {
                GrantIssuanceEvidenceReader.Result claim;
                try {
                    claim = issuance.forEvent(event);
                } catch (NotFoundException denied) {
                    restricted = true;
                    continue;
                }
                if (claim instanceof GrantIssuanceEvidenceReader.Result.Restricted) {
                    restricted = true;
                    continue;
                }
                if (claim instanceof GrantIssuanceEvidenceReader.Result.Present p
                        && payment.equals(p.paymentId())
                        && (n.ref().kind() != ORDER || n.id().equals(p.orderId()))) {
                    if (!started) { started = event.equals(after); continue; }
                    if (found.size() == size)
                        return new Batch(PRESENT, found, found.getLast().evidence(), restricted);
                    found.add(
                            new Hop(
                                    new Node(
                                            new Ref(GRANT, p.grantId(), null),
                                            null,
                                            payment,
                                            event),
                                    "PAID_ISSUANCE",
                                    event).recordedAt(p.occurredAt()));
                }
            }
            if (ids.size() < MAX) break;
            cursor = ids.getLast();
        }
        if (!started) return Batch.empty(RESTRICTED);
        return found.isEmpty()
                ? Batch.empty(
                        restricted
                                ? RESTRICTED
                                : awaiting.get() ? NOT_YET : MISSING_SOURCE)
                : new Batch(PRESENT, found, null, restricted);
    }

    Batch grant(Node n, Kind k, UUID after, int size) {
        if (k == ATTEMPT)
            return page(
                    n,
                    usage.forGrant(n.id(), after, size + 1),
                    size,
                    u -> hop(n, ATTEMPT, u.attemptId(), null, "DEBITED_GRANT", u.evidenceId()),
                    NOT_YET);
        if (k == EXAM_SNAPSHOT)
            return usage.grantedVersion(n.id())
                    .map(
                            g ->
                                    one(
                                            hop(
                                                    n,
                                                    k,
                                                    g.examId(),
                                                    (long) g.grantedVersion(),
                                                    "GRANTED_VERSION",
                                                    g.grantId())))
                    .orElse(Batch.empty(MISSING_SOURCE));
        if (k != PAYMENT) return Batch.empty(MISSING_SOURCE);
        var issued = store.paths(PathSource.PURCHASE,true,n.id(),null,2);
        if (issued.size()!=1 || issued.getFirst().linked()==null
                || n.issue()!=null && !n.issue().equals(issued.getFirst().event())) return Batch.empty(MISSING_SOURCE);
        UUID recordedOrder = issued.getFirst().linked();
        if (!usage.purchaseOrder(n.id()).filter(recordedOrder::equals).isPresent()) return Batch.empty(RESTRICTED);
        if (money.freeOrder(recordedOrder).orElse(false)) return Batch.empty(NOT_APPLICABLE);
        UUID issue = n.issue() != null ? n.issue() : store.issuanceEvent(n.id()).orElse(null);
        if (issue == null) return Batch.empty(MISSING_SOURCE);
        GrantIssuanceEvidenceReader.Result claim;
        try {
            claim = issuance.forEvent(issue);
        } catch (NotFoundException denied) {
            return Batch.empty(RESTRICTED);
        }
        if (claim instanceof GrantIssuanceEvidenceReader.Result.Present p
                && p.grantId().equals(n.id()))
            return one(hop(n, PAYMENT, p.paymentId(), null, "PAID_ISSUANCE", p.eventId()).recordedAt(p.occurredAt()));
        return Batch.empty(
                claim instanceof GrantIssuanceEvidenceReader.Result.Restricted
                        ? RESTRICTED
                        : MISSING_SOURCE);
    }

    Batch attempt(Node n, Kind k, UUID after, int size) {
        if (k == GRANT)
            return usage.forAttempt(n.id())
                    .map(
                            u ->
                                    one(
                                            hop(
                                                    n,
                                                    GRANT,
                                                    u.grantId(),
                                                    null,
                                                    "DEBITED_GRANT",
                                                    u.evidenceId())))
                    .orElse(Batch.empty(MISSING_SOURCE));
        if (k == EXAM_SNAPSHOT)
            return attempts.exam(n.id())
                    .map(
                            e ->
                                    one(
                                            hop(
                                                    n,
                                                    k,
                                                    e.examId(),
                                                    (long) e.examVersionNo(),
                                                    "OPENED_VERSION",
                                                    e.attemptId())))
                    .orElse(Batch.empty(MISSING_SOURCE));
        if (k == RESULT)
            return grades.officialAt(n.id(), clock.instant())
                    .map(r -> one(hop(n, k, r.id(), r.ordinal(), "OFFICIAL_RESULT", r.id())))
                    .orElse(Batch.empty(MISSING_SOURCE));
        boolean optional = k == OPTIONAL_PART_SNAPSHOT;
        var parts = attempts.parts(n.id(), optional, after, size + 1);
        if (optional && parts.stream().anyMatch(p -> !p.confirmed()
                || !("OPEN".equals(p.state()) || "CLOSED".equals(p.state())))) return Batch.empty(NOT_YET);
        return page(
                n,
                parts,
                size,
                p -> hop(n, k, p.id(), null, "ISSUED_PART", p.id()),
                optional ? MISSING_SOURCE : NOT_YET);
    }

    Batch result(Node n, Kind k, UUID after, int size) {
        var current = grades.officialRevision(n.attempt(), n.id());
        if (current.isEmpty()) return Batch.empty(MISSING_SOURCE);
        if (k == RESULT) {
            var prior = current.get().previousId();
            if (prior == null)
                return Batch.empty(
                        current.get().initialIssuance() ? NOT_APPLICABLE : MISSING_SOURCE);
            return grades.officialRevision(n.attempt(), prior)
                    .map(r -> one(hop(n, RESULT, r.id(), r.ordinal(), "PREVIOUS_RESULT", n.id())))
                    .orElse(Batch.empty(MISSING_SOURCE));
        }
        return page(
                n,
                grades.issuedLeaves(n.attempt(), n.id(), after, size + 1),
                size,
                i ->
                        issuedQuestion(
                                n,
                                i.questionId(),
                                i.questionVersion(),
                                i.itemId(),
                                "GRADED_ISSUED_ITEM"),
                MISSING_SOURCE);
    }

    Batch workflow(Node n, AuditEventSummary row, Kind k, UUID after, int size) {
        if (n.ref().kind() == TICKET
                && row.targetType().equals("TICKET")
                && n.id().toString().equals(row.targetId())) {
            var binding = bindings.byEvent(row.id()).orElse(null);
            if (!(binding instanceof EventWorkflowBindingReader.Binding.TicketChange change))
                return Batch.empty(MISSING_SOURCE);
            var read = workflow.incidentAtChange(n.id(), change.changeId());
            if (read
                    instanceof
                    WorkflowEvidenceReader.Read.Present<WorkflowEvidenceReader.IncidentLink> p)
                return one(
                        hop(
                                n,
                                k,
                                p.value().incidentId(),
                                null,
                                p.value().action().name(),
                                p.value().changeId()).recordedAt(p.value().occurredAt()));
            return Batch.empty(
                    read instanceof WorkflowEvidenceReader.Read.Restricted<?>
                            ? RESTRICTED
                            : read instanceof WorkflowEvidenceReader.Read.NotApplicable<?>
                                    ? NOT_APPLICABLE
                                    : MISSING_SOURCE);
        }
        var read =
                workflow.edges(
                        n.ref().kind() == INCIDENT ? Origin.INCIDENT : Origin.TICKET,
                        n.id(),
                        after,
                        size);
        if (!(read instanceof WorkflowEvidenceReader.Read.Present<WorkflowEvidenceReader.Edges> p))
            return Batch.empty(RESTRICTED);
        var edges = p.value();
        var hops =
                edges.visible().stream()
                        .filter(e -> k == TICKET || e.visibleIncidentId() != null)
                        .map(
                                e ->
                                        hop(
                                                n,
                                                k,
                                                k == TICKET ? e.ticketId() : e.visibleIncidentId(),
                                                null,
                                                e.action().name(),
                                                e.changeId()).recordedAt(e.occurredAt()))
                        .toList();
        return hops.isEmpty()
                ? Batch.empty(edges.restricted() ? RESTRICTED : NOT_YET)
                : new Batch(PRESENT, hops, edges.nextAfterVisibleChangeId(), edges.restricted());
    }
}
