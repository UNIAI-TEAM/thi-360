package vn.unicom.thi360.audit.trace;

import static vn.unicom.thi360.audit.trace.TraceChain.*;
import static vn.unicom.thi360.audit.trace.TraceChain.Kind.*;
import static vn.unicom.thi360.audit.trace.TraceChain.State.*;
import static vn.unicom.thi360.audit.trace.TraceHops.*;

import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import vn.unicom.thi360.attempt.tracefeed.spi.IssuedAttemptFeed;
import vn.unicom.thi360.attempt.tracefeed.spi.PublishedScoreFeed;
import vn.unicom.thi360.audit.trace.DirectAuditStore.PathSource;
import vn.unicom.thi360.classroom.spi.ClassroomLookupPort;
import vn.unicom.thi360.commerce.tracefeed.spi.CommittedUsageFeed;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.identity.spi.Permission;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;
import vn.unicom.thi360.shared.api.ValidationException;

/** Walks the authorized chain from one audit event; source evidence lives in the branch readers. */
@Service
public class AuditChainReader {
    private final DirectAuditReader audit;
    private final DirectAuditStore store;
    private final MoneyTraceFeed money;
    private final IssuedAttemptFeed attempts;
    private final PublishedScoreFeed grades;
    private final RecordedTracePaths recorded;
    private final SourceTraceBranches sources;
    private final AuditDisplayResolver display;

    @Autowired
    AuditChainReader(
            DirectAuditReader audit,
            DirectAuditStore store,
            MoneyTraceFeed money,
            CommittedUsageFeed usage,
            IssuedAttemptFeed attempts,
            PublishedScoreFeed grades,
            GrantIssuanceEvidenceReader issuance,
            WorkflowEvidenceReader workflow,
            EventWorkflowBindingReader bindings,
            Clock clock,
            ClassroomLookupPort classes,
            VisibleEventFileLinks fileLinks,
            AuditDisplayResolver display) {
        this.audit = audit;
        this.store = store;
        this.money = money;
        this.attempts = attempts;
        this.grades = grades;
        this.recorded = new RecordedTracePaths(audit, store, money, usage, attempts, classes);
        this.sources = new SourceTraceBranches(
                money, store, usage, attempts, grades, issuance, workflow, bindings, fileLinks, clock);
        this.display = display;
    }

    AuditChainReader(
            DirectAuditReader audit,
            DirectAuditStore store,
            MoneyTraceFeed money,
            CommittedUsageFeed usage,
            IssuedAttemptFeed attempts,
            PublishedScoreFeed grades,
            GrantIssuanceEvidenceReader issuance,
            WorkflowEvidenceReader workflow,
            EventWorkflowBindingReader bindings,
            Clock clock,
            ClassroomLookupPort classes,
            VisibleEventFileLinks fileLinks) {
        this(audit, store, money, usage, attempts, grades, issuance, workflow, bindings, clock, classes, fileLinks,
                new AuditDisplayResolver(null, classes, money, usage, null));
    }

