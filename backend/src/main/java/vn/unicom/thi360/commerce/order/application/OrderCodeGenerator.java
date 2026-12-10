package vn.unicom.thi360.commerce.order.application;

import java.time.Clock;
import java.util.Objects;
import org.springframework.stereotype.Component;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.shared.ids.ShortCodeGenerator;

/**
 * Sinh mã đơn hàng ({@code DH + yyMMdd + 6 ký tự [A-Z0-9]}) và mã giao dịch VNPAY ({@code <mã đơn><2 chữ số>})
 * theo TM E14.
 */
@Component
public class OrderCodeGenerator {

    public static final int MAX_ATTEMPT_SEQ = 99;

    private final PurchaseOrderRepository purchaseOrderRepository;
    private final Clock clock;

    public OrderCodeGenerator(PurchaseOrderRepository purchaseOrderRepository, Clock clock) {
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
        this.clock = Objects.requireNonNull(clock);
    }

    public String nextOrderCode() {
        return ShortCodeGenerator.generate("DH", clock, purchaseOrderRepository::existsByCode);
    }

    public String txnRef(String orderCode, int attemptSeq) {
        Objects.requireNonNull(orderCode, "orderCode must not be null");
        if (attemptSeq < 1 || attemptSeq > MAX_ATTEMPT_SEQ) {
            throw new IllegalArgumentException("attemptSeq must be between 1 and " + MAX_ATTEMPT_SEQ);
        }
        return orderCode + String.format("%02d", attemptSeq);
    }
}
