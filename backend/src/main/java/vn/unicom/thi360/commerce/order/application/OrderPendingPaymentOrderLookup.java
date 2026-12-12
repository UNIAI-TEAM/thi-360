package vn.unicom.thi360.commerce.order.application;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import vn.unicom.thi360.commerce.order.infrastructure.PurchaseOrderRepository;
import vn.unicom.thi360.commerce.pricing.PendingPaymentOrderLookup;

@Component
@Transactional(readOnly = true)
public class OrderPendingPaymentOrderLookup implements PendingPaymentOrderLookup {

    private final PurchaseOrderRepository purchaseOrderRepository;

    public OrderPendingPaymentOrderLookup(PurchaseOrderRepository purchaseOrderRepository) {
        this.purchaseOrderRepository = Objects.requireNonNull(purchaseOrderRepository);
    }

    @Override
    public Optional<UUID> findPendingPaymentOrderId(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return purchaseOrderRepository.findPendingPaymentOrderIdByUserId(userId);
    }
}
