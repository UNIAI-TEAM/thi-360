package vn.unicom.thi360.reporting.ledger;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** Private REPORT snapshot evidence. None of these records authorize disclosure. */
public final class CashDrill {
    private CashDrill() {}

    public enum Metric {
        PRIMARY, EXCESS, GROSS, REFUND, REVERSED, NET_REFUND, NET;

        long contribution(LedgerMovement row) {
            return switch (row.kind()) {
                case PRIMARY -> this == PRIMARY || this == GROSS || this == NET ? row.vnd() : 0;
                case EXCESS -> this == EXCESS || this == GROSS || this == NET ? row.vnd() : 0;
                case REFUND_PRIMARY, REFUND_EXCESS -> switch (this) {
                    case REFUND, NET_REFUND -> row.vnd();
                    case NET -> -row.vnd();
                    default -> 0;
                };
                case REVERSAL -> switch (this) {
                    case REVERSED, NET -> row.vnd();
                    case NET_REFUND -> -row.vnd();
                    default -> 0;
                };
            };
        }

        long total(Totals totals) {
            return switch (this) {
                case PRIMARY -> totals.primary();
                case EXCESS -> totals.excess();
                case GROSS -> totals.gross();
                case REFUND -> totals.refund();
                case REVERSED -> totals.reversed();
                case NET_REFUND -> totals.netRefund();
                case NET -> totals.net();
            };
        }
    }

    public record Entry(Detail evidence, long signedVnd) {}
    public record Snapshot(Cut cut, Window window, Metric metric, long amount, List<Entry> entries) {
        public Snapshot { entries = List.copyOf(entries); }
    }

    /** Capture on original report creation. Supply the actual clicked cell amount. */
    public static Optional<Snapshot> capture(CashLedger ledger, Cut cut, Window window, Metric metric, long amount) {
        try {
            var result = ledger.read(cut, window);
            if (metric.total(result.totals()) != amount) return Optional.empty();
            var rows = new ArrayList<Entry>();
            long sum = 0;
            for (var detail : result.rows()) {
                var movement = detail.movement();
                long contribution = metric.contribution(movement);
                if (contribution == 0) continue;
                if (movement.source() == null || detail.missingOrderHistory() || detail.observationRevision() <= 0
                        || (detail.linkedRefundOrReversal() != null && (detail.linkedObservationRevision() == null
                        || detail.linkedObservationRevision() <= 0 || detail.linkedRefundOrReversal().source() == null))
                        || (movement.kind() == LedgerMovement.Kind.REVERSAL && detail.linkedRefundOrReversal() == null)) {
                    return Optional.empty();
                }
                rows.add(new Entry(detail, contribution));
                sum = Math.addExact(sum, contribution);
            }
            return sum == amount ? Optional.of(new Snapshot(cut, window, metric, amount, rows)) : Optional.empty();
        } catch (IllegalArgumentException | ArithmeticException incompatible) {
            return Optional.empty();
        }
    }

    /** Replay only the server-held original context; never pass client-supplied evidence here. */
    public static Optional<List<Entry>> page(CashLedger ledger, Snapshot original, int offset, int limit) {
        if (offset < 0 || limit < 1 || limit > 500) throw new IllegalArgumentException("Invalid cash page");
        return capture(ledger, original.cut(), original.window(), original.metric(), original.amount())
                .filter(original::equals)
                .map(s -> s.entries().subList(Math.min(offset, s.entries().size()),
                        (int) Math.min((long) offset + limit, s.entries().size())));
    }
}
