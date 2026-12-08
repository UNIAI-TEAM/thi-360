package vn.unicom.thi360.audit.trace;

import static vn.unicom.thi360.audit.trace.TraceChain.*;
import static vn.unicom.thi360.audit.trace.TraceChain.Kind.*;
import static vn.unicom.thi360.audit.trace.TraceChain.State.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import vn.unicom.thi360.commerce.tracefeed.spi.MoneyTraceFeed;
import vn.unicom.thi360.shared.api.ForbiddenException;
import vn.unicom.thi360.shared.api.NotFoundException;

/** Trace walk state, hop paging and the projection of a branch into the disclosed view. */
final class TraceHops {
    static final int MAX = 100;

    private TraceHops() {}

    // Context stays on the server and is reconstructed from authorized edges on every request.
    record Node(Ref ref, UUID attempt, UUID payment, UUID issue) {
        UUID id() {
            return ref.id();
        }

        Node child(Kind kind, UUID id, Long version) {
            return new Node(
                    new Ref(kind, id, version),
                    kind == ATTEMPT ? id : attempt,
                    kind == PAYMENT ? id : payment,
                    null);
        }
    }

    record Hop(Node target, String relation, UUID evidence, UUID cursor, Instant evidenceOccurredAt) {
        Hop(Node target, String relation, UUID evidence, UUID cursor) {
            this(target, relation, evidence, cursor, null);
        }

        Hop(Node target, String relation, UUID evidence) {
            this(target, relation, evidence, evidence);
        }

        Hop recordedAt(Instant at) {
            return new Hop(target, relation, evidence, cursor, at);
        }
    }

    record Batch(State state, List<Hop> hops, UUID next, boolean hasRestricted) {
        static Batch empty(State state) {
            return new Batch(state, List.of(), null, false);
        }

        View view(Node origin, MoneyTraceFeed money) {
            return view(origin, money, null);
        }

        View view(Node origin, MoneyTraceFeed money, AuditDisplayResolver display) {
            return view(origin, money, display, null);
        }

        View view(Node origin, MoneyTraceFeed money, AuditDisplayResolver display, AuditEventScope.Viewer viewer) {
            if (state != PRESENT) return new Unavailable(state);
            var edges = new ArrayList<Edge>(hops.size());
            for (var h : hops) {
                String orderCode = null;
                if (h.target.ref.kind() == ORDER) {
                    // The order screen needs its business code. Resolve it under the caller's
                    // current order scope; a missing binding must not produce a usable link.
                    try {
                        var order = money.orderById(h.target.id());
                        if (order.isEmpty()) return new Unavailable(RESTRICTED);
                        orderCode = order.get().code();
                    } catch (ForbiddenException | NotFoundException denied) {
                        return new Unavailable(RESTRICTED);
                    }
                }
                String targetLabel = display == null ? orderCode
                        : display.resolveTraceTargetLabel(h.target.ref, orderCode, viewer);
                edges.add(new Edge(origin.ref,h.relation,h.target.ref,h.evidence,orderCode,h.evidenceOccurredAt,targetLabel));
            }
            return new Present(
                    PRESENT,
                    hops.stream().map(h -> h.target.ref).toList(),
                    List.copyOf(edges),
                    next,
                    hasRestricted ? List.of(new Unavailable(RESTRICTED)) : null);
        }
    }

    static Hop hop(Node n, Kind k, UUID id, Long version, String relation, UUID evidence) {
        return new Hop(n.child(k, id, version), relation, evidence);
    }

    static Hop issuedQuestion(
            Node n, UUID question, long version, UUID item, String relation) {
        return new Hop(
                new Node(new Ref(QUESTION, question, version), n.attempt, n.payment, item),
                relation,
                item);
    }

    static Batch one(Hop hop) {
        return new Batch(PRESENT, List.of(hop), null, false);
    }

    static Batch single(
            Node n, Kind k, Optional<UUID> target, String relation, UUID evidence, State absent) {
        return target.map(id -> one(hop(n, k, id, null, relation, evidence)))
                .orElse(Batch.empty(absent));
    }

    static <T> Batch page(
            Node n, List<T> rows, int size, Function<T, Hop> map, State absent) {
        if (rows.isEmpty()) return Batch.empty(absent);
        var hops = rows.stream().limit(size).map(map).toList();
        return new Batch(PRESENT, hops, rows.size() > size ? hops.getLast().cursor : null, false);
    }
}