    public View read(
            UUID event,
            Direction direction,
            Kind requested,
            List<String> via,
            UUID after,
            int limit) {
        if (limit < 1 || limit > MAX || via.size() > 8 || (after != null && requested == null))
            throw invalid();
        var row =
                audit.detail(
                        event); // Failure to see the origin is never converted into a visible
                                // branch.
        Kind kind;
        try {
            kind =
                    switch (String.valueOf(row.targetType())) {
                        case "PURCHASE_ORDER" -> ORDER;
                        case "CLASS_EXAM_ASSIGNMENT" -> ASSIGNMENT;
                        default -> Kind.valueOf(String.valueOf(row.targetType()));
                    };
        } catch (IllegalArgumentException unknown) {
            return new Unavailable(MISSING_SOURCE);
        }
        UUID id = AuditEventScope.exactUuid(row.targetId());
        if (id == null) return new Unavailable(MISSING_SOURCE);
        Node n =
                new Node(
                        new Ref(kind, id, null),
                        kind == ATTEMPT || kind == RESULT ? id : null,
                        kind == PAYMENT ? id : null,
                        kind == GRANT && "GRANT_CREATED".equals(row.action()) ? event : null);
        if (kind == RESULT) {
            var publication =
                    "SCORE_CORRECTED".equals(row.action())
                            ? store.correctionPublication(row, id)
                            : Optional.<UUID>empty();
            if (publication.isEmpty()) return new Unavailable(MISSING_SOURCE);
            var revision = grades.officialRevision(id, publication.get());
            if (revision.isEmpty()) return new Unavailable(MISSING_SOURCE);
            n =
                    new Node(
                            new Ref(RESULT, revision.get().id(), revision.get().ordinal()),
                            id,
                            null,
                            null);
        }
        var visited = new HashSet<Ref>();
        visited.add(n.ref());
        for (String step : via) {
            // KIND:evidenceId:targetId[:pageAnchor]. Neither ID grants direct navigation.
            String[] keys = step.split(":", -1);
            if (keys.length < 3 || keys.length > 4) throw invalid();
            Kind child;
            try {
                child = Kind.valueOf(keys[0]);
            } catch (IllegalArgumentException malformed) {
                throw invalid();
            }
            UUID evidence = uuid(keys[1]), target = uuid(keys[2]);
            Batch accessible =
                    branch(n, row, direction, child, keys.length == 4 ? uuid(keys[3]) : null, MAX);
            var next =
                    accessible.hops().stream()
                            .filter(
                                    h ->
                                            h.evidence().equals(evidence)
                                                    && h.target().id().equals(target))
                            .findFirst();
            if (next.isEmpty()) return new Unavailable(RESTRICTED);
            n = next.get().target();
            if (!visited.add(n.ref())) throw invalid();
        }
        // A correction links two direct receipts, not two copies of their shared refund target.
        boolean correctionOrigin = via.isEmpty() && kind == REFUND && "commerce".equals(row.module())
                && ((direction == Direction.REVERSE && "REFUND_REVERSED".equals(row.action()))
                || (direction == Direction.FORWARD && "REFUND_CONFIRMED".equals(row.action())));
        if (requested == AUDIT_EVENT) {
            if (!correctionOrigin) return new Unavailable(NOT_APPLICABLE);
            return after == null ? refundCorrection(row, n, direction) : new Unavailable(RESTRICTED);
        }
        var viewer = audit.viewer();
        if (requested != null) return branch(n, row, direction, requested, after, limit).view(n, money, display, viewer);
        var result = new ArrayList<View>();
        if (correctionOrigin) {
            var correction = refundCorrection(row, n, direction);
            if (correction instanceof Present) result.add(correction);
        }
        for (var target : targets(n.ref().kind(), direction)) {
            View view = branch(n, row, direction, target, null, limit).view(n, money, display, viewer);
            if (target == FILE && view instanceof Unavailable) continue;
            if (!(view instanceof Unavailable) || !result.contains(view)) result.add(view);
        }
        return result.isEmpty()
                ? new Unavailable(NOT_APPLICABLE)
                : new Branches(List.copyOf(result));
    }

    private View refundCorrection(AuditEventSummary root, Node refund, Direction direction) {
        try {
            audit.requireDestination(Permission.ORDER_VIEW);
            if (money.refund(refund.id()).isEmpty()) return new Unavailable(RESTRICTED);
            var originals = store.paths(PathSource.CONFIRM, true, refund.id(), null, 2);
            var corrections = store.paths(PathSource.REVERSE, true, refund.id(), null, 2);
            if (originals.size() != 1 || corrections.size() != 1) return new Unavailable(MISSING_SOURCE);
            var original = originals.getFirst();
            var correction = corrections.getFirst();
            boolean reverse = direction == Direction.REVERSE;
            if (!root.id().equals(reverse ? correction.event() : original.event())
                    || !original.event().equals(correction.corrected())
                    || !refund.id().equals(original.linked())
                    || original.order() == null || !original.order().equals(correction.order())
                    || original.payment() == null || !original.payment().equals(correction.payment()))
                return new Unavailable(MISSING_SOURCE);
            var witness = audit.detail(correction.event());
            // Reuse the movement branch's independent checks on the confirmed receipt,
            // refund, reversal and original movement before either receipt ID is disclosed.
            if (recorded.historicalHop(refund, LEDGER_ENTRY, direction, PathSource.REVERSE, true, correction) == null)
                return new Unavailable(MISSING_SOURCE);
            var from = new Ref(AUDIT_EVENT, root.id(), null);
            var to = new Ref(AUDIT_EVENT, reverse ? original.event() : correction.event(), null);
            var edge = new Edge(from, reverse ? "CORRECTS" : "CORRECTED_BY", to,
                    witness.id(), null, witness.occurredAt());
            return new Present(PRESENT, List.of(to), List.of(edge), null, null);
        } catch (ForbiddenException | NotFoundException denied) {
            return new Unavailable(RESTRICTED);
        }
    }

