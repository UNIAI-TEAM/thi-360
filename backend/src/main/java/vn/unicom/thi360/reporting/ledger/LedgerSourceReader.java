package vn.unicom.thi360.reporting.ledger;

import java.util.List;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed;
import vn.unicom.thi360.commerce.ledgerfeed.spi.CommerceLedgerFeed.*;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.Kind;
import vn.unicom.thi360.reporting.ledger.LedgerMovement.LineAllocation;
import vn.unicom.thi360.reporting.ledger.LedgerProjection.*;

/** Reads facts for import. The importing transaction allocates their local observation positions. */
@Component
public class LedgerSourceReader {
    private final CommerceLedgerFeed feed;

    public LedgerSourceReader(CommerceLedgerFeed feed) { this.feed = feed; }
    public record MoneyInput(MoneyCursor cursor, LedgerMovement movement) {}
    public record OrderInput(HistoryCursor cursor, OrderVersion order) {}

    public List<MoneyInput> moneyAfter(MoneyCursor cursor, int limit) {
        return feed.moneyAfter(cursor, limit).stream().map(LedgerSourceReader::movement).toList();
    }

    static MoneyInput movement(MoneyRow row) {
        boolean excess = switch (row.paymentClass()) {
            case "EXCESS" -> true;
            case "PRINCIPAL" -> false;
            default -> throw new IllegalArgumentException("Unknown collection classification");
        };
        var kind = switch (row.kind()) {
            case "COLLECTION" -> excess ? Kind.EXCESS : Kind.PRIMARY;
            case "REFUND" -> excess ? Kind.REFUND_EXCESS : Kind.REFUND_PRIMARY;
            case "REVERSAL" -> Kind.REVERSAL;
            default -> throw new IllegalArgumentException("Unknown money transition");
        };
        var allocations = row.lines().stream()
                .map(s -> new LineAllocation(s.lineId(),
                        new Product(ProductType.valueOf(s.productType()), s.productId()), s.amountVnd()))
                .toList();
        return new MoneyInput(row.cursor(), new LedgerMovement(row.orderId(), row.paymentId(), row.refundId(),
                row.decisionId(), kind, row.amountVnd(), row.occurredAt(),
                new LedgerMovement.Source(row.id(), row.correctsId(), excess), allocations));
    }

    public List<OrderInput> historyAfter(HistoryCursor cursor, int limit) {
        return feed.historyAfter(cursor, limit).stream().map(row -> {
            var bucket = "FREE".equals(row.method()) ? OrderBucket.FREE
                    : "PENDING_PAYMENT".equals(row.toState()) ? OrderBucket.PENDING : OrderBucket.OTHER;
            var product = new Product(ProductType.valueOf(row.productType()), row.productId());
            var origin = switch (row.creationChannel()) {
                case null -> Channel.UNKNOWN;
                case "WEB" -> Channel.WEB;
                case "MOBILE" -> Channel.APP;
                default -> throw new IllegalArgumentException("Unknown order creation channel");
            };
            var lines = row.lines().stream()
                    .map(l -> new OrderLine(l.lineId(), l.position(),
                            new Product(ProductType.valueOf(l.productType()), l.productId()),
                            l.quantity(), l.voucherDiscountVnd()))
                    .toList();
            return new OrderInput(row.cursor(), new OrderVersion(row.cursor().orderId(), row.buyerId(), product,
                    row.voucherId(), row.voucherDiscountVnd(), origin, bucket, row.createdAt(), row.cursor().at(),
                    row.paidAt(), row.freeConfirmedAt(), lines));
        }).toList();
    }
}