    private static List<Kind> targets(Kind kind, Direction direction) {
        boolean reverse = direction == Direction.REVERSE;
        return switch (kind) {
            case PAYMENT -> reverse ? List.of() : List.of(ORDER, GRANT, REFUND);
            case ORDER -> reverse ? List.of(PAYMENT_ATTEMPT) : List.of(PRODUCT, GRANT, PAYMENT);
            case CLASS -> reverse ? List.of() : List.of(ASSIGNMENT);
            case LEDGER_ENTRY -> List.of(LEDGER_ENTRY);
            case GRANT ->
                    reverse
                            ? List.of(ORDER, PAYMENT, ASSIGNMENT, COMPENSATION, REFUND)
                            : List.of(ATTEMPT, EXAM_SNAPSHOT);
            case ATTEMPT ->
                    reverse
                            ? List.of(GRANT, OPTIONAL_PART_SNAPSHOT)
                            : List.of(EXAM_SNAPSHOT, PART, OPTIONAL_PART_SNAPSHOT, RESULT, COMPENSATION);
            case PART, OPTIONAL_PART_SNAPSHOT -> List.of(QUESTION);
            case RESULT -> reverse ? List.of(RESULT) : List.of(QUESTION);
            case QUESTION -> List.of(MAPID);
            case ASSIGNMENT -> reverse ? List.of(CLASS) : List.of(GRANT);
            case COMPENSATION -> reverse ? List.of(ATTEMPT) : List.of(GRANT);
            case TICKET -> reverse ? List.of() : List.of(INCIDENT, FILE);
            case INCIDENT -> reverse ? List.of(TICKET) : List.of();
            case REFUND -> reverse ? List.of(PAYMENT, ORDER, LEDGER_ENTRY) : List.of(DECISION, LEDGER_ENTRY, GRANT);
            default -> List.of();
        };
    }

    private Batch branch(Node n, AuditEventSummary row, Direction d, Kind k, UUID after, int size) {
        if (!targets(n.ref().kind(), d).contains(k)) return Batch.empty(NOT_APPLICABLE);
        try {
            var path = recorded.historical(n,row,d,k,after,size);
            if (path != null) return path;
            return switch (n.ref().kind()) {
                case PAYMENT ->
                        switch (k) {
                            case ORDER ->
                                    single(
                                            n,
                                            ORDER,
                                            money.orderOfPayment(n.id()),
                                            "PAYMENT_ORDER",
                                            n.id(),
                                            RESTRICTED);
                            case REFUND ->
                                    page(
                                            n,
                                            money.refundsForPayment(n.id(), after, size + 1),
                                            size,
                                            id -> hop(n, REFUND, id, null, "PAYMENT_REFUND", id),
                                            NOT_YET);
                            default -> sources.paidGrants(n, n.id(), after, size);
                        };
                case ORDER -> sources.order(n, k, after, size);
                case GRANT -> sources.grant(n, k, after, size);
                case COMPENSATION -> {
                    if (n.attempt() == null || n.issue() == null) yield Batch.empty(MISSING_SOURCE);
                    yield attempts.adjustment(n.attempt(), n.issue())
                            .filter(n.id()::equals)
                            .map(
                                    id ->
                                            one(
                                                    hop(
                                                            n,
                                                            ATTEMPT,
                                                            n.attempt(),
                                                            null,
                                                            "COMPENSATED_ATTEMPT",
                                                            id)))
                            .orElse(Batch.empty(MISSING_SOURCE));
                }
                case ATTEMPT -> sources.attempt(n, k, after, size);
                case PART, OPTIONAL_PART_SNAPSHOT ->
                        page(
                                n,
                                attempts.items(n.attempt(), n.id(), after, size + 1),
                                size,
                                i ->
                                        issuedQuestion(
                                                n,
                                                i.questionId(),
                                                i.questionVersionNo(),
                                                i.itemId(),
                                                "ISSUED_QUESTION"),
                                MISSING_SOURCE);
                case QUESTION -> {
                    if (n.issue() == null || n.attempt() == null || n.ref().version() == null)
                        yield Batch.empty(MISSING_SOURCE);
                    var observation =
                            attempts.knowledge(
                                    n.attempt(), n.issue(), n.id(), n.ref().version(), after, size + 1);
                    if (observation.isEmpty() || !observation.get().observed())
                        yield Batch.empty(MISSING_SOURCE);
                    yield page(
                            n,
                            observation.get().ids(),
                            size,
                            id -> new Hop(n.child(MAPID, id, null), "ISSUED_MAPID", n.issue(), id),
                            NOT_APPLICABLE);
                }
                case RESULT -> sources.result(n, k, after, size);
                case TICKET -> k == FILE ? sources.fileBranch(n, row, after, size) : sources.workflow(n, row, k, after, size);
                case INCIDENT -> sources.workflow(n, row, k, after, size);
                default -> Batch.empty(NOT_APPLICABLE);
            };
        } catch (ForbiddenException | NotFoundException denied) {
            return Batch.empty(RESTRICTED);
        }
    }

    private static UUID uuid(String value) {
        var id = AuditEventScope.exactUuid(value);
        if (id == null) throw invalid();
        return id;
    }

    private static ValidationException invalid() {
        return new ValidationException(List.of());
    }
}
